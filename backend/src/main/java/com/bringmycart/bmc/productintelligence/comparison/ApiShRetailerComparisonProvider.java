package com.bringmycart.bmc.productintelligence.comparison;

import com.bringmycart.bmc.retailer.ProductIdentityFields;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.retailer.RetailerProductUrlValidator;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.fasterxml.jackson.databind.JsonNode;

/** API.SH two-stage candidate discovery and product-detail verification for one retailer. */
public class ApiShRetailerComparisonProvider implements RetailerComparisonProvider {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiShRetailerComparisonProvider.class);
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9]+");
    private static final Pattern BLOCKED_CONDITION = Pattern.compile("\\b(renewed|refurbished|used|pre owned|carrier locked|locked to carrier)\\b");
    private final Retailer retailer;
    private final ApiShClient client;
    private final ApiShProperties properties;
    private final RetailerProductUrlValidator urlValidator;
    private final ExactProductMatcher matcher;

    public ApiShRetailerComparisonProvider(Retailer retailer, ApiShClient client, ApiShProperties properties,
            RetailerProductUrlValidator urlValidator, ExactProductMatcher matcher) {
        this.retailer = retailer;
        this.client = client;
        this.properties = properties;
        this.urlValidator = urlValidator;
        this.matcher = matcher;
    }

    @Override public Retailer retailer() { return retailer; }

    @Override
    public RetailerComparisonCandidate compare(ComparisonContext source, String currency, String deliveryLocation) {
        return compare(source, currency, deliveryLocation, null);
    }

    RetailerComparisonCandidate compare(ComparisonContext source, String currency, String deliveryLocation,
                                         Instant deadline) {
        if (!client.configured()) return unavailable(source, ComparisonResultStatus.NOT_CONFIGURED);
        if (!hasSearchIdentity(source) && !(source.sourceRetailer() == retailer && source.canonicalUrl() != null))
            return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);

        if (source.sourceRetailer() == retailer && source.canonicalUrl() != null) {
            return verifyKnownUrl(source, deadline);
        }

        String query = ComparisonIdentity.query(source);
        log.debug("API.SH discovery retailer={} query={}", retailer, diagnosticText(query));
        JsonNode search = deadline == null ? client.search(retailer, query) : client.search(retailer, query, deadline);
        JsonNode products = products(search);
        if (products == null) {
            log.warn("API.SH parse retailer={} operation=SEARCH structure=unrecognized candidates=unknown", retailer);
            throw new ApiShCallException(ApiShCallException.Kind.INVALID_RESPONSE, 200);
        }
        JsonNode page = search.has("data") ? search.path("data") : search;
        boolean more = page.hasNonNull("next_page") || page.path("total").asInt() > products.size();
        List<ScoredCandidate> ranked = new ArrayList<>();
        products.forEach(candidate -> {
            int score = discoveryScore(candidate, source);
            if (score > 0 && detailParameter(candidate) != null) ranked.add(new ScoredCandidate(candidate, score));
        });
        ranked.sort(java.util.Comparator.comparingInt(ScoredCandidate::score).reversed());
        var likely = ranked.stream().limit(Math.max(1, Math.min(2, properties.getMaxCandidatesToVerify())))
            .map(ScoredCandidate::product).toList();
        log.info("API.SH discovery retailer={} structure=products candidates={} shortlisted={} more={}", retailer, products.size(), likely.size(), more);
        if (products.isEmpty() && !more && page.path("count").asInt() == 0)
            return unavailable(source, ComparisonResultStatus.PRODUCT_NOT_FOUND);
        if (likely.isEmpty()) return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);

        boolean insufficientIdentity = more || products.size() > likely.size();
        for (JsonNode searchCandidate : likely) {
            String detailParameter = detailParameter(searchCandidate);
            if (detailParameter == null) { insufficientIdentity = true; continue; }
            try {
                Map<String, String> parameters = productParameters(detailParameter);
                JsonNode response = deadline == null ? client.product(retailer, parameters)
                    : client.product(retailer, parameters, deadline);
                JsonNode detail = product(response);
                if (detail == null || !detail.isObject())
                    return unavailable(source, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
                RetailerComparisonCandidate mapped = mapDetail(detail, source);
                if (!searchIdentityMatches(searchCandidate, mapped)) {
                    log.debug("API.SH verification retailer={} reason=unverified_candidate_identity", retailer);
                    insufficientIdentity = true;
                    continue;
                }
                var reconciliation = reconcileSearchEvidence(searchCandidate, mapped, source);
                if (reconciliation.candidate() == null) {
                    log.debug("API.SH verification retailer={} path=evidence_reconciliation reason={}",
                        retailer, reconciliation.reason());
                    continue;
                }
                mapped = reconciliation.candidate();
                if (blockedCondition(detail, mapped.productName())) continue;
                if (mapped.status() == ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH) {
                    insufficientIdentity = true;
                    continue;
                }
                var verification = verification(source, mapped);
                if (verification.matched()) return mapped;
                log.debug("API.SH verification retailer={} path={} reason={}", retailer,
                    verification.path(), verification.reason());
                if (!verification.reason().startsWith("conflicting_")
                    && !verification.reason().startsWith("incompatible_")) insufficientIdentity = true;
            } catch (ApiShCallException failure) {
                if (failure.kind() == ApiShCallException.Kind.NOT_FOUND) continue;
                throw failure;
            }
        }
        return unavailable(source, insufficientIdentity ? ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH
            : ComparisonResultStatus.PRODUCT_NOT_FOUND);
    }

    private RetailerComparisonCandidate verifyKnownUrl(ComparisonContext source, Instant deadline) {
        var validated = urlValidator.validate(source.canonicalUrl());
        if (validated.retailer() != retailer || !validated.productId().equalsIgnoreCase(source.retailerProductId()))
            return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        String input = retailer == Retailer.AMAZON ? validated.asin() : validated.canonicalUrl();
        JsonNode detail;
        try {
            detail = product(deadline == null ? client.product(retailer, productParameters(input))
                : client.product(retailer, productParameters(input), deadline));
        }
        catch (ApiShCallException failure) {
            if (failure.kind() == ApiShCallException.Kind.NOT_FOUND)
                return unavailable(source, ComparisonResultStatus.PRODUCT_NOT_FOUND);
            throw failure;
        }
        if (detail == null || !detail.isObject())
            return unavailable(source, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        RetailerComparisonCandidate mapped = mapDetail(detail, source);
        if (!validated.productId().equalsIgnoreCase(mapped.retailerProductId()))
            return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        if (blockedCondition(detail, mapped.productName())) return unavailable(source, ComparisonResultStatus.PRODUCT_NOT_FOUND);
        return mapped;
    }

    private boolean hasSearchIdentity(ComparisonContext source) {
        return present(source.gtin()) || present(source.modelNumber())
            || ComparisonIdentity.brandedHeading(source.title(), source.brand())
            || ComparisonIdentity.heading(source.title()).matches("(?i)(?=.*[a-z])(?=.*[0-9]).{4,100}");
    }

    private record ScoredCandidate(JsonNode product, int score) {}

    private int discoveryScore(JsonNode candidate, ComparisonContext source) {
        String gtin = identifier(candidate, "gtin", "gtin13", "ean", "upc");
        String brand = ProductIdentityFields.brand(text(candidate, "brand"));
        String model = manufacturerModel(candidate, source.category());
        String title = text(candidate, "title", "name", "productTitle", "names");
        List<String> attrs = searchAttributes(candidate, source);
        String conflict = matcher.conflictReason(source, gtin, brand, model, attrs);
        if (conflict == null) conflict = ComparisonIdentity.titleConflict(source, title);
        if ("conflicting_commercial_model".equals(conflict) && log.isDebugEnabled()) {
            log.debug("API.SH discovery commercial conflict retailer={} sourceCommercialModel={} candidateCommercialModel={}",
                retailer, diagnosticText(ComparisonIdentity.family(source.title(), source.brand())),
                diagnosticText(ComparisonIdentity.family(title, source.brand())));
        }
        int score = 0;
        if (conflict == null) {
            if (present(source.gtin())) score += present(gtin) ? 100 : 1;
            if (present(source.brand()) && (present(brand) || wordMatch(title, source.brand()))) score += 2;
            if (present(source.modelNumber()) && (present(model) || wordMatch(title, source.modelNumber()))) score += 10;
            String heading = ComparisonIdentity.heading(source.title());
            if (!heading.isEmpty() && wordMatch(title, heading)) score += 5;
            if (score > 0 && source.attributes() != null) for (String attr : source.attributes()) {
                int sep = attr.indexOf('=');
                if (sep > 0 && isRelevantAttribute(attr.substring(0, sep), source.category())
                    && wordMatch(title, attr.substring(sep + 1))) score += 3;
            }
            if (score > 0) for (String word : normalize(source.title()).split(" ")) {
                if (word.length() >= 3 && wordMatch(title, word)) score++;
            }
        }
        log.debug("API.SH discovery retailer={} title={} brand={} commercialModel={} productType={} manufacturerModel={} modelProvenance={} modelReliable={} ram={} storage={} colour={} score={} reason={}",
            retailer, diagnosticText(title), diagnosticText(brand), diagnosticText(ComparisonIdentity.family(title, brand)),
            ComparisonIdentity.productType(title), diagnosticIdentifier(model), model == null ? "missing" : "manufacturer_field", model != null,
            diagnosticText(attribute(attrs, "ram")),
            diagnosticText(attribute(attrs, "storage")), diagnosticText(attribute(attrs, "colour", "color")), score,
            conflict != null ? conflict : score == 0 ? "missing_identity_evidence" : "plausible");
        return score;
    }

    private boolean wordMatch(String title, String phrase) {
        return (" " + normalize(title) + " ").contains(" " + normalize(phrase) + " ");
    }

    private static final Pattern CAPACITY_SPEC = Pattern.compile("(?i)\\s*(\\d+(?:\\.\\d+)?\\s*(?:GB|TB))\\s+(RAM|ROM|storage)\\s*");

    private String diagnosticText(String value) {
        if (!present(value)) return "missing";
        if (!value.matches("[\\p{L}\\p{N} .,+()/'&_-]{1,240}") || value.matches(".*[A-Za-z0-9_-]{36,}.*"))
            return "redacted";
        return value.substring(0, Math.min(96, value.length()));
    }

    private String detailParameter(JsonNode searchCandidate) {
        return switch (retailer) {
            case AMAZON -> {
                String asin = text(searchCandidate, "asin");
                yield validAsin(asin) ? asin.toUpperCase(Locale.ROOT) : null;
            }
            case FLIPKART -> {
                String id = text(searchCandidate, "id", "pid", "product_id");
                yield present(id) ? id : null;
            }
            case MYNTRA -> {
                String id = text(searchCandidate, "id", "product_id");
                yield id != null && id.matches("\\d{4,20}") ? id : null;
            }
            case CROMA -> {
                String url = text(searchCandidate, "url");
                if (!present(url)) yield null;
                try {
                    var validated = urlValidator.validate(url);
                    String code = text(searchCandidate, "code");
                    yield validated.retailer() == retailer && (code == null || code.equals(validated.productId())) ? url : null;
                } catch (RuntimeException invalidUrl) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    private boolean searchIdentityMatches(JsonNode searchCandidate, RetailerComparisonCandidate detail) {
        String searchId = switch (retailer) {
            case AMAZON -> text(searchCandidate, "asin");
            case FLIPKART -> text(searchCandidate, "id", "pid", "product_id");
            case MYNTRA -> text(searchCandidate, "id", "product_id");
            case CROMA -> {
                String url = text(searchCandidate, "url");
                if (!isRetailerUrl(url)) yield null;
                try { yield urlValidator.validate(url).productId(); }
                catch (RuntimeException e) { yield null; }
            }
            default -> null;
        };
        return present(searchId) && present(detail.retailerProductId())
            && searchId.equalsIgnoreCase(detail.retailerProductId());
    }

    private Map<String, String> productParameters(String parameter) {
        return switch (retailer) {
            case AMAZON -> Map.of("url", parameter, "domain", "in");
            case FLIPKART -> parameter.startsWith("https://") ? Map.of("url", parameter) : Map.of("id", parameter);
            case MYNTRA -> parameter.startsWith("https://") ? Map.of("url", parameter) : Map.of("id", parameter);
            case CROMA -> Map.of("url", parameter);
            default -> throw new ApiShCallException(ApiShCallException.Kind.NOT_CONFIGURED, 0);
        };
    }

    private JsonNode products(JsonNode response) {
        if (response == null || response.isNull()) return null;
        JsonNode data = response.has("data") && response.path("data").isObject() ? response.path("data") : response;
        return data.path("products").isArray() ? data.path("products") : null;
    }

    private JsonNode product(JsonNode response) {
        if (response == null || response.isNull()) return null;
        JsonNode data = response.has("data") && response.path("data").isObject() ? response.path("data") : response;
        String shape = data == response ? "root" : "data";
        if (data.has("product")) {
            data = data.path("product");
            shape += ".product";
        }
        boolean recognized = data.isObject() && detailId(data) != null;
        log.info("API.SH parse retailer={} operation=PRODUCT structure={} recognized={}", retailer, shape, recognized);
        return recognized ? data : null;
    }

    private String detailId(JsonNode detail) {
        return retailer == Retailer.AMAZON ? text(detail, "asin") : text(detail, "id", "pid", "product_id", "code");
    }

    private RetailerComparisonCandidate mapDetail(JsonNode detail, ComparisonContext source) {
        String id = detailId(detail);
        if (retailer == Retailer.AMAZON && (!validAsin(id) || !id.equalsIgnoreCase(source.asin()) && source.sourceRetailer() == Retailer.AMAZON)) {
            log.debug("API.SH verification retailer={} reason=invalid_or_conflicting_asin", retailer);
            return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        }
        String detailUrl = text(detail, "url", "product_url");
        String canonicalUrl = canonicalProductUrl(detail, id, detailUrl);
        if (canonicalUrl == null) {
            log.warn("API.SH verification retailer={} reason=invalid_product_url", retailer);
            return unavailable(source, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        }

        String title = text(detail, "title", "name", "productTitle", "product_name", "names");
        String brand = text(detail, "brand", "manufacturer");
        String gtin = identifier(detail, "gtin", "gtin13", "gtin14", "ean", "upc", "barcode");
        String model = manufacturerModel(detail, source.category());
        List<String> attributes = attributes(detail, source.category());
        String partNumber = identifier(detail, "mpn", "manufacturer_part_number");
        if (ProductIdentityFields.model(partNumber) != null) attributes = append(attributes, "mpn=" + partNumber);
        String size = retailer == Retailer.MYNTRA ? requestedSize(source) : null;
        boolean sizeMatched = true;
        boolean sizeAvailable = true;
        boolean sizeAvailabilityKnown = true;
        if (size != null) {
            JsonNode sizes = detail.path("sizes");
            JsonNode matched = null;
            if (sizes.isArray()) for (JsonNode option : sizes) {
                String label = option.isObject() ? text(option, "label", "name", "value") : option.asText(null);
                if (present(label) && normalize(label).equals(normalize(size))) { matched = option; break; }
            }
            sizeMatched = matched != null;
            sizeAvailabilityKnown = matched != null && matched.path("available").isBoolean();
            sizeAvailable = sizeAvailabilityKnown && matched.path("available").asBoolean(false);
            if (sizeMatched) attributes = append(attributes, "size=" + size);
        }
        String variantLabel = selectedVariantLabel(attributes, source, size);
        String availability = availability(detail, sizeMatched, sizeAvailable);
        BigDecimal price = positivePrice(detail, retailer == Retailer.AMAZON ? "price_value" : "price",
            retailer == Retailer.AMAZON ? "price_value" : "current_price");
        String currency = text(detail, "currency");
        if (!present(currency)) currency = "INR"; // All configured retailer endpoints target Indian marketplaces.
        currency = currency.equals("\u20b9") || currency.equalsIgnoreCase("INR") ? "INR" : currency.toUpperCase(Locale.ROOT);
        if (retailer == Retailer.AMAZON && detail.hasNonNull("domain")) {
            String domain = detail.path("domain").asText();
            if (!"in".equalsIgnoreCase(domain) && !".in".equalsIgnoreCase(domain) && !"amazon.in".equalsIgnoreCase(domain))
                return unavailable(source, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        }
        ComparisonResultStatus status = isOutOfStock(availability) ? ComparisonResultStatus.OUT_OF_STOCK
            : price != null ? ComparisonResultStatus.AVAILABLE
            : ComparisonResultStatus.TEMPORARILY_UNAVAILABLE;
        if (retailer == Retailer.MYNTRA && size != null && (!sizeMatched || !sizeAvailabilityKnown))
            status = ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH;
        if (retailer == Retailer.MYNTRA && size != null && sizeMatched && sizeAvailabilityKnown && !sizeAvailable)
            status = ComparisonResultStatus.OUT_OF_STOCK;
        Instant fetched = parseInstant(text(detail, "fetched_at", "price_fetched_at"));
        String variantKey = validatedVariantKey(canonicalUrl);
        log.info("API.SH detail retailer={} status={} sellingPricePresent={} stock={}", retailer, status, price != null, availability);
        log.debug("API.SH detail identity retailer={} commercialModel={} productType={} manufacturerModel={} modelProvenance={} modelReliable={}",
            retailer, diagnosticText(ComparisonIdentity.family(title, ProductIdentityFields.brand(brand))),
            ComparisonIdentity.productType(title), diagnosticIdentifier(model), model == null ? "missing" : "manufacturer_field",
            model != null);
        return new RetailerComparisonCandidate(retailer.name(), id, gtin, brand, model, variantKey, variantLabel,
            source.category(), attributes, title, httpsImage(firstImage(detail)),
            price, currency, availability, canonicalUrl, status, fetched == null ? Instant.now() : fetched);
    }

    private String canonicalProductUrl(JsonNode detail, String id, String url) {
        if (retailer == Retailer.AMAZON) {
            if (!validAsin(id)) return null;
            if (present(url)) {
                try {
                    var uri = java.net.URI.create(url);
                    if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1) return null;
                    String host = uri.getHost();
                    String path = uri.getPath();
                    if (host == null || !(host.equalsIgnoreCase("amazon.in") || host.equalsIgnoreCase("www.amazon.in")
                        || host.equalsIgnoreCase("amazon.com") || host.equalsIgnoreCase("www.amazon.com"))) return null;
                    java.util.regex.Matcher match = Pattern.compile("(?i)/(?:dp|gp/product)/([A-Z0-9]{10})(?:/|$)").matcher(path);
                    if (!match.find() || !match.group(1).equalsIgnoreCase(id)) return null;
                    if (host.toLowerCase(Locale.ROOT).endsWith(".com") && !detail.hasNonNull("domain")) return null;
                } catch (IllegalArgumentException ex) { return null; }
            }
            return "https://www.amazon.in/dp/" + id.toUpperCase(Locale.ROOT);
        }
        if (!isRetailerUrl(url)) return null;
        try {
            var validated = urlValidator.validate(url);
            if (validated.retailer() != retailer) return null;
            if (present(id) && !validated.productId().equalsIgnoreCase(id)) return null;
            return validated.canonicalUrl();
        } catch (RuntimeException ex) { return null; }
    }

    private String validatedVariantKey(String canonicalUrl) {
        if (!present(canonicalUrl)) return null;
        try {
            var validated = urlValidator.validate(canonicalUrl);
            return validated.retailer() == retailer ? validated.variantId() : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private boolean isRetailerUrl(String url) {
        if (!present(url)) return false;
        try { return urlValidator.validate(url).retailer() == retailer; }
        catch (RuntimeException e) { return false; }
    }

    private ExactProductMatcher.Verification verification(ComparisonContext source, RetailerComparisonCandidate c) {
        if (source.sourceRetailer() == retailer && source.retailerProductId() != null
            && source.retailerProductId().equalsIgnoreCase(c.retailerProductId()))
            return ExactProductMatcher.Verification.accepted("same_retailer_identifier");
        ComparisonContext crossRetailer = crossRetailerSubject(source);
        var result = matcher.verify(crossRetailer, new ExactProductMatcher.Candidate(c.gtin(), c.brand(), c.modelNumber(),
            c.variantKey(), c.variantLabel(), c.category(), c.attributes(), c.productName()));
        log.debug("API.SH exact identity retailer={} sourceCommercialModel={} candidateCommercialModel={} sourceProductType={} candidateProductType={} sourceManufacturer={} candidateManufacturer={} verificationPath={} reason={} accepted={}",
            retailer, diagnosticText(ComparisonIdentity.family(source.title(), source.brand())),
            diagnosticText(ComparisonIdentity.family(c.productName(), c.brand())), ComparisonIdentity.productType(source.title()),
            ComparisonIdentity.productType(c.productName()), diagnosticIdentifier(source.modelNumber()),
            diagnosticIdentifier(c.modelNumber()), result.path(), result.reason(), result.matched());
        return result;
    }

    private record EvidenceReconciliation(RetailerComparisonCandidate candidate, String reason) {}

    private EvidenceReconciliation reconcileSearchEvidence(JsonNode search, RetailerComparisonCandidate detail,
                                                             ComparisonContext source) {
        if (retailer != Retailer.FLIPKART && retailer != Retailer.CROMA)
            return new EvidenceReconciliation(detail, "detail_only");
        String searchBrand = ProductIdentityFields.brand(text(search, "brand", "manufacturer"));
        String searchModel = manufacturerModel(search, source.category());
        String searchGtin = identifier(search, "gtin", "gtin13", "gtin14", "ean", "upc", "barcode");
        if (differentText(searchBrand, detail.brand())) return new EvidenceReconciliation(null, "conflicting_search_detail_brand");
        if (differentIdentifier(searchModel, detail.modelNumber()))
            return new EvidenceReconciliation(null, "conflicting_search_detail_manufacturer_identifier");
        if (differentIdentifier(searchGtin, detail.gtin()))
            return new EvidenceReconciliation(null, "conflicting_search_detail_universal_identifier");

        String searchTitle = text(search, "title", "name", "productTitle", "names");
        boolean maySupplement = (retailer == Retailer.FLIPKART || present(text(search, "code")))
            && !present(detail.variantKey())
            && ComparisonIdentity.sameCommercialModel(searchTitle, detail.productName(), detail.brand());
        List<String> merged = new ArrayList<>(detail.attributes());
        var detailValues = matcher.relevantAttributes(merged, source.category());
        var supplied = new ArrayList<String>();
        for (var evidence : matcher.relevantAttributes(searchAttributes(search, source), source.category()).entrySet()) {
            String key = evidence.getKey();
            String value = evidence.getValue();
            String existing = detailValues.get(key);
            if (existing != null && !existing.equals(value))
                return new EvidenceReconciliation(null, "conflicting_search_detail_" + key);
            if (existing == null && maySupplement && Set.of("storage", "colour", "ram").contains(key)) {
                merged.add(key + "=" + value);
                supplied.add(key);
            }
        }
        if (supplied.isEmpty()) return new EvidenceReconciliation(detail, "detail_only");
        log.debug("API.SH verification retailer={} supplementedAttributes={} provenance=search_same_product_id",
            retailer, supplied);
        return new EvidenceReconciliation(new RetailerComparisonCandidate(detail.retailer(), detail.retailerProductId(),
            detail.gtin(), detail.brand(), detail.modelNumber(), detail.variantKey(),
            selectedVariantLabel(merged, source, null), detail.category(), List.copyOf(merged), detail.productName(),
            detail.imageUrl(), detail.currentPrice(), detail.currency(), detail.availability(), detail.productUrl(),
            detail.status(), detail.priceFetchedAt()), "merged_same_candidate_evidence");
    }

    private List<String> searchAttributes(JsonNode candidate, ComparisonContext source) {
        String title = text(candidate, "title", "name", "productTitle", "names");
        List<String> values = new ArrayList<>(attributes(candidate, source.category()));
        if (retailer == Retailer.FLIPKART && candidate.path("key_specs").isArray()) {
            for (JsonNode spec : candidate.path("key_specs")) {
                var capacity = CAPACITY_SPEC.matcher(spec.asText(""));
                if (capacity.matches()) values.add((capacity.group(2).equalsIgnoreCase("RAM") ? "ram=" : "storage=")
                    + capacity.group(1));
            }
        }
        return ComparisonIdentity.attributes(title, source.category(), values);
    }

    private boolean differentText(String first, String second) {
        return present(first) && present(second) && !normalize(first).equals(normalize(second));
    }

    private boolean differentIdentifier(String first, String second) {
        String a = ProductIdentityFields.manufacturerIdentifierKey(first);
        String b = ProductIdentityFields.manufacturerIdentifierKey(second);
        return present(a) && present(b) && !a.equals(b);
    }

    private ComparisonContext crossRetailerSubject(ComparisonContext source) {
        return new ComparisonContext(source.id(), source.ownerId(), source.sourceRetailer(), source.retailerProductId(),
            source.asin(), source.title(), source.brand(), source.modelNumber(), source.gtin(), null, source.variantLabel(),
            source.category(), source.canonicalUrl(), source.imageUrl(), source.price(), source.currency(),
            source.availability(), source.attributes());
    }

    private boolean blockedCondition(JsonNode detail, String title) {
        if (retailer != Retailer.AMAZON) return false;
        String condition = text(detail, "condition", "product_condition");
        String combined = normalize((title == null ? "" : title) + " " + (condition == null ? "" : condition));
        return BLOCKED_CONDITION.matcher(combined).find();
    }

    private BigDecimal positivePrice(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode value = node.path(key);
            if (value.isNumber()) {
                BigDecimal parsed = value.decimalValue();
                if (parsed.signum() > 0) return parsed;
            }
            if (value.isTextual()) {
                String digits = value.asText().trim().replaceFirst("^(?:₹|INR)\\s*", "");
                if (!digits.matches("(?:\\d+|\\d{1,3}(?:,\\d{2,3})+)\\.?\\d*")) continue;
                digits = digits.replace(",", "");
                try { BigDecimal parsed = new BigDecimal(digits); if (parsed.signum() > 0) return parsed; }
                catch (NumberFormatException ignored) { }
            }
        }
        return null;
    }

    private String availability(JsonNode node, boolean sizeMatched, boolean sizeAvailable) {
        if (retailer == Retailer.MYNTRA && !sizeMatched) return "UNKNOWN";
        if (retailer == Retailer.MYNTRA && !sizeAvailable) return "OUT_OF_STOCK";
        for (String field : List.of("in_stock", "is_available", "available"))
            if (node.has(field) && node.path(field).isBoolean()) return node.path(field).asBoolean() ? "IN_STOCK" : "OUT_OF_STOCK";
        String value = text(node, "availability", "stock_status", "stock");
        if (!present(value)) return "UNKNOWN";
        String normalized = value.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
        if (normalized.contains("out of stock") || normalized.contains("unavailable") || normalized.contains("not available") || normalized.contains("sold out")) return "OUT_OF_STOCK";
        if (normalized.contains("in stock") || normalized.contains("instock") || normalized.contains("available")) return "IN_STOCK";
        return "UNKNOWN";
    }

    private boolean isOutOfStock(String value) { return "OUT_OF_STOCK".equals(value); }

    private List<String> attributes(JsonNode detail, ProductCategory category) {
        Map<String, String> values = new LinkedHashMap<>();
        copyNamedValues(detail.path("selected_attributes"), values);
        if (retailer == Retailer.CROMA) copyNamedValues(detail.path("variant"), values);
        copyNamedValues(detail.path("attributes"), values);
        copyNamedValues(detail.path("specifications"), values);
        copyNamedValues(detail.path("details"), values);
        copyNamedValues(detail.path("overview"), values);
        addScalar(values, "colour", text(detail, "colour", "color"));
        addScalar(values, "gender", text(detail, "gender"));
        addScalar(values, "condition", text(detail, "condition", "product_condition"));
        addScalar(values, "capacity", text(detail, "capacity"));
        return values.entrySet().stream().filter(e -> isRelevantAttribute(e.getKey(), category))
            .map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    private void copyNamedValues(JsonNode node, Map<String, String> values) {
        if (node.isObject()) {
            if (node.has("name") && (node.has("value") || node.has("text"))) {
                addScalar(values, node.path("name").asText(), scalar(node.has("value") ? node.path("value") : node.path("text")));
                return;
            }
            node.fields().forEachRemaining(entry -> {
                if (entry.getValue().isValueNode()) addScalar(values, entry.getKey(), scalar(entry.getValue()));
                else copyNamedValues(entry.getValue(), values);
            });
        } else if (node.isArray()) node.forEach(child -> copyNamedValues(child, values));
    }

    private void addScalar(Map<String, String> values, String key, String value) {
        if (!present(key) || !present(value)) return;
        String normalizedKey = switch (normalizeKey(key)) {
            case "internalstorage", "memorystoragecapacity" -> "storage";
            case "processormodel", "processortype", "cpu" -> "processor";
            case "rammemoryinstalledsize" -> "ram";
            default -> normalizeKey(key);
        };
        if (normalizedKey.length() <= 40 && value.length() <= 120) values.putIfAbsent(normalizedKey, value.trim());
    }

    private String selectedVariantLabel(List<String> attributes, ComparisonContext source, String size) {
        var labels = new ArrayList<String>();
        String colour = attribute(attributes, "colour", "color");
        if (present(colour)) labels.add(colour);
        if (present(size)) labels.add(size);
        if (present(source.variantLabel()) && !labels.isEmpty()
            && normalize(String.join(" ", labels)).equals(normalize(source.variantLabel())))
            return source.variantLabel();
        return labels.isEmpty() ? null : String.join(" / ", labels);
    }

    private String requestedSize(ComparisonContext source) {
        if (source.attributes() == null) return null;
        return source.attributes().stream().filter(v -> v != null && v.contains("="))
            .filter(v -> normalizeKey(v.substring(0, v.indexOf('='))).equals("size"))
            .map(v -> v.substring(v.indexOf('=') + 1).trim()).filter(v -> present(v)).findFirst().orElse(null);
    }

    private String attribute(List<String> values, String... keys) {
        for (String value : values) for (String key : keys)
            if (normalizeKey(value.substring(0, value.indexOf('='))).equals(normalizeKey(key)))
                return value.substring(value.indexOf('=') + 1);
        return null;
    }

    private boolean isRelevantAttribute(String key, ProductCategory category) {
        String normalized = normalizeKey(key);
        return switch (category) {
            case ELECTRONICS -> Set.of("ram", "storage", "colour", "color", "generation", "condition", "configuration", "capacity", "processor", "model", "modelnumber").contains(normalized);
            case FASHION, FOOTWEAR, ACCESSORIES -> Set.of("size", "colour", "color", "style", "stylecode", "gender", "variant").contains(normalized);
            case BEAUTY_PERSONAL_CARE -> Set.of("quantity", "volume", "pack", "packsize", "formulation", "shade", "size").contains(normalized);
            case LIFESTYLE_HOME_LIVING -> Set.of("size", "dimensions", "material", "capacity", "colour", "color").contains(normalized);
            case OTHER -> Set.of("variant", "condition").contains(normalized);
        };
    }

    private String httpsImage(String value) {
        if (!present(value)) return null;
        try {
            var uri = java.net.URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException e) { return null; }
    }

    private String firstImage(JsonNode detail) {
        String direct = text(detail, "image", "image_url", "main_image");
        if (present(direct)) return direct;
        JsonNode images = detail.path("images");
        if (images.isArray() && !images.isEmpty()) {
            JsonNode first = images.get(0);
            return first.isTextual() ? first.asText() : text(first, "url", "image", "hi_res", "large", "src");
        }
        return null;
    }

    private String identifier(JsonNode node, String... keys) {
        String direct = text(node, keys);
        if (present(direct)) return direct;
        for (String section : List.of("specifications", "details", "overview", "attributes")) {
            String found = findKey(node.path(section), keys, 0);
            if (present(found)) return found;
        }
        return null;
    }

    private String manufacturerModel(JsonNode node, ProductCategory category) {
        String model = identifier(node, "manufacturer_model_number", "manufacturer_model",
            "model_number", "modelnumber", "model_no", "mpn", "manufacturer_part_number");
        if (!present(model) && (category == ProductCategory.FASHION || category == ProductCategory.FOOTWEAR))
            model = identifier(node, "style_code", "stylecode");
        return ProductIdentityFields.model(model);
    }

    private String diagnosticIdentifier(String value) {
        return ProductIdentityFields.manufacturerIdentifierFingerprint(value);
    }

    private String findKey(JsonNode node, String[] keys, int depth) {
        if (node == null || depth > 5) return null;
        if (node.isObject()) {
            for (String key : keys) if (normalizeKey(key).equals(normalizeKey(text(node, "name")))) {
                String value = text(node, "value");
                if (present(value)) return value;
            }
            var iterator = node.fields();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                String key = normalizeKey(entry.getKey());
                for (String wanted : keys) if (key.equals(normalizeKey(wanted)) && entry.getValue().isValueNode()) {
                    String value = scalar(entry.getValue()); if (present(value)) return value;
                }
                String nested = findKey(entry.getValue(), keys, depth + 1); if (present(nested)) return nested;
            }
        } else if (node.isArray()) for (JsonNode child : node) {
            String nested = findKey(child, keys, depth + 1); if (present(nested)) return nested;
        }
        return null;
    }

    private String text(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (value.isValueNode() && !value.isNull()) {
                String text = value.asText().trim();
                if (!text.isBlank()) return text;
            }
        }
        return null;
    }

    private String scalar(JsonNode node) { return node == null || node.isNull() || !node.isValueNode() ? null : node.asText().trim(); }
    private Instant parseInstant(String value) { try { return present(value) ? Instant.parse(value) : null; } catch (RuntimeException e) { return null; } }
    private static String normalize(String value) { return value == null ? "" : NON_WORD.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(" ").trim().replaceAll("\\s+", " "); }
    private String normalizeKey(String value) { return value == null ? "" : NON_WORD.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(""); }
    private boolean present(String value) { return value != null && !value.isBlank(); }
    private boolean validAsin(String value) { return value != null && value.matches("(?i)[A-Z0-9]{10}"); }
    private List<String> append(List<String> values, String value) { var result = new ArrayList<>(values); result.add(value); return List.copyOf(result); }

    private RetailerComparisonCandidate unavailable(ComparisonContext source, ComparisonResultStatus status) {
        return new RetailerComparisonCandidate(retailer.name(), null, null, null, null, null, null,
            source.category(), List.of(), null, null, null, null, "UNKNOWN", null, status, null);
    }

}
