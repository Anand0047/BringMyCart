package com.bringmycart.bmc;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.bringmycart.bmc.productintelligence.category.ProductCategoryNormalizer;
import com.bringmycart.bmc.productintelligence.comparison.ComparisonContext;
import com.bringmycart.bmc.productintelligence.comparison.ExactProductMatcher;
import com.bringmycart.bmc.productintelligence.comparison.PriceComparisonService;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.bringmycart.bmc.savedproducts.application.SavedProductSearch;
import com.bringmycart.bmc.savedproducts.application.SavedProductSort;

class ProductIntelligenceTest {
    private final ProductCategoryNormalizer normalizer = new ProductCategoryNormalizer();

    @Test
    void electricalAppliancesTakePrecedenceOverHomeLiving() {
        assertThat(normalizer.normalize(List.of("Home appliances", "Washing Machine")))
            .isEqualTo(ProductCategory.ELECTRONICS);
        assertThat(normalizer.normalize(List.of("Home decor"))).isEqualTo(ProductCategory.LIFESTYLE_HOME_LIVING);
    }

    @Test
    void categoryMappingCoversTheComparisonTaxonomy() {
        assertThat(normalizer.normalize(List.of("Fashion / Footwear"))).isEqualTo(ProductCategory.FOOTWEAR);
        assertThat(normalizer.normalize(List.of("Beauty and personal care"))).isEqualTo(ProductCategory.BEAUTY_PERSONAL_CARE);
        assertThat(normalizer.normalize(List.of("Fashion accessories"))).isEqualTo(ProductCategory.ACCESSORIES);
        assertThat(normalizer.normalize(List.of())).isEqualTo(ProductCategory.OTHER);
    }

    @Test
    void smartphoneCategoryUsesStructuredEvidenceThenConservativeTitleFallback() {
        assertThat(normalizer.normalize(List.of("Electronics", "Cell Phones & Accessories", "Smartphones"), "Unknown"))
            .isEqualTo(ProductCategory.ELECTRONICS);
        assertThat(normalizer.normalize(List.of(), "iPhone 18 Pro (256 GB) - Silver"))
            .isEqualTo(ProductCategory.ELECTRONICS);
        assertThat(normalizer.normalize(List.of("Mobiles & Accessories"),
            "iPhone 18 Pro (256 GB) - Silver"))
            .isEqualTo(ProductCategory.ELECTRONICS);
        assertThat(normalizer.normalize(List.of(), "Protective case for iPhone 18 Pro"))
            .isEqualTo(ProductCategory.ACCESSORIES);
        assertThat(normalizer.normalize(List.of(), "Handmade collectible item 18"))
            .isEqualTo(ProductCategory.OTHER);
        assertThat(normalizer.resolve(ProductCategory.OTHER, List.of(), "iPhone 18 Pro (256 GB) - Silver"))
            .isEqualTo(ProductCategory.ELECTRONICS);
    }

    @Test
    void comparisonRetailerSelectionUsesCategoryRegardlessOfSourceRetailer() {
        assertThat(PriceComparisonService.selected(ProductCategory.ELECTRONICS))
            .containsExactly(Retailer.AMAZON, Retailer.FLIPKART, Retailer.CROMA);
        assertThat(PriceComparisonService.selected(ProductCategory.FOOTWEAR))
            .containsExactly(Retailer.AMAZON, Retailer.FLIPKART, Retailer.MYNTRA);
        assertThat(PriceComparisonService.selected(ProductCategory.OTHER))
            .containsExactly(Retailer.AMAZON, Retailer.FLIPKART);
    }

    @Test
    void productMatcherRequiresExactIdentifiersAndVariantAgreement() {
        var source = context("GTIN001234567890", "Acme", "M100", "black", "Size L");
        var matcher = new ExactProductMatcher();
        var exact = new ExactProductMatcher.Candidate("GTIN001234567890", "Acme", "M100", "black", "Size L",
            ProductCategory.ELECTRONICS, List.of("RAM=8GB"));
        assertThat(matcher.matches(source, exact)).isTrue();
        assertThat(matcher.matches(source, new ExactProductMatcher.Candidate(null, "Acme", "M101", "black", "Size L",
            ProductCategory.ELECTRONICS, List.of("RAM=8GB")))).isFalse();
        assertThat(matcher.matches(source, new ExactProductMatcher.Candidate("GTIN001234567890", "Acme", "M100", "blue", "Size L",
            ProductCategory.ELECTRONICS, List.of("RAM=8GB")))).isFalse();
        assertThat(matcher.matches(source, new ExactProductMatcher.Candidate("GTIN001234567890", "Acme", "M100", "black", "Size L",
            ProductCategory.ELECTRONICS, List.of("RAM=8GB", "Color=Silver")))).isFalse();
        assertThat(matcher.matches(source, new ExactProductMatcher.Candidate(null, "Acme", "M100", "black", "Size L",
            ProductCategory.ELECTRONICS, List.of("RAM=8GB", "Color=Silver")))).isFalse();
        assertThat(matcher.matches(source, new ExactProductMatcher.Candidate(null, "Acme", null, null, null,
            ProductCategory.ELECTRONICS, List.of()))).isFalse();
    }

    @Test
    void savedProductSearchNormalizesWhitespaceAndRejectsInvalidPriceRanges() {
        var empty = new SavedProductSearch("  ", null, null, null, null, null, null);
        assertThat(empty.query()).isNull();
        assertThat(empty.sort()).isEqualTo(SavedProductSort.RECENT);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            new SavedProductSearch("x", null, null, new java.math.BigDecimal("20"), new java.math.BigDecimal("10"), null, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new SavedProductSearch("head", Retailer.AMAZON, ProductCategory.ELECTRONICS,
            java.math.BigDecimal.ZERO, new java.math.BigDecimal("100"), "in stock", SavedProductSort.OLDEST).availability())
            .isEqualTo("IN_STOCK");
    }

    private ComparisonContext context(String gtin, String brand, String model, String variant, String label) {
        return new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.MEESHO, "external-1", null,
            "Name", brand, model, gtin, variant, label, ProductCategory.ELECTRONICS,
            "https://www.meesho.com/sample/p/item1", null, null, "INR", "UNKNOWN", List.of("RAM=8GB"));
    }
}
