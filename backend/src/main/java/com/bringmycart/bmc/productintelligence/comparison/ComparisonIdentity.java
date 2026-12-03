package com.bringmycart.bmc.productintelligence.comparison;

import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.bringmycart.bmc.retailer.ProductIdentityFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class ComparisonIdentity {
    private static final Pattern MEMORY = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(GB|TB)\\s*(RAM|ROM|storage)?");
    private static final Pattern COLOUR_HINT = Pattern.compile("(?i).*(?:black|white|silver|gold|blue|green|red|grey|gray|brown|beige|titanium|shadow).*");
    private static final Pattern SIZE = Pattern.compile("(?i)UK\\s*\\d+(?:\\.5)?");
    private static final Pattern ACCESSORY = Pattern.compile("(?i)\\b(?:chargers?|replacement|cases?|covers?|screen protectors?|spare parts?)\\b");
    private static final Pattern SMARTPHONE = Pattern.compile("(?i)\\b(?:smartphone|mobile phone|[\\p{L}]*phone(?:\\s+\\d+)?)\\b");
    private static final Pattern TABLET = Pattern.compile("(?i)\\b(?:tablets?|[\\p{L}]*pad(?:\\s+\\d+)?)\\b");
    private static final Pattern LAPTOP = Pattern.compile("(?i)\\b(?:laptops?|notebooks?)\\b");
    private static final Pattern HEADPHONES = Pattern.compile("(?i)\\b(?:headphones?|earbuds?|earphones?)\\b");
    private static final Pattern APPLIANCE = Pattern.compile("(?i)\\b(?:washing machine|refrigerator|air conditioner|microwave|television|tv)\\b");

    private static final Pattern GENERIC_DISCOVERY_TERM = Pattern.compile("(?i)\\b(?:ai|smartphone|mobile|phone|device|latest|new)\\b");
    private static final Pattern GENERIC_MODEL_SUFFIX =
        Pattern.compile("(?i)\\s+(?:AI\\s+)?(?:smartphone|mobile phone)\\s*$");
    private static final Pattern CAPACITY_TOKEN = Pattern.compile("(?i)\\b\\d+(?:\\.\\d+)?\\s*(?:GB|TB|MB)\\b(?:\\s+(?:RAM|ROM|storage))?");
    private static final Pattern PHONE_HEADING_SUFFIX = Pattern.compile(
        "(?i)\\s+(?:(?<memory>\\d+(?:\\.\\d+)?\\s*(?:GB|TB)(?:\\s+(?:RAM|ROM|storage))?)"
            + "|(?<colour>(?:titanium\\s+)?(?:black|white|silver|gold|blue|green|red|grey|gray|brown|beige)"
            + "(?:\\s+(?:titanium|shadow))?)"
            + "|\\d+(?:\\.\\d+)?\\s*(?:cm|inch(?:es)?)(?:\\s+display)?"
            + "|\\d+(?:\\.\\d+)?\\s*MP\\s+camera)\\s*$");

    private ComparisonIdentity() {}

    static String heading(String title) {
        return title == null ? "" : title.split("[,;(|]", 2)[0].strip().replaceAll("\\s+", " ");
    }

    static boolean brandedHeading(String title, String brand) {
        String head = heading(title);
        return brand != null && head.regionMatches(true, 0, brand + " ", 0, brand.length() + 1)
            && head.length() > brand.length() + 1;
    }

    static String family(String title, String brand) {
        String head = "SMARTPHONE".equals(productType(title)) ? phoneHeading(title).model() : heading(title);
        boolean branded = brand != null && head.length() > brand.length() + 1
            && head.regionMatches(true, 0, brand + " ", 0, brand.length() + 1);
        if (branded) head = head.substring(brand.length()).strip();
        head = GENERIC_MODEL_SUFFIX.matcher(head).replaceFirst("");
        if (branded) return head;
        return head.matches("(?i)(?=.*[a-z])(?=.*\\d).{3,100}") ? head : "";
    }

    private static PhoneHeading phoneHeading(String title) {
        // A colon introduces a description in a phone listing. Only the leading heading supplies inline variants.
        String model = heading(title).split(":", 2)[0].strip();
        var variants = new ArrayList<String>();
        var suffix = PHONE_HEADING_SUFFIX.matcher(model);
        while (suffix.find()) {
            if (suffix.group("memory") != null) variants.addFirst(suffix.group("memory"));
            if (suffix.group("colour") != null) variants.addFirst(suffix.group("colour"));
            model = model.substring(0, suffix.start()).stripTrailing();
            suffix.reset(model);
        }
        return new PhoneHeading(model, variants);
    }

    private record PhoneHeading(String model, List<String> variants) {}

    static boolean sameCommercialModel(String sourceTitle, String candidateTitle, String brand) {
        String source = commercialSignature(sourceTitle, brand);
        String candidate = commercialSignature(candidateTitle, brand);
        return !source.isBlank() && source.equals(candidate);
    }

    static String titleConflict(ComparisonContext source, String title) {
        if (title == null || source.title() == null) return null;
        if (ACCESSORY.matcher(title).find() && !ACCESSORY.matcher(source.title()).find()) return "accessory_title";
        String sourceType = productType(source.title());
        String candidateType = productType(title);
        if (sourceType != null && candidateType != null && !sourceType.equals(candidateType)) return "conflicting_product_type";
        String a = commercialSignature(source.title(), source.brand());
        String b = commercialSignature(title, source.brand());
        // A commercial signature can veto a different model, but never certifies one.
        if (!a.isBlank() && !b.isBlank() && !a.equals(b)) return "conflicting_commercial_model";
        return null;
    }

    private static String commercialSignature(String title, String brand) {
        String value = family(title, brand).toLowerCase(Locale.ROOT);
        value = CAPACITY_TOKEN.matcher(value).replaceAll(" ");
        value = GENERIC_DISCOVERY_TERM.matcher(value).replaceAll(" ");
        value = value.replaceAll("(?<=\\d)\\+(?=\\s|$)", " plus ");
        value = value.replaceAll("[^a-z0-9]+", " ").strip().replaceAll("\\s+", " ");
        return value.matches(".*\\d.*") ? value : "";
    }

    static String productType(String title) {
        if (title == null) return null;
        if (ACCESSORY.matcher(title).find()) return "ACCESSORY";
        if (SMARTPHONE.matcher(title).find()) return "SMARTPHONE";
        if (TABLET.matcher(title).find()) return "TABLET";
        if (LAPTOP.matcher(title).find()) return "LAPTOP";
        if (HEADPHONES.matcher(title).find()) return "HEADPHONES";
        if (APPLIANCE.matcher(title).find()) return "APPLIANCE";
        return null;
    }

    static String key(String raw) {
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "color" -> "colour";
            case "manufacturer part number", "manufacturer_part_number" -> "mpn";
            case "processor model", "processor type", "cpu" -> "processor";
            case "internal storage", "memory storage capacity", "rom" -> "storage";
            case "ram memory installed size" -> "ram";
            default -> raw.strip().toLowerCase(Locale.ROOT);
        };
    }

    static List<String> attributes(String title, ProductCategory category, List<String> structured) {
        var result = new ArrayList<String>();
        Map<String,String> values = new LinkedHashMap<>();
        if (structured != null) for (String attr : structured) {
            int split = attr.indexOf('=');
            if (split > 0 && !attr.substring(split+1).isBlank()) {
                String name = key(attr.substring(0,split));
                String value = attr.substring(split+1).strip();
                values.putIfAbsent(name, name.equals("colour") ? cleanValue(value) : value);
            }
        }
        if (title != null) {
            var terms = new ArrayList<String>();
            if (category == ProductCategory.ELECTRONICS && "SMARTPHONE".equals(productType(title))) {
                terms.addAll(phoneHeading(title).variants());
            }
            String[] parts = title.split("[(),;|]");
            for (int i = 1; i < parts.length; i++) terms.add(parts[i]);
            for (String term : terms) {
                String part = term.strip();
                var memory = MEMORY.matcher(part);
                if (category == ProductCategory.ELECTRONICS && memory.matches()) {
                    String dimension = memory.group(3);
                    values.putIfAbsent(dimension != null && dimension.equalsIgnoreCase("RAM") ? "ram" : "storage",
                        compactCapacity(memory.group(1) + memory.group(2)));
                } else if (part.matches("[\\p{L} -]{3,40}") && COLOUR_HINT.matcher(part).matches())
                    values.putIfAbsent("colour", cleanValue(part));
                else if ((category == ProductCategory.FOOTWEAR || category == ProductCategory.FASHION) && SIZE.matcher(part).matches())
                    values.putIfAbsent("size", part);
            }
        }
        values.forEach((k,v) -> result.add(k + "=" + v));
        return List.copyOf(result);
    }

    static String query(ComparisonContext source) {
        if (source.gtin() != null && !source.gtin().isBlank()) return source.gtin().strip();
        String brand = source.brand(), model = source.modelNumber();
        String commercial = family(source.title(), brand);
        String base = commercial.isBlank() && model != null ? model : commercial.isBlank() ? heading(source.title()) : commercial;
        String query = brand == null || base.toLowerCase(Locale.ROOT).startsWith(brand.toLowerCase(Locale.ROOT) + " ")
                ? base : brand + " " + base;
        // Keep the comma-delimited selling configuration, including unlabelled capacities, for discovery only.
        query = compactCapacity(GENERIC_DISCOVERY_TERM.matcher(query).replaceAll(" ").replaceAll("\\s+", " ").strip());
        if (brand != null && !query.toLowerCase(Locale.ROOT).contains(brand.toLowerCase(Locale.ROOT))) query = brand + " " + query;
        List<String> terms = new ArrayList<>();
        // Stable discovery order avoids duplicate equivalent terms from different title/specification forms.
        for (String dimension : List.of("colour","storage","size","capacity","shade","volume","pack","configuration")) {
            for (String attr : source.attributes()) if (attr.startsWith(dimension + "=")) {
                String value = attr.substring(dimension.length()+1);
                String normalized = dimension.equals("storage") || dimension.equals("capacity") ? compactCapacity(value) : value;
                if (terms.stream().noneMatch(existing -> existing.equalsIgnoreCase(normalized))) terms.add(normalized);
            }
        }
        for (String term : terms) {
            if (term.length() <= 24 && !canonicalForDedup(query).contains(" " + canonicalForDedup(term).strip() + " "))
                query += " " + term;
        }
        return compactCapacity(query.substring(0, Math.min(100, query.length())).strip());
    }

    private static String compactCapacity(String value) {
        return value.replaceAll("(?i)\\s+(?=GB\\b|TB\\b|MB\\b)", "").strip();
    }

    private static String canonicalForDedup(String value) {
        return " " + compactCapacity(value).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip()
            .replaceAll("\\s+", " ") + " ";
    }

    private static String cleanValue(String value) {
        return value.strip().replaceFirst("^[\\s,:;|/\\-]+", "").replaceFirst("[\\s,:;|/\\-]+$", "")
            .replaceAll("\\s+", " ");
    }

    static String diagnostic(String value) {
        if (value == null || value.isBlank()) return "missing";
        if (!value.matches("[\\p{L}\\p{N} .,+()/'&_-]{1,160}") || value.matches(".*[A-Za-z0-9_-]{36,}.*")) return "redacted";
        return value.substring(0, Math.min(96, value.length()));
    }

    static String identifierDiagnostic(String value) {
        return ProductIdentityFields.manufacturerIdentifierFingerprint(value);
    }
}
