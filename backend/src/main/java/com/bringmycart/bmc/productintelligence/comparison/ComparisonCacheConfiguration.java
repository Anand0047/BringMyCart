package com.bringmycart.bmc.productintelligence.comparison;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ComparisonCacheConfiguration {
    @Bean Cache<ComparisonCacheKey, CompletableFuture<PriceComparisonResponse>> priceComparisonCache() {
        return create(Ticker.systemTicker());
    }
    static Cache<ComparisonCacheKey, CompletableFuture<PriceComparisonResponse>> create(Ticker ticker) {
        return Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(15)).maximumSize(2_000).ticker(ticker).build();
    }
    record ComparisonCacheKey(String identity, String category, String variant, String market, String currency,
                             String deliveryLocation) { }
}
