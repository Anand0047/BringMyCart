package com.bringmycart.bmc.productintelligence.comparison;

import java.util.UUID;
import com.bringmycart.bmc.identity.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/saved-products")
public class PriceComparisonController {
    private final PriceComparisonService service;
    public PriceComparisonController(PriceComparisonService service) { this.service = service; }
    @GetMapping("/{id}/price-comparison")
    public PriceComparisonResponse compare(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                           @RequestParam(required = false) String deliveryLocation) {
        try { return service.compare(UUID.fromString(jwt.getSubject()), id, deliveryLocation); }
        catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "authentication_required", "Authentication required");
        }
    }
}
