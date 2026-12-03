package com.bringmycart.bmc.savedproducts.application;

import java.util.UUID;
import java.time.Instant;

import com.bringmycart.bmc.identity.domain.UserAccount;
import com.bringmycart.bmc.identity.exception.ApiException;
import com.bringmycart.bmc.identity.infrastructure.UserAccountRepository;
import com.bringmycart.bmc.savedproducts.domain.SavedProduct;
import com.bringmycart.bmc.savedproducts.infrastructure.SavedProductRepository;
import com.bringmycart.bmc.retailer.RetailerProductUrlValidator;
import com.bringmycart.bmc.retailer.ValidatedRetailerProductUrl;
import com.bringmycart.bmc.savedproducts.api.dto.ExtensionProductMetadata;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;

@Service
public class SavedProductService {
    private final SavedProductRepository savedProductRepository;
    private final UserAccountRepository userAccountRepository;
    private final RetailerProductUrlValidator urlValidator;
    private final ApplicationEventPublisher eventPublisher;
    private final ProductEnrichmentProperties enrichmentProperties;

    public SavedProductService(SavedProductRepository savedProductRepository,
                               UserAccountRepository userAccountRepository,
                               RetailerProductUrlValidator urlValidator,
                               ApplicationEventPublisher eventPublisher,
                               ProductEnrichmentProperties enrichmentProperties) {
        this.savedProductRepository = savedProductRepository;
        this.userAccountRepository = userAccountRepository;
        this.urlValidator = urlValidator;
        this.eventPublisher = eventPublisher;
        this.enrichmentProperties = enrichmentProperties;
    }

    @Transactional
    public SavedProduct save(UUID authenticatedUserId, String submittedUrl) {
        return save(authenticatedUserId, submittedUrl, null);
    }

    @Transactional
    public SavedProduct save(UUID authenticatedUserId, String submittedUrl, ExtensionProductMetadata clientMetadata) {
        ValidatedRetailerProductUrl productUrl = urlValidator.validate(submittedUrl);
        UserAccount user = currentUser(authenticatedUserId);

        String variantKey = productUrl.variantId() == null ? "" : productUrl.variantId();
        if (savedProductRepository.existsByUser_IdAndRetailerAndRetailerProductIdAndVariantKey(
            user.getId(), productUrl.retailer(), productUrl.productId(), variantKey)) {
            throw duplicateProduct();
        }

        try {
            SavedProduct savedProduct = new SavedProduct(user, productUrl.retailer(), productUrl.productId(),
                productUrl.asin(), productUrl.originalUrl(), productUrl.canonicalUrl(), variantKey,
                productUrl.variantLabel());
            if (clientMetadata != null && productUrl.retailer() != com.bringmycart.bmc.retailer.Retailer.AMAZON) {
                savedProduct.applyClientMetadata(clean(clientMetadata.title(), 500), clean(clientMetadata.brand(), 255),
                    safeImage(clientMetadata.imageUrl()), safePrice(clientMetadata.price()),
                    clientMetadata.currency() == null ? "INR" : "INR", clean(clientMetadata.availability(), 32));
            }
            savedProduct = savedProductRepository.saveAndFlush(savedProduct);
            eventPublisher.publishEvent(new SavedProductCreatedEvent(savedProduct.getId()));
            return savedProduct;
        } catch (DataIntegrityViolationException exception) {
            // The constraint remains authoritative when simultaneous requests race past the pre-check.
            throw duplicateProduct();
        }
    }

    private String clean(String value, int maxLength) {
        if (value == null) return null;
        String clean = org.jsoup.Jsoup.parseBodyFragment(value).text().trim();
        return clean.isBlank() ? null : clean.substring(0, Math.min(clean.length(), maxLength));
    }

    private String safeImage(String value) {
        if (value == null) return null;
        try {
            java.net.URI uri = java.net.URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException exception) { return null; }
    }

    private java.math.BigDecimal safePrice(java.math.BigDecimal value) {
        return value != null && value.signum() > 0 && value.precision() <= 12 && value.scale() <= 2 ? value : null;
    }

    @Transactional(readOnly = true)
    public Page<SavedProduct> list(UUID authenticatedUserId, Pageable pageable) {
        currentUser(authenticatedUserId);
        return savedProductRepository.findAllByUser_Id(authenticatedUserId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<SavedProduct> search(UUID authenticatedUserId, Pageable pageable, SavedProductSearch filters) {
        currentUser(authenticatedUserId);
        org.springframework.data.jpa.domain.Specification<SavedProduct> spec =
            (root, query, cb) -> cb.equal(root.get("user").get("id"), authenticatedUserId);
        if (filters.query() != null) {
            String term = "%" + filters.query().toLowerCase(java.util.Locale.ROOT).replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_") + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.get("title")), term, '\\'));
        }
        if (filters.retailer() != null) spec = spec.and((root, query, cb) -> cb.equal(root.get("retailer"), filters.retailer()));
        if (filters.category() != null) spec = spec.and((root, query, cb) -> cb.equal(root.get("productCategory"), filters.category()));
        if (filters.minPrice() != null) spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("finalPrice"), filters.minPrice()));
        if (filters.maxPrice() != null) spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("finalPrice"), filters.maxPrice()));
        if (filters.availability() != null) spec = spec.and((root, query, cb) -> {
            var normalizedAvailability = cb.function("replace", String.class, root.<String>get("availability"),
                cb.literal(" "), cb.literal("_"));
            return cb.equal(cb.upper(normalizedAvailability), filters.availability());
        });
        return savedProductRepository.findAll(spec, pageable);
    }

    @Transactional
    public void delete(UUID authenticatedUserId, UUID savedProductId) {
        SavedProduct product = savedProductRepository.findByIdAndUser_Id(savedProductId, authenticatedUserId)
            .orElseThrow(this::savedProductNotFound);
        savedProductRepository.delete(product);
    }

    @Transactional
    public void requestManualRefresh(UUID authenticatedUserId, UUID savedProductId) {
        Instant now = Instant.now();
        int reserved = savedProductRepository.reserveManualRefresh(savedProductId, authenticatedUserId, now,
            now.minus(enrichmentProperties.getManualRefreshCooldown()));
        if (reserved == 1) {
            eventPublisher.publishEvent(new SavedProductRefreshRequestedEvent(savedProductId));
            return;
        }

        SavedProduct product = savedProductRepository.findByIdAndUser_Id(savedProductId, authenticatedUserId)
            .orElseThrow(this::savedProductNotFound);
        if (product.getEnrichmentStatus() == com.bringmycart.bmc.savedproducts.domain.EnrichmentStatus.PENDING
            || product.getEnrichmentStatus() == com.bringmycart.bmc.savedproducts.domain.EnrichmentStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "enrichment_in_progress", "Product enrichment is already in progress");
        }
        throw new ApiException(HttpStatus.CONFLICT, "refresh_cooldown", "Manual refresh is temporarily unavailable");
    }

    private UserAccount currentUser(UUID userId) {
        return userAccountRepository.findById(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "authentication_required", "Authentication required"));
    }

    private ApiException duplicateProduct() {
        return new ApiException(HttpStatus.CONFLICT, "duplicate_saved_product", "This product is already saved");
    }

    private ApiException savedProductNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "saved_product_not_found", "Saved product not found");
    }
}
