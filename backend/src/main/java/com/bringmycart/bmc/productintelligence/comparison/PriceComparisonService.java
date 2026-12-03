package com.bringmycart.bmc.productintelligence.comparison;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.retailer.RetailerProductUrlValidator;
import com.bringmycart.bmc.savedproducts.application.ProductMetadataProviderException;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.github.benmanes.caffeine.cache.Cache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

@Service
public class PriceComparisonService {
    private static final Logger log = LoggerFactory.getLogger(PriceComparisonService.class);
    private final ComparisonSubjectLoader loader;
    private final Map<Retailer, RetailerComparisonProvider> providers;
    private final ExactProductMatcher matcher;
    private final RetailerProductUrlValidator urlValidator;
    private final Cache<ComparisonCacheConfiguration.ComparisonCacheKey, CompletableFuture<PriceComparisonResponse>> cache;
    private final Executor orchestrator;
    private final Executor providerExecutor;
    private final Duration providerTimeout;
    private final Duration overallTimeout;

    @Autowired
    public PriceComparisonService(ComparisonSubjectLoader loader, List<RetailerComparisonProvider> providers,
            ExactProductMatcher matcher, RetailerProductUrlValidator urlValidator,
            Cache<ComparisonCacheConfiguration.ComparisonCacheKey, CompletableFuture<PriceComparisonResponse>> cache,
            @Qualifier("comparisonOrchestrator") Executor orchestrator,
            @Qualifier("comparisonProviderExecutor") Executor providerExecutor, ApiShProperties properties) {
        this.loader = loader;
        this.providers = providers.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            RetailerComparisonProvider::retailer, p -> p, (a, b) -> a));
        this.matcher = matcher;
        this.urlValidator = urlValidator;
        this.cache = cache;
        this.orchestrator = orchestrator;
        this.providerExecutor = providerExecutor;
        this.providerTimeout = properties.getRetailerTimeout();
        this.overallTimeout = properties.getOverallTimeout();
    }

    PriceComparisonService(ComparisonSubjectLoader loader, List<RetailerComparisonProvider> providers,
            ExactProductMatcher matcher, RetailerProductUrlValidator urlValidator,
            Cache<ComparisonCacheConfiguration.ComparisonCacheKey, CompletableFuture<PriceComparisonResponse>> cache,
            Executor orchestrator, Executor providerExecutor) {
        this(loader, providers, matcher, urlValidator, cache, orchestrator, providerExecutor, new ApiShProperties());
    }

    public PriceComparisonResponse compare(UUID userId, UUID productId, String requestedLocation) {
        ComparisonContext subject = loader.load(userId, productId);
        // All comparison adapters are pinned to Indian marketplaces and return INR prices.
        String currency = "INR";
        String location = normalizeLocation(requestedLocation);
        var key = cacheKey(subject, currency, location);
        CompletableFuture<PriceComparisonResponse> result = cache.getIfPresent(key);
        log.info("Price comparison category={} retailers={} cache={}", subject.category(), selected(subject.category()), result == null ? "miss" : "hit");
        if (result == null) {
            var proposed = new CompletableFuture<PriceComparisonResponse>();
            var existing = cache.asMap().putIfAbsent(key, proposed);
            result = existing == null ? proposed : existing;
            if (existing == null) {
                try {
                    Instant deadline = Instant.now().plus(overallTimeout);
                    CompletableFuture.supplyAsync(() -> perform(subject, currency, location, deadline), orchestrator)
                        .whenComplete((response, error) -> {
                            if (error != null) { cache.invalidate(key); proposed.completeExceptionally(error); }
                            else { proposed.complete(response); if (!cacheable(response)) cache.invalidate(key); }
                        });
                } catch (java.util.concurrent.RejectedExecutionException saturated) {
                    cache.invalidate(key);
                    proposed.complete(temporaryResponse(subject, currency));
                }
            }
        } else log.debug("Price comparison cache hit category={} userScoped=false", subject.category());
        try { return rebind(result.get(overallTimeout.toMillis(), TimeUnit.MILLISECONDS), subject); }
        catch (TimeoutException e) { cache.invalidate(key); return temporaryResponse(subject, currency); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return temporaryResponse(subject, currency); }
        catch (ExecutionException e) { return temporaryResponse(subject, currency); }
    }

    private PriceComparisonResponse perform(ComparisonContext subject, String currency, String location, Instant deadline) {
        List<CompletableFuture<RetailerPriceResult>> calls = new ArrayList<>();
        for (Retailer retailer : selected(subject.category())) {
            RetailerComparisonProvider provider = providers.get(retailer);
            if (provider == null) { calls.add(CompletableFuture.completedFuture(unavailable(subject, retailer, ComparisonResultStatus.NOT_CONFIGURED))); continue; }
            try {
            var call = CompletableFuture.supplyAsync(() -> {
                try {
                    RetailerComparisonCandidate candidate = provider instanceof ApiShRetailerComparisonProvider apiSh
                        ? apiSh.compare(subject, currency, location, deadline)
                        : provider.compare(subject, currency, location);
                    return validate(candidate, subject, retailer, currency);
                }
                catch (ApiShCallException e) {
                    ComparisonResultStatus status = switch (e.kind()) {
                        case NOT_CONFIGURED, AUTHENTICATION, FORBIDDEN -> ComparisonResultStatus.NOT_CONFIGURED;
                        case APPLICATION_BUDGET_EXHAUSTED, PROVIDER_BUDGET_EXHAUSTED -> ComparisonResultStatus.CREDIT_BUDGET_EXHAUSTED;
                        default -> ComparisonResultStatus.TEMPORARILY_UNAVAILABLE;
                    };
                    log.warn("API.SH comparison failed retailer={} status={} category={}", retailer, e.status(), e.kind());
                    return unavailable(subject, retailer, status);
                }
                catch (ProductMetadataProviderException e) {
                    var status = e.getFailureType() == ProductMetadataProviderException.FailureType.NOT_CONFIGURED
                        ? ComparisonResultStatus.NOT_CONFIGURED : ComparisonResultStatus.TEMPORARILY_UNAVAILABLE;
                    log.warn("Price comparison provider failure retailer={} category={}", retailer, e.getFailureType());
                    return unavailable(subject, retailer, status);
                } catch (RuntimeException e) {
                    log.warn("Price comparison provider failure retailer={} exceptionType={}", retailer, e.getClass().getSimpleName());
                    return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
                }
            }, providerExecutor).completeOnTimeout(unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE),
                providerTimeout.toMillis(), TimeUnit.MILLISECONDS);
            calls.add(call);
            } catch (java.util.concurrent.RejectedExecutionException saturated) {
                calls.add(CompletableFuture.completedFuture(unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE)));
            }
        }
        CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();
        var rows = calls.stream().map(CompletableFuture::join).toList();
        rows.forEach(row -> log.info("Price comparison retailer={} finalStatus={}", row.retailer(), row.status()));
        return assemble(subject, currency, rows);
    }

    private RetailerPriceResult validate(RetailerComparisonCandidate candidate, ComparisonContext subject,
                                          Retailer retailer, String currency) {
        if (candidate == null || !retailer.name().equals(candidate.retailer()))
            return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        if (candidate.status() == ComparisonResultStatus.TEMPORARILY_UNAVAILABLE
            || candidate.status() == ComparisonResultStatus.NOT_CONFIGURED
            || candidate.status() == ComparisonResultStatus.CREDIT_BUDGET_EXHAUSTED
            || candidate.status() == ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH)
            return unavailable(subject, retailer, candidate.status());
        if (candidate.status() == ComparisonResultStatus.PRODUCT_NOT_FOUND)
            return unavailable(subject, retailer, ComparisonResultStatus.PRODUCT_NOT_FOUND);

        boolean sameRetailerId = retailer == subject.sourceRetailer()
            && present(subject.retailerProductId()) && subject.retailerProductId().equalsIgnoreCase(candidate.retailerProductId());
        String reason;
        String verificationPath;
        if (retailer == subject.sourceRetailer()) {
            reason = sameRetailerId ? matcher.conflictReason(subject, candidate.gtin(), candidate.brand(),
                candidate.modelNumber(), candidate.attributes()) : "conflicting_retailer_id";
            if (reason == null && !knownVariantAgrees(subject, candidate)) reason = "selected_variant_unverified";
            verificationPath = "same_retailer_identifier";
        } else {
            var verification = matcher.verify(crossRetailerSubject(subject), new ExactProductMatcher.Candidate(
                candidate.gtin(), candidate.brand(), candidate.modelNumber(), candidate.variantKey(),
                candidate.variantLabel(), candidate.category(), candidate.attributes(), candidate.productName()));
            reason = verification.matched() ? null : verification.reason();
            verificationPath = verification.path();
        }
        log.debug("Comparison final verification retailer={} sameRetailerId={} path={} outcome={}", retailer,
            sameRetailerId, verificationPath, reason == null ? "verified" : reason);
        if (reason != null) return unavailable(subject, retailer, ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        if (candidate.productUrl() == null) return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        try {
            var url = urlValidator.validate(candidate.productUrl());
            if (url.retailer() != retailer || !url.productId().equalsIgnoreCase(candidate.retailerProductId()))
                return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        } catch (RuntimeException e) { return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE); }
        if (candidate.currentPrice() != null && (candidate.currentPrice().signum() <= 0 || !currency.equalsIgnoreCase(candidate.currency())))
            return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        if (candidate.status() == ComparisonResultStatus.AVAILABLE && candidate.currentPrice() == null)
            return unavailable(subject, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        return new RetailerPriceResult(retailer.name(), candidate.productName(), safeImage(candidate.imageUrl()),
            candidate.currentPrice(), candidate.currency(), candidate.availability(), candidate.productUrl(),
            candidate.variantLabel(), candidate.status(), candidate.priceFetchedAt());
    }

    private boolean knownVariantAgrees(ComparisonContext source, RetailerComparisonCandidate candidate) {
        if (present(source.variantKey()) && !source.variantKey().equalsIgnoreCase(candidate.variantKey())) return false;
        if (source.sourceRetailer() == Retailer.AMAZON && present(source.asin())) {
            return source.asin().equalsIgnoreCase(candidate.retailerProductId())
                && (!present(source.variantLabel()) || !present(candidate.variantLabel())
                    || source.variantLabel().equalsIgnoreCase(candidate.variantLabel()));
        }
        if (present(source.variantLabel()) && (candidate.variantLabel() == null
            || !candidate.variantLabel().toLowerCase(Locale.ROOT).contains(source.variantLabel().toLowerCase(Locale.ROOT)))) return false;
        var expected = source.attributes() == null ? List.<String>of() : source.attributes().stream()
            .filter(value -> !value.regionMatches(true, 0, "variant=", 0, 8)
                && !value.regionMatches(true, 0, "label=", 0, 6)).toList();
        var actual = candidate.attributes() == null ? List.<String>of() : candidate.attributes();
        return expected.stream().allMatch(value -> actual.stream().anyMatch(other -> value.equalsIgnoreCase(other)));
    }

    private ComparisonContext crossRetailerSubject(ComparisonContext source) {
        // Retailer-local variant IDs are not portable identity keys. Cross-retailer matches
        // compare structured variant attributes and labels instead.
        return new ComparisonContext(source.id(), source.ownerId(), source.sourceRetailer(), source.retailerProductId(),
            source.asin(), source.title(), source.brand(), source.modelNumber(), source.gtin(), null, source.variantLabel(),
            source.category(), source.canonicalUrl(), source.imageUrl(), source.price(), source.currency(),
            source.availability(), source.attributes());
    }

    private boolean present(String value) { return value != null && !value.isBlank(); }
    private String safeImage(String value) {
        if (value == null) return null;
        try {
            var uri = java.net.URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException e) { return null; }
    }

    private PriceComparisonResponse assemble(ComparisonContext s, String currency, List<RetailerPriceResult> rows) {
        var lowest = rows.stream().filter(r -> r.status() == ComparisonResultStatus.AVAILABLE && r.currentPrice() != null
            && "IN_STOCK".equals(r.availability()) && r.currentPrice().signum() > 0 && currency.equalsIgnoreCase(r.currency()))
            .min(Comparator.comparing(RetailerPriceResult::currentPrice)).orElse(null);
        return new PriceComparisonResponse(s.id(), s.title(), s.category().name(), s.variantLabel(), currency,
            lowest == null ? null : lowest.retailer(), lowest == null ? null : lowest.currentPrice(), List.copyOf(rows));
    }
    private PriceComparisonResponse rebind(PriceComparisonResponse cached, ComparisonContext subject) {
        return new PriceComparisonResponse(subject.id(), subject.title(), subject.category().name(), subject.variantLabel(),
            cached.currency(), cached.lowestPriceRetailer(), cached.lowestPrice(), cached.results());
    }
    private PriceComparisonResponse temporaryResponse(ComparisonContext s, String c) {
        return assemble(s, c, selected(s.category()).stream()
            .map(retailer -> unavailable(s, retailer, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE)).toList());
    }
    private RetailerPriceResult unavailable(ComparisonContext s, Retailer r, ComparisonResultStatus status) {
        return new RetailerPriceResult(r.name(), null, null, null, null, "UNKNOWN", null, s.variantLabel(), status, null);
    }
    public static List<Retailer> selected(ProductCategory c) {
        var result = new ArrayList<>(List.of(Retailer.AMAZON, Retailer.FLIPKART));
        if (c == ProductCategory.ELECTRONICS) result.add(Retailer.CROMA);
        if (c == ProductCategory.FASHION || c == ProductCategory.FOOTWEAR || c == ProductCategory.ACCESSORIES
            || c == ProductCategory.BEAUTY_PERSONAL_CARE || c == ProductCategory.LIFESTYLE_HOME_LIVING) result.add(Retailer.MYNTRA);
        return List.copyOf(result);
    }
    private boolean cacheable(PriceComparisonResponse r) {
        return !r.results().isEmpty() && r.results().stream().noneMatch(x -> x.status() == ComparisonResultStatus.TEMPORARILY_UNAVAILABLE)
            && r.results().stream().noneMatch(x -> x.status() == ComparisonResultStatus.NOT_CONFIGURED
                || x.status() == ComparisonResultStatus.CREDIT_BUDGET_EXHAUSTED)
            && r.results().stream().anyMatch(x -> x.status() != ComparisonResultStatus.NOT_CONFIGURED);
    }
    private ComparisonCacheConfiguration.ComparisonCacheKey cacheKey(ComparisonContext p, String currency, String location) {
        String identity = p.gtin() != null && !p.gtin().isBlank() ? "GTIN:" + p.gtin().trim().toUpperCase(Locale.ROOT)
            : p.brand() != null && p.modelNumber() != null ? "MODEL:" + p.brand().trim().toLowerCase(Locale.ROOT) + ":" + p.modelNumber().trim().toLowerCase(Locale.ROOT)
            : p.sourceRetailer().name() + ":" + p.retailerProductId();
        var attributes = p.attributes() == null ? List.<String>of() : p.attributes();
        String variant = (p.variantKey() == null ? "" : p.variantKey()) + "|"
            + (p.variantLabel() == null ? "" : p.variantLabel()) + "|"
            + attributes.stream().map(v -> v.trim().toLowerCase(Locale.ROOT)).sorted().collect(java.util.stream.Collectors.joining(";"));
        return new ComparisonCacheConfiguration.ComparisonCacheKey(identity, p.category().name(), variant, "IN", currency, location);
    }
    private String normalizeLocation(String value) {
        if (value == null || value.isBlank()) return "";
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return normalized.matches("[A-Z0-9 -]{1,64}") ? normalized : "";
    }
}
