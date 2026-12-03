package com.bringmycart.bmc.productintelligence.comparison;

import com.bringmycart.bmc.retailer.ProductIdentityFields;
import java.util.UUID;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;

public record ComparisonContext(UUID id, UUID ownerId, Retailer sourceRetailer, String retailerProductId,
                               String asin, String title, String brand, String modelNumber, String gtin,
                               String variantKey, String variantLabel, ProductCategory category,
                               String canonicalUrl, String imageUrl, java.math.BigDecimal price, String currency,
                               String availability, java.util.List<String> attributes) {
    public ComparisonContext {
        brand = ProductIdentityFields.brand(brand);
        modelNumber = ProductIdentityFields.model(modelNumber);
        if (modelNumber == null && attributes != null) {
            for (String attr : attributes) {
                String[] pair = attr.split("=", 2);
                if (pair.length == 2 && java.util.Set.of("mpn", "item model number", "model number")
                    .contains(ComparisonIdentity.key(pair[0]))) {
                    modelNumber = ProductIdentityFields.model(pair[1]);
                    if (modelNumber != null) break;
                }
            }
        }
        attributes = ComparisonIdentity.attributes(title, category, attributes);
    }
}
