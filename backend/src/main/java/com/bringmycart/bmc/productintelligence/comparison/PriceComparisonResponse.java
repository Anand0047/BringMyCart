package com.bringmycart.bmc.productintelligence.comparison;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record PriceComparisonResponse(UUID savedProductId, String productName, String category,
                                      String variantLabel, String currency, String lowestPriceRetailer,
                                      BigDecimal lowestPrice, List<RetailerPriceResult> results) { }
