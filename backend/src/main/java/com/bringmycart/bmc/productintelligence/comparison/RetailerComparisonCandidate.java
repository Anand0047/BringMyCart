package com.bringmycart.bmc.productintelligence.comparison;

import com.bringmycart.bmc.retailer.ProductIdentityFields;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;

/** Provider-neutral candidate and evidence used for server-side exact-match validation. */
public record RetailerComparisonCandidate(String retailer, String retailerProductId, String gtin, String brand,
    String modelNumber, String variantKey, String variantLabel, ProductCategory category, List<String> attributes,
    String productName, String imageUrl, BigDecimal currentPrice, String currency, String availability,
    String productUrl, ComparisonResultStatus status, Instant priceFetchedAt) {
    public RetailerComparisonCandidate {
        brand = ProductIdentityFields.brand(brand);
        modelNumber = ProductIdentityFields.model(modelNumber);
        attributes = ComparisonIdentity.attributes(productName, category, attributes);
    }
}
