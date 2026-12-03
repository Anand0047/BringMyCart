package com.bringmycart.bmc.productintelligence.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.retailer.RetailerProductUrlValidator;
import com.bringmycart.bmc.retailer.ValidatedRetailerProductUrl;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PriceComparisonServiceTest {
    private final ExecutorService coordinator = Executors.newSingleThreadExecutor();
    private final ExecutorService providerExecutor = Executors.newFixedThreadPool(4);

    @AfterEach void stopExecutors() { coordinator.shutdownNow(); providerExecutor.shutdownNow(); }

    @Test
    void cacheSharesEquivalentPublicComparisonAcrossOwnersButRebindsSavedProductIdentity() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = mock(RetailerProductUrlValidator.class);
        var firstUser = UUID.randomUUID(); var secondUser = UUID.randomUUID();
        var firstId = UUID.randomUUID(); var secondId = UUID.randomUUID();
        when(loader.load(firstUser, firstId)).thenReturn(context(firstId, firstUser, ""));
        when(loader.load(secondUser, secondId)).thenReturn(context(secondId, secondUser, ""));
        when(validator.validate("https://www.amazon.in/dp/B0D2MW6L54"))
            .thenReturn(new ValidatedRetailerProductUrl(Retailer.AMAZON, "B0D2MW6L54", "https://www.amazon.in/dp/B0D2MW6L54",
                "https://www.amazon.in/dp/B0D2MW6L54", "B0D2MW6L54"));
        var provider = mock(RetailerComparisonProvider.class);
        when(provider.retailer()).thenReturn(Retailer.AMAZON);
        when(provider.compare(any(), eq("INR"), eq(""))).thenReturn(new RetailerComparisonCandidate("AMAZON", "B0D2MW6L54",
            null, "Brand", "Model", "", null, ProductCategory.OTHER, List.of(), "Observed item", null,
            new BigDecimal("10.00"), "INR", "IN_STOCK", "https://www.amazon.in/dp/B0D2MW6L54",
            ComparisonResultStatus.AVAILABLE, Instant.parse("2026-11-24T00:00:00Z")));
        Cache<ComparisonCacheConfiguration.ComparisonCacheKey,
            java.util.concurrent.CompletableFuture<PriceComparisonResponse>> cache =
                ComparisonCacheConfiguration.create(Ticker.systemTicker());
        // Both selected retailers must complete for this response to remain reusable across owners.
        var flipkart = mock(RetailerComparisonProvider.class);
        when(flipkart.retailer()).thenReturn(Retailer.FLIPKART);
        when(flipkart.compare(any(), eq("INR"), eq(""))).thenReturn(new RetailerComparisonCandidate("FLIPKART", null,
            null, null, null, null, null, ProductCategory.OTHER, List.of(), null, null, null, null, "UNKNOWN",
            null, ComparisonResultStatus.PRODUCT_NOT_FOUND, null));
        var service = new PriceComparisonService(loader, List.of(provider, flipkart), new ExactProductMatcher(), validator, cache, coordinator, providerExecutor);

        java.util.concurrent.CompletableFuture<PriceComparisonResponse> firstCall =
            java.util.concurrent.CompletableFuture.supplyAsync(() -> service.compare(firstUser, firstId, null));
        java.util.concurrent.CompletableFuture<PriceComparisonResponse> secondCall =
            java.util.concurrent.CompletableFuture.supplyAsync(() -> service.compare(secondUser, secondId, null));
        PriceComparisonResponse first = firstCall.join();
        PriceComparisonResponse second = secondCall.join();

        assertThat(first.lowestPrice()).isEqualByComparingTo("10.00");
        assertThat(first.savedProductId()).isEqualTo(firstId);
        assertThat(second.savedProductId()).isEqualTo(secondId);
        assertThat(second.results()).extracting(RetailerPriceResult::retailer)
            .containsExactly("AMAZON", "FLIPKART");
        verify(provider, times(1)).compare(any(), eq("INR"), eq(""));
    }

    @Test
    void variantAndPricingContextProduceSeparateCacheEntries() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = mock(RetailerProductUrlValidator.class);
        var user = UUID.randomUUID(); var one = UUID.randomUUID(); var two = UUID.randomUUID();
        when(loader.load(user, one)).thenReturn(context(one, user, "BLUE"));
        when(loader.load(user, two)).thenReturn(context(two, user, "RED"));
        when(validator.validate(anyString())).thenReturn(new ValidatedRetailerProductUrl(Retailer.AMAZON, "B0D2MW6L54",
            "https://www.amazon.in/dp/B0D2MW6L54", "https://www.amazon.in/dp/B0D2MW6L54", "B0D2MW6L54"));
        var provider = mock(RetailerComparisonProvider.class);
        when(provider.retailer()).thenReturn(Retailer.AMAZON);
        when(provider.compare(any(), anyString(), anyString())).thenAnswer(invocation -> {
            var ctx = (ComparisonContext) invocation.getArgument(0);
            return new RetailerComparisonCandidate("AMAZON", ctx.asin(), null, ctx.brand(), ctx.modelNumber(), ctx.variantKey(),
                ctx.variantLabel(), ctx.category(), ctx.attributes(), "item", null, new BigDecimal("10"), "INR", "IN_STOCK",
                ctx.canonicalUrl(), ComparisonResultStatus.AVAILABLE, Instant.now());
        });
        Cache<ComparisonCacheConfiguration.ComparisonCacheKey,
            java.util.concurrent.CompletableFuture<PriceComparisonResponse>> cache =
                ComparisonCacheConfiguration.create(Ticker.systemTicker());
        var service = new PriceComparisonService(loader, List.of(provider), new ExactProductMatcher(), validator, cache, coordinator, providerExecutor);

        service.compare(user, one, null); service.compare(user, two, null);
        verify(provider, times(2)).compare(any(), anyString(), anyString());
    }

    @Test
    void comparisonCacheExpiresAtFifteenMinutes() {
        var ticks = new java.util.concurrent.atomic.AtomicLong();
        var cache = ComparisonCacheConfiguration.create(ticks::get);
        var key = new ComparisonCacheConfiguration.ComparisonCacheKey("GTIN:1", "OTHER", "", "IN", "INR", "");
        cache.put(key, java.util.concurrent.CompletableFuture.completedFuture(null));
        assertThat(cache.getIfPresent(key)).isNotNull();
        ticks.addAndGet(java.time.Duration.ofMinutes(16).toNanos());
        cache.cleanUp();
        assertThat(cache.getIfPresent(key)).isNull();
    }

    @Test
    void configuredProviderFailureMapsToTemporaryUnavailable() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = mock(RetailerProductUrlValidator.class);
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        ComparisonContext subject = context(productId, userId, "");
        when(loader.load(userId, productId)).thenReturn(subject);
        var amazon = mock(RetailerComparisonProvider.class);
        when(amazon.retailer()).thenReturn(Retailer.AMAZON);
        when(amazon.compare(any(), eq("INR"), eq(""))).thenThrow(
            new ApiShCallException(ApiShCallException.Kind.REMOTE_FAILURE, 503));
        var service = new PriceComparisonService(loader, List.of(amazon), new ExactProductMatcher(), validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()), coordinator, providerExecutor);

        PriceComparisonResponse response = service.compare(userId, productId, null);

        assertThat(response.results()).filteredOn(result -> result.retailer().equals("AMAZON"))
            .singleElement().extracting(RetailerPriceResult::status)
            .isEqualTo(ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        verify(amazon).compare(any(), eq("INR"), eq(""));
    }

    @Test
    void verifiedChildAsinKeepsAQuoteWithoutStockButOnlyKnownInStockPricesCanWin() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = new RetailerProductUrlValidator(new com.bringmycart.bmc.savedproducts.validation.AmazonIndiaProductUrlValidator());
        UUID owner = UUID.randomUUID(), id = UUID.randomUUID();
        String asin = "B0D2MW6L54", url = "https://www.amazon.in/dp/" + asin;
        when(loader.load(owner,id)).thenReturn(new ComparisonContext(id,owner,Retailer.AMAZON,asin,asin,"Phone",
            null,null,null,null,null,ProductCategory.ELECTRONICS,url,null,null,"INR","UNKNOWN",List.of("Manufacturer address=Example","RAM=12 GB")));
        var amazon = mock(RetailerComparisonProvider.class);
        when(amazon.retailer()).thenReturn(Retailer.AMAZON);
        when(amazon.compare(any(),anyString(),anyString())).thenReturn(
            new RetailerComparisonCandidate("AMAZON",asin,null,null,null,null,null,ProductCategory.ELECTRONICS,
                List.of(),"Phone",null,BigDecimal.TEN,"INR","UNKNOWN",url,ComparisonResultStatus.AVAILABLE,Instant.now()),
            new RetailerComparisonCandidate("AMAZON",asin,null,null,null,null,null,ProductCategory.ELECTRONICS,
                List.of("RAM=8GB"),"Phone",null,BigDecimal.TEN,"INR","IN_STOCK",url,ComparisonResultStatus.AVAILABLE,Instant.now()));
        var service = new PriceComparisonService(loader,List.of(amazon),new ExactProductMatcher(),validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()),coordinator,providerExecutor);
        var first = service.compare(owner,id,null);
        assertThat(first.results().getFirst().currentPrice()).isEqualByComparingTo("10");
        assertThat(first.lowestPrice()).isNull();
        assertThat(service.compare(owner,id,"IN").results().getFirst().status())
            .isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
    }

    @Test
    void retailerDeadlinePreservesSuccessfulPartialResult() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = mock(RetailerProductUrlValidator.class);
        UUID owner = UUID.randomUUID(), id = UUID.randomUUID();
        var subject = context(id, owner, "");
        when(loader.load(owner, id)).thenReturn(subject);
        when(validator.validate(subject.canonicalUrl())).thenReturn(new ValidatedRetailerProductUrl(
            Retailer.AMAZON, subject.asin(), subject.canonicalUrl(), subject.canonicalUrl(), subject.asin()));
        var amazon = mock(RetailerComparisonProvider.class);
        when(amazon.retailer()).thenReturn(Retailer.AMAZON);
        when(amazon.compare(any(), anyString(), anyString())).thenReturn(new RetailerComparisonCandidate(
            "AMAZON", subject.asin(), subject.gtin(), subject.brand(), subject.modelNumber(), null, null,
            subject.category(), subject.attributes(), "Product", null, BigDecimal.TEN, "INR", "IN_STOCK",
            subject.canonicalUrl(), ComparisonResultStatus.AVAILABLE, Instant.now()));
        var flipkart = mock(RetailerComparisonProvider.class);
        when(flipkart.retailer()).thenReturn(Retailer.FLIPKART);
        when(flipkart.compare(any(), anyString(), anyString())).thenAnswer(invocation -> {
            Thread.sleep(500);
            return null;
        });
        var properties = new ApiShProperties();
        properties.setRetailerTimeout(java.time.Duration.ofMillis(50));
        properties.setOverallTimeout(java.time.Duration.ofMillis(200));
        var service = new PriceComparisonService(loader, List.of(amazon, flipkart), new ExactProductMatcher(),
            validator, ComparisonCacheConfiguration.create(Ticker.systemTicker()), coordinator, providerExecutor, properties);

        var response = service.compare(owner, id, null);

        assertThat(response.results()).extracting(RetailerPriceResult::status)
            .containsExactly(ComparisonResultStatus.AVAILABLE, ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        assertThat(response.lowestPrice()).isEqualByComparingTo("10");
    }

    @Test
    void overallDeadlineReturnsTemporaryResultsWithoutWaitingIndefinitely() {
        var loader = mock(ComparisonSubjectLoader.class);
        var validator = mock(RetailerProductUrlValidator.class);
        UUID owner = UUID.randomUUID(), id = UUID.randomUUID();
        var subject = context(id, owner, "");
        when(loader.load(owner, id)).thenReturn(subject);
        var slow = mock(RetailerComparisonProvider.class);
        when(slow.retailer()).thenReturn(Retailer.AMAZON);
        when(slow.compare(any(), anyString(), anyString())).thenAnswer(invocation -> {
            Thread.sleep(500);
            return null;
        });
        var properties = new ApiShProperties();
        properties.setRetailerTimeout(java.time.Duration.ofSeconds(1));
        properties.setOverallTimeout(java.time.Duration.ofMillis(50));
        var service = new PriceComparisonService(loader, List.of(slow), new ExactProductMatcher(), validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()), coordinator, providerExecutor, properties);

        long started = System.nanoTime();
        var response = service.compare(owner, id, null);
        long elapsedMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(elapsedMillis).isLessThan(400);
        assertThat(response.results().getFirst().status()).isEqualTo(ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
    }

    private ComparisonContext context(UUID id, UUID owner, String variant) {
        return new ComparisonContext(id, owner, Retailer.AMAZON, "B0D2MW6L54", "B0D2MW6L54", "Product", "Brand",
            "Model", "8901234567890", variant, variant.isEmpty() ? null : variant, ProductCategory.OTHER,
            "https://www.amazon.in/dp/B0D2MW6L54", null, null, "INR", "UNKNOWN", List.of());
    }
}
