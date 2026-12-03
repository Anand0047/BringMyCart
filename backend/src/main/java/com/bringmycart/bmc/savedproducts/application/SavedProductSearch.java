package com.bringmycart.bmc.savedproducts.application;

import java.math.BigDecimal;

import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;

public record SavedProductSearch(String query, Retailer retailer, ProductCategory category,
                                 BigDecimal minPrice, BigDecimal maxPrice, String availability,
                                 SavedProductSort sort) {
    public SavedProductSearch {
        if (query != null) query = query.trim();
        if (query != null && query.isBlank()) query = null;
        if (minPrice != null && minPrice.signum() < 0 || maxPrice != null && maxPrice.signum() < 0
            || minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0
            || minPrice != null && (minPrice.precision() > 12 || Math.max(0, minPrice.scale()) > 2)
            || maxPrice != null && (maxPrice.precision() > 12 || Math.max(0, maxPrice.scale()) > 2)) {
            throw new IllegalArgumentException("Invalid price range");
        }
        if (availability != null) {
            availability = availability.trim().toUpperCase(java.util.Locale.ROOT).replace(' ', '_');
            if (!java.util.Set.of("IN_STOCK", "OUT_OF_STOCK", "UNKNOWN").contains(availability)) {
                throw new IllegalArgumentException("Invalid availability");
            }
        }
        if (sort == null) sort = SavedProductSort.RECENT;
    }
}
