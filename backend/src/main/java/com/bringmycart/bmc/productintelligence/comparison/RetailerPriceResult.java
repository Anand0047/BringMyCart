package com.bringmycart.bmc.productintelligence.comparison;

import java.math.BigDecimal;
import java.time.Instant;

public record RetailerPriceResult(String retailer, String productName, String imageUrl, BigDecimal currentPrice,
                                 String currency, String availability, String productUrl, String variantLabel,
                                 ComparisonResultStatus status, Instant priceFetchedAt) { }
