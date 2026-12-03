package com.bringmycart.bmc.productintelligence.category;

import java.util.Collection;
import java.util.Locale;

import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import org.springframework.stereotype.Component;

/** Deterministic taxonomy mapping. Electrical appliances are classified before general home terms. */
@Component
public class ProductCategoryNormalizer {
    public ProductCategory normalize(Collection<String> sourceCategories) {
        return normalize(sourceCategories, null);
    }

    public ProductCategory normalize(Collection<String> sourceCategories, String title) {
        String value = sourceCategories == null ? "" : String.join(" ", sourceCategories).toLowerCase(Locale.ROOT);
        if (contains(value, "smartphone", "smart phone", "mobile phone", "cell phone", "tablet", "laptop",
            "notebook computer", "desktop computer", "headphone", "earbud", "television", "camera")) {
            return ProductCategory.ELECTRONICS;
        }
        if (contains(value, "phone case", "mobile case", "screen protector", "charger", "charging cable",
            "replacement ear", "laptop bag", "appliance cover")) return ProductCategory.ACCESSORIES;
        if (contains(value, "electronic", "computer", "gadget", "refrigerator", "washing machine",
            "air conditioner", "television", "microwave", "electrical appliance", "home appliance"))
            return ProductCategory.ELECTRONICS;
        if (contains(value, "footwear", "shoe", "sneaker", "sandals", "boots")) return ProductCategory.FOOTWEAR;
        if (contains(value, "beauty", "cosmetic", "skincare", "skin care", "personal care", "makeup")) {
            return ProductCategory.BEAUTY_PERSONAL_CARE;
        }
        if (contains(value, "accessories", "watch", "jewellery", "jewelry", "bag", "wallet")) {
            ProductCategory titleCategory = normalizeTitle(title);
            if (titleCategory == ProductCategory.ELECTRONICS) return titleCategory;
            return ProductCategory.ACCESSORIES;
        }
        if (contains(value, "fashion", "clothing", "apparel", "shirt", "dress", "jeans")) {
            return ProductCategory.FASHION;
        }
        if (contains(value, "home", "living", "furniture", "kitchen", "decor", "bedding")) {
            return ProductCategory.LIFESTYLE_HOME_LIVING;
        }
        return normalizeTitle(title);
    }

    public ProductCategory resolve(ProductCategory persisted, Collection<String> sourceCategories, String title) {
        if (persisted != null && persisted != ProductCategory.OTHER) return persisted;
        return normalize(sourceCategories, title);
    }

    private ProductCategory normalizeTitle(String title) {
        if (title == null || title.isBlank()) return ProductCategory.OTHER;
        String value = title.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (contains(value, " case for ", " cover for ", " charger for ", "screen protector", "replacement ear",
            "laptop bag", "washing machine cover", "shoe lace", "shoe care")) return ProductCategory.ACCESSORIES;
        // A named product type is useful evidence; a model-bearing '*phone 18' form also covers brand-less titles.
        if (contains(value, "smartphone", "mobile phone", "tablet", "laptop", "notebook", "headphones",
            "earbuds", "television", "washing machine", "refrigerator", "air conditioner", "microwave", "camera")
            || value.matches(".*\\b[\\p{L}]*phone\\s+\\d+[a-z0-9 -]*.*")) return ProductCategory.ELECTRONICS;
        if (contains(value, "running shoe", "sports shoe", "sneaker", "sandals", "boots")) return ProductCategory.FOOTWEAR;
        if (contains(value, "lipstick", "lip balm", "face serum", "skin care", "shampoo"))
            return ProductCategory.BEAUTY_PERSONAL_CARE;
        if (contains(value, " shirt", " dress", " jeans", "jacket")) return ProductCategory.FASHION;
        return ProductCategory.OTHER;
    }

    private boolean contains(String value, String... terms) {
        for (String term : terms) if (value.contains(term)) return true;
        return false;
    }
}
