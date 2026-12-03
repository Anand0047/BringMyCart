package com.bringmycart.bmc.retailer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normalizes identity fields without editing stored product titles or specifications. */
public final class ProductIdentityFields {
    private static final Pattern STOREFRONT = Pattern.compile("(?i)^visit the (.+?) store$");
    private static final Pattern MEASUREMENT = Pattern.compile("(?i)^\\d+(?:\\.\\d+)?\\s*(?:GB|TB|MB|mAh|MP|GHz|Hz|W|kg|ml|inch)(?:\\s+(?:RAM|storage|camera|battery))?$");

    private ProductIdentityFields() {}

    public static String brand(String raw) {
        if (raw == null) return null;
        String value = raw.strip().replaceAll("\\s+", " ").replaceFirst("(?i)^brand\\s*:\\s*", "");
        var match = STOREFRONT.matcher(value);
        if (match.matches()) value = match.group(1).strip();
        return value.isBlank() ? null : value;
    }

    public static String model(String raw) {
        if (raw == null) return null;
        String value = raw.strip();
        if (value.isEmpty() || value.matches("\\d+") || MEASUREMENT.matcher(value).matches()
            || value.length() > 120) return null;
        return value;
    }

    /** Comparable key for manufacturer identifiers; retailer product IDs must never use this path. */
    public static String manufacturerIdentifierKey(String raw) {
        String value = model(raw);
        return value == null ? null : value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Non-reversible diagnostic that normalizes harmless identifier punctuation before hashing. */
    public static String manufacturerIdentifierFingerprint(String raw) {
        String key = manufacturerIdentifierKey(raw);
        if (key == null || key.isBlank()) return "missing";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            return "unavailable";
        }
    }
}
