package com.bringmycart.bmc.productintelligence.comparison;

import java.util.ArrayList;
import java.util.UUID;
import com.bringmycart.bmc.identity.exception.ApiException;
import com.bringmycart.bmc.savedproducts.domain.SavedProduct;
import com.bringmycart.bmc.savedproducts.infrastructure.SavedProductRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.bringmycart.bmc.productintelligence.category.ProductCategoryNormalizer;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;

@Service
public class ComparisonSubjectLoader {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ComparisonSubjectLoader.class);
    private final SavedProductRepository repository;
    private final ProductCategoryNormalizer categoryNormalizer;
    public ComparisonSubjectLoader(SavedProductRepository repository) { this(repository, new ProductCategoryNormalizer()); }
    @org.springframework.beans.factory.annotation.Autowired
    public ComparisonSubjectLoader(SavedProductRepository repository, ProductCategoryNormalizer categoryNormalizer) {
        this.repository = repository;
        this.categoryNormalizer = categoryNormalizer;
    }
    @Transactional
    public ComparisonContext load(UUID userId, UUID productId) {
        SavedProduct p = repository.findByIdAndUser_Id(productId, userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "saved_product_not_found", "Saved product not found"));
        var attributes = new ArrayList<String>();
        if (p.getVariantKey() != null && !p.getVariantKey().isBlank()) attributes.add("variant=" + p.getVariantKey());
        if (p.getVariantLabel() != null && !p.getVariantLabel().isBlank()) attributes.add("label=" + p.getVariantLabel());
        if (p.getSpecifications() != null && p.getSpecifications().isObject()) p.getSpecifications().fields().forEachRemaining(e -> {
            if (e.getValue().isValueNode() && !e.getValue().asText().isBlank()) attributes.add(e.getKey() + "=" + e.getValue().asText());
        });
        if (p.getSpecifications() != null && p.getSpecifications().isArray()) {
            for (var entry : p.getSpecifications()) {
                if (entry.path("name").isTextual() && entry.path("value").isValueNode() && !entry.path("value").isNull())
                    attributes.add(entry.path("name").asText() + "=" + entry.path("value").asText());
            }
        }
        var sourceCategories = new ArrayList<String>();
        if (p.getCategories() != null && p.getCategories().isArray()) for (var category : p.getCategories())
            if (category.isTextual() && !category.asText().isBlank()) sourceCategories.add(category.asText());
        ProductCategory resolvedCategory = categoryNormalizer.resolve(p.getProductCategory(), sourceCategories, p.getTitle());
        if (p.getProductCategory() == ProductCategory.OTHER && resolvedCategory != ProductCategory.OTHER)
            p.setProductCategory(resolvedCategory); // local repair from already-stored metadata; no provider request
        var subject = new ComparisonContext(p.getId(), userId, p.getRetailer(), p.getRetailerProductId(), p.getAsin(), p.getTitle(),
            p.getBrand(), p.getModelNumber(), p.getGtin(), p.getVariantKey(), p.getVariantLabel(), resolvedCategory,
            p.getCanonicalUrl(), p.getImageUrl(), p.getFinalPrice(), p.getCurrency(), p.getAvailability(), attributes);
        if (log.isDebugEnabled()) {
            String storedModel = com.bringmycart.bmc.retailer.ProductIdentityFields.model(p.getModelNumber());
            String provenance = subject.modelNumber() == null ? "missing" : storedModel == null ? "saved_specification" : "saved_metadata";
            log.debug("Comparison identity rawBrand={} rawModel={} normalizedBrand={} normalizedModel={} modelProvenance={} modelReliable={} commercialHeadingFromTitle={} category={}",
                ComparisonIdentity.diagnostic(p.getBrand()), ComparisonIdentity.identifierDiagnostic(p.getModelNumber()),
                ComparisonIdentity.diagnostic(subject.brand()), ComparisonIdentity.identifierDiagnostic(subject.modelNumber()),
                provenance, subject.modelNumber() != null, ComparisonIdentity.diagnostic(ComparisonIdentity.family(subject.title(), subject.brand())),
                resolvedCategory);
            for (String attr : subject.attributes()) {
                String[] pair = attr.split("=", 2);
                if (pair.length == 2 && java.util.Set.of("ram","storage","colour","size","capacity").contains(pair[0])) {
                    boolean fromSpecs = attributes.stream().anyMatch(raw -> raw.contains("=")
                        && ComparisonIdentity.key(raw.substring(0,raw.indexOf('='))).equals(pair[0]));
                    log.debug("Comparison identity attribute={} value={} origin={}", pair[0],
                        ComparisonIdentity.diagnostic(pair[1]), fromSpecs ? "saved_specification" : "title");
                }
            }
        }
        return subject;
    }
}
