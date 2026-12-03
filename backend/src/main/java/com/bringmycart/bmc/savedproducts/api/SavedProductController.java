package com.bringmycart.bmc.savedproducts.api;

import java.net.URI;
import java.util.UUID;

import com.bringmycart.bmc.savedproducts.api.dto.SaveSavedProductRequest;
import com.bringmycart.bmc.savedproducts.api.dto.SavedProductResponse;
import com.bringmycart.bmc.savedproducts.api.dto.PageResponse;
import com.bringmycart.bmc.savedproducts.application.SavedProductService;
import com.bringmycart.bmc.identity.exception.ApiException;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/saved-products")
public class SavedProductController {
    private static final int MAX_PAGE_SIZE = 100;
    private final SavedProductService savedProductService;

    public SavedProductController(SavedProductService savedProductService) {
        this.savedProductService = savedProductService;
    }

    @PostMapping
    public ResponseEntity<SavedProductResponse> save(@AuthenticationPrincipal Jwt jwt,
                                                     @Valid @RequestBody SaveSavedProductRequest request) {
        SavedProductResponse response = SavedProductResponse.from(
            savedProductService.save(userId(jwt), request.url(), request.metadata()));
        return ResponseEntity.created(URI.create("/api/v1/saved-products/" + response.id())).body(response);
    }

    @GetMapping
    public PageResponse<SavedProductResponse> list(@AuthenticationPrincipal Jwt jwt,
                                           @PageableDefault(size = 20, sort = "createdAt", direction = org.springframework.data.domain.Sort.Direction.DESC)
                                           Pageable pageable,
                                           @RequestParam(required = false) String search,
                                           @RequestParam(required = false) String retailer,
                                           @RequestParam(required = false) String category,
                                           @RequestParam(required = false) java.math.BigDecimal minPrice,
                                           @RequestParam(required = false) java.math.BigDecimal maxPrice,
                                           @RequestParam(required = false) String availability,
                                           @RequestParam(defaultValue = "RECENT") String sort) {
        if (pageable.getPageNumber() < 0 || pageable.getPageSize() < 1) {
            throw invalidSearch("Invalid pagination values");
        }
        if (search != null && search.length() > 200) throw invalidSearch("Search text is too long");
        try {
            var retailerFilter = retailer == null || retailer.isBlank() ? null
                : com.bringmycart.bmc.retailer.Retailer.valueOf(retailer.trim().toUpperCase(java.util.Locale.ROOT));
            var categoryFilter = category == null || category.isBlank() ? null
                : com.bringmycart.bmc.savedproducts.domain.ProductCategory.valueOf(category.trim().toUpperCase(java.util.Locale.ROOT));
            var sortFilter = parseSort(sort);
            var filters = new com.bringmycart.bmc.savedproducts.application.SavedProductSearch(search,
                retailerFilter, categoryFilter, minPrice, maxPrice, availability, sortFilter);
            Sort stableSort = sortFilter == com.bringmycart.bmc.savedproducts.application.SavedProductSort.OLDEST
                ? Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"))
                : Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            Pageable bounded = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), MAX_PAGE_SIZE), stableSort);
            return PageResponse.from(savedProductService.search(userId(jwt), bounded, filters), SavedProductResponse::from);
        } catch (IllegalArgumentException exception) {
            throw invalidSearch("Invalid saved product filter");
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        savedProductService.delete(userId(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/refresh")
    public ResponseEntity<Void> refresh(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        savedProductService.requestManualRefresh(userId(jwt), id);
        return ResponseEntity.accepted().build();
    }

    private UUID userId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "authentication_required", "Authentication required");
        }
    }

    private ApiException invalidSearch(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_saved_product_filter", message);
    }

    private com.bringmycart.bmc.savedproducts.application.SavedProductSort parseSort(String requestedSort) {
        if (requestedSort == null || requestedSort.isBlank()) {
            return com.bringmycart.bmc.savedproducts.application.SavedProductSort.RECENT;
        }
        String value = requestedSort.trim();
        try {
            return com.bringmycart.bmc.savedproducts.application.SavedProductSort.valueOf(
                value.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException unsupportedSortMode) {
            // Older clients may send Spring Pageable syntax (for example, sort=title,asc).
            // Ignore only a well-formed property/direction pair and retain server-controlled order.
            if (value.matches("(?i)[a-z][a-z0-9_.]*,(asc|desc)")) {
                return com.bringmycart.bmc.savedproducts.application.SavedProductSort.RECENT;
            }
            throw unsupportedSortMode;
        }
    }
}
