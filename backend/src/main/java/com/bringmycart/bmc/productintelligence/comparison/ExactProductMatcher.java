package com.bringmycart.bmc.productintelligence.comparison;

import com.bringmycart.bmc.retailer.ProductIdentityFields;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Deterministic exact-identity policy. Search-title similarity is never an acceptance path. */
@Component
public class ExactProductMatcher {
    private static final String MANUFACTURER_PATH = "manufacturer_identifier";
    private static final Pattern NON_NEW = Pattern.compile(
        "\\b(?:refurbished|renewed|used|pre[- ]?owned|open[- ]box|second[- ]hand)\\b");
    private static final Pattern NEW_LISTING = Pattern.compile("\\b(?:brand[- ]new|factory[- ]sealed)\\b");

    public boolean matches(ComparisonContext source, Candidate candidate) {
        return verify(source, candidate).matched();
    }

    Verification verify(ComparisonContext source, Candidate candidate) {
        if (source == null || candidate == null) return Verification.rejected("missing_identity", "none");
        if (candidate.category() != source.category()) return Verification.rejected("conflicting_category", "none");
        if (present(source.variantKey())) {
            if (!present(candidate.variantKey())) return Verification.rejected("missing_required_variant", "variant");
            if (!norm(source.variantKey()).equals(norm(candidate.variantKey())))
                return Verification.rejected("conflicting_variant", "variant");
        }
        if (present(source.variantLabel())
            && !norm(candidate.variantLabel()).contains(norm(source.variantLabel())))
            return Verification.rejected(present(candidate.variantLabel()) ? "conflicting_variant_label"
                : "missing_required_variant_label", "variant");
        if (present(source.variantKey())
            && !relevant(source.attributes(), source.category()).equals(relevant(candidate.attributes(), source.category())))
            return Verification.rejected("conflicting_variant_evidence", "variant");

        String conflict = conflictReason(source, candidate.gtin(), candidate.brand(), candidate.modelNumber(),
            candidate.attributes());
        if (conflict != null) return Verification.rejected(conflict, "conflict");
        if (differentIdentifier(attribute(source.attributes(), "mpn"), attribute(candidate.attributes(), "mpn")))
            return Verification.rejected("conflicting_manufacturer_part_number", "conflict");
        String titleConflict = ComparisonIdentity.titleConflict(source, candidate.productName());
        if (titleConflict != null) return Verification.rejected(titleConflict, "conflict");

        String sourceCondition = listingCondition(source.attributes(), source.title());
        String candidateCondition = listingCondition(candidate.attributes(), candidate.productName());
        if ("non_new".equals(sourceCondition) != "non_new".equals(candidateCondition))
            return Verification.rejected("conflicting_condition", "conflict");

        boolean gtinMatch = present(source.gtin()) && present(candidate.gtin())
            && norm(source.gtin()).equals(norm(candidate.gtin()));
        if (gtinMatch) return verifyRequiredAttributes(source, candidate.attributes(), "universal_identifier");

        boolean manufacturerMatch = present(source.brand()) && present(candidate.brand())
            && present(source.modelNumber()) && present(candidate.modelNumber())
            && norm(source.brand()).equals(norm(candidate.brand()))
            && identifierNorm(source.modelNumber()).equals(identifierNorm(candidate.modelNumber()));
        if (manufacturerMatch) {
            if (samePhonePartNumber(source, candidate)) {
                if (!"new".equals(candidateCondition) || "ambiguous".equals(sourceCondition))
                    return Verification.rejected("unverified_listing_condition", MANUFACTURER_PATH);
                return verifyRequiredAttributes(source, candidate.attributes(), MANUFACTURER_PATH,
                    Set.of("ram", "condition"));
            }
            return verifyRequiredAttributes(source, candidate.attributes(), MANUFACTURER_PATH);
        }

        return verifyCommercialIdentity(source, candidate);
    }

    String conflictReason(ComparisonContext source, String gtin, String brand, String model, List<String> attributes) {
        if (different(source.gtin(), gtin)) return "conflicting_gtin";
        if (different(source.brand(), brand)) return "conflicting_brand";
        if (differentIdentifier(source.modelNumber(), model)) return "conflicting_model";
        var expected = relevant(source.attributes(), source.category());
        var observed = relevant(attributes, source.category());
        for (var entry : expected.entrySet())
            if (different(entry.getValue(), observed.get(entry.getKey()))) return "conflicting_" + entry.getKey();
        return null;
    }

    private Verification verifyRequiredAttributes(ComparisonContext source, List<String> candidateAttributes, String path) {
        return verifyRequiredAttributes(source, candidateAttributes, path, Set.of());
    }

    private Verification verifyRequiredAttributes(ComparisonContext source, List<String> candidateAttributes,
                                                 String path, Set<String> optional) {
        Map<String, String> expected = relevant(source.attributes(), source.category());
        Map<String, String> observed = relevant(candidateAttributes, source.category());
        if ("commercial_identity".equals(path)) {
            String type = ComparisonIdentity.productType(source.title());
            if ("SMARTPHONE".equals(type) || "TABLET".equals(type)) {
                for (String key : List.of("storage", "colour")) {
                    if (!expected.containsKey(key)) return Verification.rejected("missing_source_" + key, path);
                }
            }
        }
        if (expected.isEmpty() && !"universal_identifier".equals(path))
            return Verification.rejected("insufficient_identity_evidence", path);
        for (var entry : expected.entrySet()) {
            String actual = observed.get(entry.getKey());
            if (!present(actual)) {
                if (optional.contains(entry.getKey())) continue;
                return Verification.rejected("missing_required_" + entry.getKey(), path);
            }
            if (!entry.getValue().equals(actual))
                return Verification.rejected("conflicting_" + entry.getKey(), path);
        }
        for (String key : observed.keySet()) {
            if (!expected.containsKey(key) && !optional.contains(key))
                return Verification.rejected("missing_source_" + key, path);
        }
        return Verification.accepted(path);
    }

    private boolean samePhonePartNumber(ComparisonContext source, Candidate candidate) {
        String part = identifierNorm(attribute(source.attributes(), "mpn"));
        if (part.isEmpty() || !part.equals(identifierNorm(attribute(candidate.attributes(), "mpn")))) return false;
        if (!"SMARTPHONE".equals(ComparisonIdentity.productType(source.title()))
            || !"SMARTPHONE".equals(ComparisonIdentity.productType(candidate.productName()))
            || !ComparisonIdentity.sameCommercialModel(source.title(), candidate.productName(), source.brand()))
            return false;
        var expected = relevant(source.attributes(), source.category());
        var observed = relevant(candidate.attributes(), source.category());
        return List.of("storage", "colour").stream()
            .allMatch(key -> present(expected.get(key)) && expected.get(key).equals(observed.get(key)));
    }

    private String listingCondition(List<String> attributes, String title) {
        String condition = norm(attribute(attributes, "condition"));
        String listingTitle = norm(title);
        if (NON_NEW.matcher(condition).find() || NON_NEW.matcher(listingTitle).find()) return "non_new";
        if (condition.equals("new") || NEW_LISTING.matcher(condition).matches()) return "new";
        if (present(condition)) return "ambiguous";
        return NEW_LISTING.matcher(listingTitle).find() ? "new" : "missing";
    }

    private String attribute(List<String> attributes, String key) {
        if (attributes != null) for (String entry : attributes) {
            int separator = entry.indexOf('=');
            if (separator > 0 && key.equals(ComparisonIdentity.key(entry.substring(0, separator))))
                return entry.substring(separator + 1);
        }
        return null;
    }

    Map<String, String> relevantAttributes(List<String> attributes, ProductCategory category) {
        return Map.copyOf(relevant(attributes, category));
    }

    private Verification verifyCommercialIdentity(ComparisonContext source, Candidate candidate) {
        if (!present(source.brand())) return Verification.rejected("missing_source_brand", "commercial_identity");
        if (!present(candidate.brand())) return Verification.rejected("missing_candidate_brand", "commercial_identity");
        if (!norm(source.brand()).equals(norm(candidate.brand())))
            return Verification.rejected("conflicting_brand", "commercial_identity");
        if (!present(candidate.productName()))
            return Verification.rejected("missing_candidate_commercial_model", "commercial_identity");

        if (!ComparisonIdentity.sameCommercialModel(source.title(), candidate.productName(), source.brand()))
            return Verification.rejected("conflicting_commercial_model", "commercial_identity");
        return verifyRequiredAttributes(source, candidate.attributes(), "commercial_identity");
    }

    private boolean present(String value) { return value != null && !value.isBlank(); }
    private boolean different(String expected, String observed) {
        return present(expected) && present(observed) && !norm(expected).equals(norm(observed));
    }
    private boolean differentIdentifier(String expected, String observed) {
        return present(expected) && present(observed) && !identifierNorm(expected).equals(identifierNorm(observed));
    }
    private String identifierNorm(String value) {
        String key = ProductIdentityFields.manufacturerIdentifierKey(value);
        return key == null ? "" : key;
    }
    private String norm(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT)
            .replaceAll("(?<=\\d)\\s+(?=gb\\b|tb\\b|ml\\b)", "");
    }

    private Map<String, String> relevant(List<String> attributes, ProductCategory category) {
        Set<String> keys = switch (category) {
            case ELECTRONICS -> Set.of("ram", "storage", "colour", "color", "generation", "condition",
                "configuration", "capacity", "processor");
            case FASHION, FOOTWEAR, ACCESSORIES -> Set.of("size", "colour", "color", "style", "gender");
            case BEAUTY_PERSONAL_CARE -> Set.of("quantity", "volume", "pack", "formulation", "shade");
            case LIFESTYLE_HOME_LIVING -> Set.of("size", "dimensions", "material", "capacity", "colour", "color");
            case OTHER -> Set.of("variant", "condition");
        };
        var result = new TreeMap<String, String>();
        if (attributes == null) return result;
        for (String attribute : attributes) {
            int separator = attribute.indexOf('=');
            if (separator <= 0 || separator == attribute.length() - 1) continue;
            String key = canonicalKey(norm(attribute.substring(0, separator)));
            if (keys.contains(key)) result.put(key, norm(attribute.substring(separator + 1)));
        }
        return result;
    }

    private String canonicalKey(String key) {
        return switch (key) {
            case "color" -> "colour";
            case "internal storage", "memory storage capacity" -> "storage";
            case "ram memory installed size" -> "ram";
            default -> key;
        };
    }

    record Verification(boolean matched, String reason, String path) {
        static Verification accepted(String path) { return new Verification(true, "verified", path); }
        static Verification rejected(String reason, String path) { return new Verification(false, reason, path); }
    }

    public record Candidate(String gtin, String brand, String modelNumber, String variantKey, String variantLabel,
        ProductCategory category, List<String> attributes, String productName) {
        public Candidate(String gtin, String brand, String modelNumber, String variantKey, String variantLabel,
                         ProductCategory category, List<String> attributes) {
            this(gtin, brand, modelNumber, variantKey, variantLabel, category, attributes, null);
        }
        public Candidate {
            brand = ProductIdentityFields.brand(brand);
            modelNumber = ProductIdentityFields.model(modelNumber);
        }
    }
}
