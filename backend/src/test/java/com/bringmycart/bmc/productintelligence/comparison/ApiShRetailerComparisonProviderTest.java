package com.bringmycart.bmc.productintelligence.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.bringmycart.bmc.retailer.Retailer;
import com.bringmycart.bmc.retailer.RetailerProductUrlValidator;
import com.bringmycart.bmc.retailer.ValidatedRetailerProductUrl;
import com.bringmycart.bmc.savedproducts.domain.ProductCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ApiShRetailerComparisonProviderTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void amazonSearchThenDetailsValidatesGtinVariantAndIndiaMarketplace() throws Exception {
        var client = configuredClient();
        when(client.search(Retailer.AMAZON, "8901234567890")).thenReturn(json("""
            {"products":[{"asin":"B0TEST1234","title":"Acme M100","brand":"Acme"}]}
            """));
        when(client.product(Retailer.AMAZON, Map.of("url", "B0TEST1234", "domain", "in"))).thenReturn(json("""
            {"asin":"B0TEST1234","url":"https://www.amazon.com/dp/B0TEST1234","domain":"in",
             "title":"Acme M100 256GB Silver","brand":"Acme","model_number":"M100",
             "gtin":"8901234567890","price_value":52999,"list_price_value":59999,"currency":"INR",
             "availability":"IN_STOCK","overview":{"RAM":"8GB","Storage":"256GB","Color":"Silver"},
             "images":[{"hi_res":"https://images.example.test/item.jpg"}]}
            """));
        var provider = provider(Retailer.AMAZON, client);

        RetailerComparisonCandidate result = provider.compare(context(Retailer.MEESHO, "m-1", null,
            "https://www.meesho.com/product/p/item1", ProductCategory.ELECTRONICS, "Acme", "M100",
            "8901234567890", null, null, List.of("RAM=8GB", "Storage=256GB", "Color=Silver")), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.currentPrice()).isEqualByComparingTo("52999");
        assertThat(result.productUrl()).isEqualTo("https://www.amazon.in/dp/B0TEST1234");
        assertThat(result.imageUrl()).isEqualTo("https://images.example.test/item.jpg");
        verify(client).product(Retailer.AMAZON, Map.of("url", "B0TEST1234", "domain", "in"));
    }

    @Test
    void flipkartProductDetailsUseSellingPriceFromValidatedProductUrl() throws Exception {
        var client = configuredClient();
        String url = "https://www.flipkart.com/acme-m100-256gb/p/item123?pid=PID1234567";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.FLIPKART, "PID1234567", url, url, null));
        when(client.product(Retailer.FLIPKART, Map.of("url", url))).thenReturn(json("""
            {"id":"PID1234567","title":"Acme M100 256GB Black","brand":"Acme","model_number":"M100",
             "price":39999,"original_price":45999,"currency":"INR","availability":"IN_STOCK",
             "url":"https://www.flipkart.com/acme-m100-256gb/p/item123?pid=PID1234567",
             "selected_attributes":[{"name":"Storage","value":"256GB"},{"name":"Color","value":"Black"}]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.FLIPKART, "PID1234567", null, url,
            ProductCategory.ELECTRONICS, "Acme", "M100", null, null, "Black", List.of("Storage=256GB", "Color=Black")), "INR", "");

        assertThat(result.currentPrice()).isEqualByComparingTo("39999");
        assertThat(result.currentPrice()).isNotEqualByComparingTo("45999");
        assertThat(result.productUrl()).isEqualTo(url);
        verify(client).product(Retailer.FLIPKART, Map.of("url", url));
    }

    @Test
    void rejectsUnsafeFlipkartDetailUrlWithoutReturningItsPrice() throws Exception {
        var client = configuredClient();
        String url = "https://www.flipkart.com/acme-m100/p/item123?pid=PID1234567";
        String unsafeUrl = "https://flipkart.com.attacker.example/item";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.FLIPKART,
            "PID1234567", url, url, null));
        when(validator.validate(unsafeUrl)).thenThrow(new IllegalArgumentException("unsupported host"));
        when(client.product(Retailer.FLIPKART, Map.of("url", url))).thenReturn(json("""
            {"id":"PID1234567","title":"Acme M100","brand":"Acme","model_number":"M100",
             "price":39999,"currency":"INR","in_stock":true,"url":"https://flipkart.com.attacker.example/item"}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.FLIPKART, "PID1234567", null, url,
            ProductCategory.ELECTRONICS, "Acme", "M100", null, null, null, List.of()), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        assertThat(result.currentPrice()).isNull();
        assertThat(result.productUrl()).isNull();
    }

    @Test
    void nullProductDetailsResponseReturnsTemporaryFailureWithoutInventingPrice() {
        var client = configuredClient();
        String url = "https://www.flipkart.com/acme-m100/p/item123?pid=PID1234567";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.FLIPKART,
            "PID1234567", url, url, null));
        when(client.product(Retailer.FLIPKART, Map.of("url", url))).thenReturn(null);
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.FLIPKART, "PID1234567", null, url,
            ProductCategory.ELECTRONICS, "Acme", "M100", null, null, null, List.of()), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
        assertThat(result.currentPrice()).isNull();
    }

    @Test
    void myntraRequiresRequestedSizeAndUsesItsAvailability() throws Exception {
        var client = configuredClient();
        String url = "https://www.myntra.com/nike-running-shoes/12345678/buy";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.MYNTRA, "12345678", url, url, null));
        when(client.product(Retailer.MYNTRA, Map.of("url", url))).thenReturn(json("""
            {"id":12345678,"name":"Nike Road Running Shoe","brand":"Nike","style_code":"M200",
             "price":6999,"mrp":8999,"currency":"INR","in_stock":true,
             "url":"https://www.myntra.com/nike-running-shoes/12345678/buy","colour":"Black","gender":"Men",
             "sizes":[{"label":"UK 8","available":true},{"label":"UK 9","available":false}],
             "images":["https://images.example.test/shoe.jpg"]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.MYNTRA, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.MYNTRA, "12345678", null, url,
            ProductCategory.FOOTWEAR, "Nike", "M200", null, "UK 8", "UK 8", List.of("size=UK 8", "gender=Men", "colour=Black")), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.availability()).isEqualTo("IN_STOCK");
        assertThat(result.currentPrice()).isEqualByComparingTo("6999");
        assertThat(result.variantLabel()).isEqualTo("Black / UK 8");
    }

    @Test
    void cromaMapsEanPriceStockAndImageFromProductDetail() throws Exception {
        var client = configuredClient();
        String url = "https://www.croma.com/acme-m100/p/12345";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.CROMA, "12345", url, url, null));
        when(client.product(Retailer.CROMA, Map.of("url", url))).thenReturn(json("""
            {"code":"12345","name":"Acme M100 8GB 256GB","brand":"Acme","model_number":"M100",
             "ean":"8901234567890","price":44999,"mrp":49999,"currency":"INR","in_stock":true,
             "url":"https://www.croma.com/acme-m100/p/12345","images":["https://images.example.test/croma.jpg"],
             "specifications":[{"name":"RAM","value":"8GB"},{"name":"Storage","value":"256GB"}]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.CROMA, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.CROMA, "12345", null, url,
            ProductCategory.ELECTRONICS, "Acme", "M100", "8901234567890", null, null,
            List.of("RAM=8GB", "Storage=256GB")), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.currentPrice()).isEqualByComparingTo("44999");
        assertThat(result.availability()).isEqualTo("IN_STOCK");
        assertThat(result.imageUrl()).isEqualTo("https://images.example.test/croma.jpg");
    }

    @Test
    void ajioVariantIsUsedForMyntraComparisonWithoutAddingAnAjioProvider() throws Exception {
        var client = configuredClient();
        String myntraUrl = "https://www.myntra.com/example-shirt/12345678";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(myntraUrl)).thenReturn(new ValidatedRetailerProductUrl(Retailer.MYNTRA,
            "12345678", myntraUrl, myntraUrl, null));
        when(client.search(org.mockito.ArgumentMatchers.eq(Retailer.MYNTRA), org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(json("""
                {"products":[{"id":"12345678","name":"Example Shirt","brand":"Example","model_number":"S100"}]}
                """));
        when(client.product(Retailer.MYNTRA, Map.of("id", "12345678"))).thenReturn(json("""
            {"id":"12345678","name":"Example Shirt","brand":"Example","style_code":"S100",
             "price":2499,"currency":"INR","availability":"IN_STOCK","colour":"Blue",
             "url":"https://www.myntra.com/example-shirt/12345678",
             "images":["https://images.example.test/shirt.jpg"]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.MYNTRA, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.AJIO, "442466815", null,
            "https://www.ajio.com/example-shirt/p/442466815_blue", ProductCategory.FASHION, "Example", "S100",
            null, "BLUE", "BLUE", List.of("variant=BLUE", "label=BLUE", "colour=Blue")), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.availability()).isEqualTo("IN_STOCK");
        assertThat(result.variantLabel()).isEqualTo("BLUE");
        verify(client).search(org.mockito.ArgumentMatchers.eq(Retailer.MYNTRA), org.mockito.ArgumentMatchers.anyString());
        verify(client).product(Retailer.MYNTRA, Map.of("id", "12345678"));
    }

    @Test
    void rejectsKnownProductDetailsWhoseRetailerIdentityDoesNotMatchSavedProduct() throws Exception {
        var client = configuredClient();
        String url = "https://www.croma.com/example/p/12345";
        var validator = mock(RetailerProductUrlValidator.class);
        when(validator.validate(url)).thenReturn(new ValidatedRetailerProductUrl(Retailer.CROMA, "12345", url, url, null));
        when(client.product(Retailer.CROMA, Map.of("url", url))).thenReturn(json("""
            {"code":"99999","name":"Different Product","brand":"Example","model_number":"M100",
             "price":1000,"currency":"INR","in_stock":true,"url":"https://www.croma.com/different/p/99999"}
            """));
        String differentUrl = "https://www.croma.com/different/p/99999";
        when(validator.validate(differentUrl)).thenReturn(new ValidatedRetailerProductUrl(Retailer.CROMA,
            "99999", differentUrl, differentUrl, null));
        var provider = new ApiShRetailerComparisonProvider(Retailer.CROMA, client, new ApiShProperties(), validator,
            new ExactProductMatcher());

        RetailerComparisonCandidate result = provider.compare(context(Retailer.CROMA, "12345", null, url,
            ProductCategory.ELECTRONICS, "Example", "M100", null, null, null, List.of()), "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
    }

    @Test
    void noExactIdentifierAvoidsPaidSearchAndReportsUnableToVerify() {
        var client = configuredClient();
        var provider = provider(Retailer.FLIPKART, client);
        var result = provider.compare(context(Retailer.MEESHO, "item1", null, "https://www.meesho.com/x/p/item1",
            ProductCategory.OTHER, "Brand", null, null, null, null, List.of()), "INR", "");
        assertThat(result.status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
    }

    @Test
    void directAmazonQuoteNeedsTheChildAsinButStockAndImagesAreOptional() throws Exception {
        var client = configuredClient();
        String url = "https://www.amazon.in/dp/B0TEST1234";
        var subject = context(Retailer.AMAZON, "B0TEST1234", "B0TEST1234", url, ProductCategory.ELECTRONICS,
            null, null, null, null, null, List.of("Manufacturer=Example"));
        var provider = realValidatorProvider(Retailer.AMAZON, client);
        when(client.product(Retailer.AMAZON, Map.of("url", "B0TEST1234", "domain", "in"))).thenReturn(
            json("""
                {"asin":"B0TEST1234","domain":"amazon.in","title":"Example","availability":null,"price_value":490,"list_price_value":599}
                """),
            json("""
                {"asin":"B0TEST9999","parent_asin":"B0TEST1234","price_value":490}
                """), json("{\"unexpected\":{}}"));
        var quote = provider.compare(subject, "INR", "");
        assertThat(quote.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(quote.availability()).isEqualTo("UNKNOWN");
        assertThat(quote.currentPrice()).isEqualByComparingTo("490");
        assertThat(quote.productUrl()).isEqualTo(url);
        assertThat(provider.compare(subject, "INR", "").status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        assertThat(provider.compare(subject, "INR", "").status()).isEqualTo(ComparisonResultStatus.TEMPORARILY_UNAVAILABLE);
    }

    @Test
    void flipkartVerifiesMissingSearchAttributesInDetailsWithinBudget() throws Exception {
        var client = configuredClient();
        var subject = context(Retailer.AMAZON, "B0TEST1234", "B0TEST1234", null, ProductCategory.ELECTRONICS,
            "Example", "M100", null, null, null, List.of("Storage=256GB"));
        when(client.search(Retailer.FLIPKART, "Example M100 256GB")).thenReturn(json("""
            {"products":[{"id":"PID1234567","brand":"Example","title":"Example Phone"},
                         {"id":"PID1234568","brand":"Example","title":"Example Phone"},
                         {"id":"PID1234569","brand":"Example","title":"Example Phone"}]}
            """));
        String detail = """
            {"id":"PID1234567","brand":"Example","title":"Example Phone","price":500,"in_stock":true,
             "url":"https://www.flipkart.com/example/p/itm123456?pid=PID1234567",
             "specifications":{"Model Number":"M100","Internal Storage":"512 GB"}}
            """;
        when(client.product(Retailer.FLIPKART, Map.of("id","PID1234567"))).thenReturn(json(detail));
        when(client.product(Retailer.FLIPKART, Map.of("id","PID1234568"))).thenReturn(
            json(detail.replace("PID1234567","PID1234568").replace("512 GB","256 GB")));
        var result = realValidatorProvider(Retailer.FLIPKART, client).compare(subject, "INR", "");
        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.retailerProductId()).isEqualTo("PID1234568");
        verify(client, org.mockito.Mockito.never()).product(Retailer.FLIPKART, Map.of("id","PID1234569"));
    }

    @Test
    void cromaDistinguishesEmptyIncompleteUnknownAndDocumentedProductLists() throws Exception {
        var client = configuredClient();
        var subject = context(Retailer.AMAZON, "B0TEST1234", null, null, ProductCategory.ELECTRONICS,
            "Acme", "M100", null, null, null, List.of("Storage=256GB"));
        String url = "https://www.croma.com/example/p/317415";
        when(client.search(Retailer.CROMA, "Acme M100 256GB")).thenReturn(
            json("{\"total\":0,\"count\":0,\"products\":[]}"),
            json("{\"total\":2,\"products\":[]}"), json("{\"unexpected\":[]}"),
            json("""
                {"count":1,"products":[{"code":"317415","name":"Acme Phone","brand":"Acme","url":"%s"}]}
                """.formatted(url)));
        when(client.product(Retailer.CROMA, Map.of("url", url))).thenReturn(json("""
            {"code":"317415","name":"Acme Phone","brand":"Acme","url":"%s","price":500,
             "specifications":[{"name":"Model Number","value":"M100"},{"name":"Storage","value":"256 GB"}]}
            """.formatted(url)));
        var provider = realValidatorProvider(Retailer.CROMA, client);
        assertThat(provider.compare(subject,"INR","").status()).isEqualTo(ComparisonResultStatus.PRODUCT_NOT_FOUND);
        assertThat(provider.compare(subject,"INR","").status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.compare(subject,"INR",""))
            .isInstanceOf(ApiShCallException.class);
        assertThat(provider.compare(subject,"INR","").currentPrice()).isEqualByComparingTo("500");
    }

    private ApiShRetailerComparisonProvider realValidatorProvider(Retailer retailer, ApiShClient client) {
        var validator = new RetailerProductUrlValidator(new com.bringmycart.bmc.savedproducts.validation.AmazonIndiaProductUrlValidator());
        return new ApiShRetailerComparisonProvider(retailer, client, new ApiShProperties(), validator, new ExactProductMatcher());
    }

    @Test
    void marketingCopyIsExcludedFromSearchAndOnlyTwoPlausibleMissingModelCandidatesAreFetched() throws Exception {
        var client = configuredClient();
        var subject = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, "B0TEST1234",
            "B0TEST1234", "Example Orion 5G (White, 256GB), Photo Assist, Creative Studio",
            "Example", "EX-100", null, null, null, ProductCategory.ELECTRONICS, null, null, null, "INR",
            "UNKNOWN", List.of("Color=White","Storage=256GB"));
        when(client.search(Retailer.FLIPKART, "Example Orion 5G White 256GB")).thenReturn(json("""
            {"products":[{"id":"PID1234567","brand":"Example","title":"Orion","key_specs":["512 GB ROM"]},
                         {"id":"PID1234568","brand":"Example","title":"Orion"},
                         {"id":"PID1234569","brand":"Example","title":"Orion"},
                         {"id":"PID1234570","brand":"Example","title":"Orion"}]}
            """));
        when(client.product(org.mockito.ArgumentMatchers.eq(Retailer.FLIPKART),org.mockito.ArgumentMatchers.anyMap()))
            .thenAnswer(invocation -> {
                Map<String,String> params = invocation.getArgument(1);
                String id = params.get("id");
                return json("""
                    {"id":"%s","brand":"Example","price":100,"in_stock":true,"url":"https://www.flipkart.com/example/p/itm123456?pid=%s"}
                    """.formatted(id,id));
            });
        var result = realValidatorProvider(Retailer.FLIPKART, client).compare(subject,"INR","");
        assertThat(result.status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        verify(client).product(Retailer.FLIPKART, Map.of("id","PID1234568"));
        verify(client).product(Retailer.FLIPKART, Map.of("id","PID1234569"));
        verify(client, org.mockito.Mockito.times(2)).product(org.mockito.ArgumentMatchers.eq(Retailer.FLIPKART),org.mockito.ArgumentMatchers.anyMap());
    }

    private ApiShClient configuredClient() {
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        return client;
    }
    private ApiShRetailerComparisonProvider provider(Retailer retailer, ApiShClient client) {
        return new ApiShRetailerComparisonProvider(retailer, client, new ApiShProperties(), mock(RetailerProductUrlValidator.class),
            new ExactProductMatcher());
    }
    private JsonNode json(String value) throws Exception { return mapper.readTree(value); }
    private ComparisonContext context(Retailer retailer, String id, String asin, String url, ProductCategory category,
            String brand, String model, String gtin, String variantKey, String variantLabel, List<String> attributes) {
        return new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), retailer, id, asin, "Saved product", brand,
            model, gtin, variantKey, variantLabel, category, url, null, null, "INR", "UNKNOWN", attributes);
    }
}
