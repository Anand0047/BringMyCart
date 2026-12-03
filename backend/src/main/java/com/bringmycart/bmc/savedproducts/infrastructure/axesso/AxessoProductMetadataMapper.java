package com.bringmycart.bmc.savedproducts.infrastructure.axesso;

import com.bringmycart.bmc.retailer.ProductIdentityFields;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.ArrayList;
import java.util.regex.Pattern;

import com.bringmycart.bmc.savedproducts.application.ProductMetadataProviderException;
import com.bringmycart.bmc.savedproducts.domain.ProductMetadata;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

@Component
public class AxessoProductMetadataMapper {
    private static final Pattern ASIN = Pattern.compile("^[A-Z0-9]{10}$");
    private static final Pattern RATING = Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)");

    public ProductMetadata map(String requestedAsin, AxessoProductResponse response) {
        if (!matchesRequestedAsin(requestedAsin, response)) {
            throw invalidResponse("Axesso returned metadata for a different product");
        }
        BigDecimal retailPrice = nonNegativeMoney(response.retailPrice());
        BigDecimal sellingPrice = nonNegativeMoney(response.price());
        return new ProductMetadata(
            normalizeAsin(response.asin()),
            normalizeAsin(response.parentAsin()),
            trimToNull(response.productTitle()),
            ProductIdentityFields.brand(text(response.manufacturer())),
            imageUrl(response.mainImage(), response.imageUrlList()),
            retailPrice,
            sellingPrice,
            currency(response.currency()),
            calculateDiscount(retailPrice, sellingPrice),
            rating(response.productRating()),
            nonNegativeLong(response.countReview()),
            text(response.warehouseAvailability()),
            timestamp(response.timestamp()),
            null, imageList(response.imageUrlList()), featureList(response.features()), categoryList(response.categories()),
            specificationList(response.productDetails()),
            text(response.manufacturer()), "AXESSO", modelNumber(response.productDetails()),
            gtin(response.productDetails())
        );
    }

    public boolean matchesRequestedAsin(String requestedAsin, AxessoProductResponse response) {
        String requested = normalizeAsin(requestedAsin);
        return requested != null && response != null && requested.equals(normalizeAsin(response.asin()));
    }

    private BigDecimal calculateDiscount(BigDecimal original, BigDecimal selling) {
        if (original == null || selling == null || original.signum() <= 0 || original.compareTo(selling) <= 0) {
            return null;
        }
        return original.subtract(selling).multiply(BigDecimal.valueOf(100))
            .divide(original, 2, RoundingMode.HALF_UP);
    }

    private BigDecimal nonNegativeMoney(JsonNode value) {
        BigDecimal amount = decimal(value);
        return amount == null || amount.signum() < 0 ? null : amount;
    }

    private BigDecimal rating(JsonNode value) {
        String raw = scalar(value);
        if (raw == null) return null;
        var match = RATING.matcher(raw);
        if (!match.find()) return null;
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(match.group(1));
        } catch (NumberFormatException exception) {
            return null;
        }
        return parsed == null || parsed.signum() < 0 || parsed.compareTo(BigDecimal.valueOf(5)) > 0 ? null : parsed;
    }

    private Long nonNegativeLong(JsonNode value) {
        BigDecimal parsed = decimal(value);
        if (parsed == null || parsed.signum() < 0 || parsed.stripTrailingZeros().scale() > 0) return null;
        try {
            return parsed.longValueExact();
        } catch (ArithmeticException exception) {
            return null;
        }
    }

    private BigDecimal decimal(JsonNode value) {
        String raw = scalar(value);
        if (raw == null) return null;
        String normalized = raw.replace(",", "").replaceAll("[^0-9.-]", "");
        if (normalized.isBlank() || normalized.equals("-") || normalized.equals(".")) return null;
        try {
            return new BigDecimal(normalized);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private String imageUrl(JsonNode mainImage, JsonNode imageList) {
        String primary = mainImage != null && mainImage.isObject() ? validImageUrl(text(mainImage.get("imageUrl"))) : null;
        if (primary != null) return primary;
        if (imageList != null && imageList.isArray()) {
            for (JsonNode image : imageList) {
                String candidate = image.isObject() ? text(image.get("imageUrl")) : text(image);
                candidate = validImageUrl(candidate);
                if (candidate != null) return candidate;
            }
        }
        return null;
    }

    private String validImageUrl(String value) {
        if (value == null) return null;
        try {
            java.net.URI uri = java.net.URI.create(value);
            String scheme = uri.getScheme();
            return uri.isAbsolute() && uri.getHost() != null && scheme != null
                && (scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http")) ? value : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private String text(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isTextual() || node.isNumber() || node.isBoolean()) return trimToNull(node.asText());
        if (node.isObject()) {
            for (String key : new String[] {"value", "name", "availability", "manufacturer"}) {
                JsonNode nested = node.get(key);
                if (nested != null && nested.isValueNode()) return trimToNull(nested.asText());
            }
        }
        return null;
    }

    private String scalar(JsonNode node) {
        if (node == null || node.isNull() || !node.isValueNode()) return null;
        return trimToNull(node.asText());
    }

    private String normalizeAsin(String asin) {
        String value = trimToNull(asin);
        if (value == null) return null;
        value = value.toUpperCase(Locale.ROOT);
        return ASIN.matcher(value).matches() ? value : null;
    }

    private String currency(String currency) {
        String value = trimToNull(currency);
        if (value == null) return "INR"; // Requests are constructed only for the Amazon India marketplace.
        value = value.toUpperCase(Locale.ROOT);
        return value.matches("[A-Z]{3}") ? value : "INR";
    }

    private String detail(JsonNode details, String... names) {
        if (details == null) return null;
        if (details.isArray()) {
            for (JsonNode item : details) {
                String name = text(item == null ? null : item.get("name"));
                if (name == null) continue;
                for (String expected : names) if (name.toLowerCase(Locale.ROOT).contains(expected)) {
                    String value = text(item.get("value"));
                    if (value != null && value.length() <= 120) return value;
                }
            }
        }
        return null;
    }

    private String modelNumber(JsonNode details) {
        if (details == null || !details.isArray()) return null;
        for (String label : java.util.List.of("item model number", "model number", "mpn", "model")) {
            for (JsonNode entry : details) {
                String key = text(entry.get("name"));
                if (key != null && label.equalsIgnoreCase(key.strip())) {
                    String model = ProductIdentityFields.model(text(entry.get("value")));
                    if (model != null) return model;
                }
            }
        }
        return null;
    }

    private String gtin(JsonNode details) {
        String value = detail(details, "gtin", "ean", "upc", "barcode");
        if (value == null) return null;
        String digits = value.replaceAll("[^0-9]", "");
        return digits.matches("[0-9]{8,14}") ? digits : null;
    }

    private java.util.List<String> imageList(JsonNode values) {
        var result = new ArrayList<String>();
        if (values != null && values.isArray()) for (JsonNode value : values) {
            String image = value.isObject() ? text(value.get("imageUrl")) : text(value);
            if (validImageUrl(image) != null && result.size() < 20) result.add(image);
        }
        return result;
    }

    private java.util.List<String> featureList(JsonNode values) {
        var result = new ArrayList<String>();
        if (values != null && values.isArray()) for (JsonNode value : values) {
            String feature = text(value);
            if (feature != null && feature.length() <= 500 && result.size() < 100) result.add(feature);
        }
        return result;
    }

    private java.util.List<String> categoryList(JsonNode values) {
        var result = new ArrayList<String>();
        collectCategories(values, result);
        return result.stream().filter(value -> value.length() <= 200).limit(20).toList();
    }

    private void collectCategories(JsonNode values, java.util.List<String> result) {
        if (values == null || result.size() >= 20) return;
        if (values.isArray()) values.forEach(value -> collectCategories(value, result));
        else {
            String category = values.isObject() ? text(values.get("name")) : text(values);
            if (category != null && !category.isBlank()) result.add(category);
        }
    }

    private JsonNode specificationList(JsonNode values) {
        var result = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        if (values == null || !values.isArray()) return result;
        for (JsonNode entry : values) {
            String name = text(entry.get("name"));
            String value = text(entry.get("value"));
            if (name != null && value != null && name.length() <= 100 && value.length() <= 500 && result.size() < 100) {
                var item = result.addObject(); item.put("name", name); item.put("value", value);
            }
        }
        return result;
    }

    private Instant timestamp(String timestamp) {
        String value = trimToNull(timestamp);
        if (value == null) return null;
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ProductMetadataProviderException invalidResponse(String message) {
        return new ProductMetadataProviderException(ProductMetadataProviderException.FailureType.INVALID_RESPONSE, message);
    }
}
