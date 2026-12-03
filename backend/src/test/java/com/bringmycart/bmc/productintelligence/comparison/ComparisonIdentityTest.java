package com.bringmycart.bmc.productintelligence.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.bringmycart.bmc.retailer.*;
import com.bringmycart.bmc.savedproducts.domain.*;
import com.bringmycart.bmc.savedproducts.infrastructure.SavedProductRepository;
import com.bringmycart.bmc.savedproducts.infrastructure.axesso.*;
import com.bringmycart.bmc.savedproducts.validation.AmazonIndiaProductUrlValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.Test;

class ComparisonIdentityTest {
    private static final String TITLE = "Samsung Galaxy S26 5G (White, 12GB RAM, 256GB Storage), AI Phone, Photo Assist, Creative Studio, 50MP Camera with ProVisual Engine, Powerful Customized Processor and 4300mAh Battery.";
    private static final String PHONE_RUNTIME_TITLE = "Apple iPhone 17e 256 GB: 15.40 cm (6.1\u201d) Super Retina XDR Display, A19 Chip, All-Day Battery Life, 48MP Fusion Camera, 256GB Starting Storage; Black";
    private static final String FLIPKART_PHONE_TITLE = "Apple iPhone 17e (Black, 256 GB)";
    private static final String CROMA_PHONE_TITLE = "Apple iPhone 17e (256GB, Black)";
    private static final String ASIN = "B0TEST1234";
    private static final String URL = "https://www.amazon.in/dp/" + ASIN;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void unwrapsOnlyWholeStorefrontLabelsAndPreservesMultiwordBrands() {
        for (String brand : List.of("Samsung","Apple","Nike","Sony","The Company Store")) {
            assertThat(ProductIdentityFields.brand("  VISIT   the " + brand + " Store  ")).isEqualTo(brand);
            assertThat(ProductIdentityFields.brand("Brand: " + brand)).isEqualTo(brand);
            assertThat(ProductIdentityFields.brand(brand)).isEqualTo(brand);
        }
        assertThat(ProductIdentityFields.brand("Brand: ")).isNull();
        assertThat(ProductIdentityFields.brand(null)).isNull();
    }

    @Test
    void axessoUsesNamedManufacturerIdentifiersAndIgnoresReleaseYearAndMeasurements() throws Exception {
        String details = """
            {"asin":"B0TEST1234","manufacturer":"Visit the Acme Store","productTitle":"Acme Phone",
             "productDetails":[{"name":"Model Year","value":"2026"},{"name":"Item model number","value":"EX-100"}]}
            """;
        var mapper = new AxessoProductMetadataMapper();
        var metadata = mapper.map(ASIN,json.readValue(details,AxessoProductResponse.class));
        assertThat(metadata.brand()).isEqualTo("Acme");
        assertThat(metadata.modelNumber()).isEqualTo("EX-100");
        for (String invalid : List.of("2026","4300mAh","50MP Camera"))
            assertThat(mapper.map(ASIN,json.readValue(details.replace("EX-100",invalid),AxessoProductResponse.class)).modelNumber()).isNull();
    }

    @Test
    void commercialHeadingsAndVariantTermsAreDiscoveryEvidence() {
        var samsung = source(TITLE,"Visit the Samsung Store",ProductCategory.ELECTRONICS);
        assertThat(samsung.modelNumber()).isNull();
        assertThat(ComparisonIdentity.family(TITLE,samsung.brand())).isEqualTo("Galaxy S26 5G");
        assertThat(samsung.attributes()).contains("colour=White","storage=256GB","ram=12GB");
        assertThat(ComparisonIdentity.query(samsung)).isEqualTo("Samsung Galaxy S26 5G White 256GB");
        assertThat(ComparisonIdentity.query(source("Apple iPhone 16 Pro, 256GB, Black Titanium","Apple",ProductCategory.ELECTRONICS)))
            .isEqualTo("Apple iPhone 16 Pro Black Titanium 256GB");
        assertThat(ComparisonIdentity.query(source("Nike Air Max 270, Black, UK 9","Nike",ProductCategory.FOOTWEAR)))
            .isEqualTo("Nike Air Max 270 Black UK 9");
        assertThat(ComparisonIdentity.query(source("LG 8 kg Front Load Washing Machine","LG",ProductCategory.ELECTRONICS)))
            .isEqualTo("LG 8 kg Front Load Washing Machine");
        assertThat(ComparisonIdentity.titleConflict(samsung,"Samsung Galaxy S26 Ultra 5G")).isEqualTo("conflicting_commercial_model");
        assertThat(ComparisonIdentity.titleConflict(samsung,"Replacement charger for Samsung Galaxy S26")).isEqualTo("accessory_title");
        assertThat(new ExactProductMatcher().matches(samsung,new ExactProductMatcher.Candidate(null,"Samsung",null,null,null,
            ProductCategory.ELECTRONICS,samsung.attributes()))).isFalse();
    }

    @Test
    void s25EdgeQueryDropsGenericMarketingAndRejectsDifferentCommercialModelsBeforeDetails() throws Exception {
        String title = "Samsung Galaxy S25 Edge 5G AI Smartphone (Titanium Silver, 12GB RAM, 256 GB Storage)";
        var source = source(title, "Visit the Samsung Store", ProductCategory.ELECTRONICS);
        assertThat(ComparisonIdentity.family(title, source.brand())).isEqualTo("Galaxy S25 Edge 5G");
        assertThat(ComparisonIdentity.query(source))
            .isEqualTo("Samsung Galaxy S25 Edge 5G Titanium Silver 256GB");
        assertThat(source.attributes()).contains("colour=Titanium Silver", "ram=12GB", "storage=256GB");
        assertThat(ComparisonIdentity.titleConflict(source, "SAMSUNG Galaxy S25 Edge 5G (12 GB RAM, 256GB, Titanium Silver)"))
            .isNull();
        for (String candidate : List.of("Samsung Galaxy S25", "Samsung Galaxy S25 Ultra",
            "Samsung Galaxy S25 FE", "Samsung Galaxy S25 Plus", "Samsung Galaxy S25+",
            "Samsung Galaxy Z Fold7", "Samsung Galaxy Z Fold8", "Samsung Galaxy Z Fold8 Ultra")) {
            assertThat(ComparisonIdentity.titleConflict(source, candidate))
                .as(candidate).isEqualTo("conflicting_commercial_model");
        }

        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = ComparisonIdentity.query(source);
        when(client.search(Retailer.CROMA, query)).thenReturn(json.readTree("""
            {"count":5,"products":[
              {"code":"10001","brand":"Samsung","name":"Samsung Galaxy S25","url":"https://www.croma.com/a/p/10001"},
              {"code":"10002","brand":"Samsung","name":"Samsung Galaxy S25 Ultra","url":"https://www.croma.com/b/p/10002"},
              {"code":"10003","brand":"Samsung","name":"Samsung Galaxy Z Fold7","url":"https://www.croma.com/c/p/10003"},
              {"code":"10004","brand":"Samsung","name":"Samsung Galaxy Z Fold8","url":"https://www.croma.com/d/p/10004"},
              {"code":"10005","brand":"Samsung","name":"Replacement charger for Galaxy S25 Edge","url":"https://www.croma.com/e/p/10005"}]}
            """));
        var validator = new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator());
        var provider = new ApiShRetailerComparisonProvider(Retailer.CROMA, client, new ApiShProperties(),
            validator, new ExactProductMatcher());

        assertThat(provider.compare(source, "INR", "").status())
            .isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        verify(client, never()).product(eq(Retailer.CROMA), anyMap());
    }

    @Test
    void runtimePhoneTitlesSeparateDisplayAndStorageFromCommercialModel() {
        var saved = source(PHONE_RUNTIME_TITLE, "Apple", ProductCategory.ELECTRONICS);
        for (String title : List.of(PHONE_RUNTIME_TITLE, FLIPKART_PHONE_TITLE, CROMA_PHONE_TITLE,
            "Apple iPhone 17e Black 256GB", "Apple iPhone 17e 256GB Black 15.40 cm")) {
            var listing = source(title, "Apple", ProductCategory.ELECTRONICS);
            assertThat(ComparisonIdentity.family(title, listing.brand())).isEqualTo("iPhone 17e");
            assertThat(ComparisonIdentity.productType(title)).isEqualTo("SMARTPHONE");
            assertThat(listing.attributes()).contains("storage=256GB", "colour=Black");
            assertThat(ComparisonIdentity.titleConflict(saved, title)).isNull();
        }
        assertThat(ComparisonIdentity.query(saved)).isEqualTo("Apple iPhone 17e Black 256GB");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = Retailer.class, names = {"FLIPKART", "CROMA"})
    void runtimePhoneShortlistRequestsOnlyCompatibleCandidateButStillRejectsConflictingDetail(Retailer retailer)
        throws Exception {
        var saved = source(PHONE_RUNTIME_TITLE, "Apple", ProductCategory.ELECTRONICS);
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        boolean croma = retailer == Retailer.CROMA;
        String correct = croma ? CROMA_PHONE_TITLE : FLIPKART_PHONE_TITLE;
        var search = json.createObjectNode();
        var rows = search.putArray("products");
        var titles = List.of("Apple iPhone 17 (Black, 256GB)", "Apple iPhone 16e (Black, 256GB)",
            "Apple iPhone 17 Pro (Black, 256GB)", "Apple iPhone 17e White 256GB",
            "Apple iPhone 17e Black 512GB", "Screen protector for Apple iPhone 17e", correct);
        for (int i = 0; i < titles.size(); i++) {
            String code = Integer.toString(12340 + i);
            rows.addObject().put(croma ? "code" : "id", croma ? code : "PHONE" + code)
                .put(croma ? "name" : "title", titles.get(i)).put("brand", "Apple")
                .put("url", croma ? "https://www.croma.com/phone/p/" + code
                    : "https://www.flipkart.com/phone/p/item" + code + "?pid=PHONE" + code);
        }
        when(client.search(retailer, "Apple iPhone 17e Black 256GB")).thenReturn(search);
        String url = croma ? "https://www.croma.com/phone/p/12346"
            : "https://www.flipkart.com/phone/p/item12346?pid=PHONE12346";
        Map<String, String> parameters = croma ? Map.of("url", url) : Map.of("id", "PHONE12346");
        var detail = json.createObjectNode()
            .put(croma ? "code" : "id", croma ? "12346" : "PHONE12346")
            .put(croma ? "name" : "title", "Apple iPhone 17e (Black, 512GB)")
            .put("url", url).put("brand", "Apple").put("price", 49999).put("in_stock", true);
        when(client.product(retailer, parameters)).thenReturn(detail);
        var provider = new ApiShRetailerComparisonProvider(retailer, client, new ApiShProperties(),
            new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator()), new ExactProductMatcher());

        var quote = provider.compare(saved, "INR", "");

        verify(client).product(retailer, parameters);
        verify(client, times(1)).product(eq(retailer), anyMap());
        assertThat(quote.status()).isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        assertThat(quote.currentPrice()).isNull();
    }

    @Test
    void titleVariantExtractionDistinguishesMemoryAndMultiwordManufacturerColours() {
        for (String colour : List.of("Titanium Silver", "Titanium Whitesilver", "Silver Shadow", "Black Titanium")) {
            var context = source("Brand Model 100 (12GB RAM, 256 GB, " + colour + ")", "Brand",
                ProductCategory.ELECTRONICS);
            assertThat(context.attributes()).contains("ram=12GB", "storage=256GB", "colour=" + colour);
        }
        var ambiguous = source("Brand Model 100 (6.7 inch display, 4300mAh battery, 50MP camera)", "Brand",
            ProductCategory.ELECTRONICS);
        assertThat(ambiguous.attributes()).noneMatch(value -> value.startsWith("storage=")
            || value.startsWith("ram=") || value.startsWith("colour="));
    }

    @Test
    void shortBrandlessCommercialTitleNormalizesCategoryIdentityQueryAndColour() {
        var source = source("iPhone 18 Pro (256 GB) - Silver", "Apple", ProductCategory.ELECTRONICS);

        assertThat(ComparisonIdentity.family(source.title(), source.brand())).isEqualTo("iPhone 18 Pro");
        assertThat(ComparisonIdentity.productType(source.title())).isEqualTo("SMARTPHONE");
        assertThat(source.attributes()).contains("storage=256GB", "colour=Silver");
        assertThat(ComparisonIdentity.query(source)).isEqualTo("Apple iPhone 18 Pro Silver 256GB");
        assertThat(ComparisonIdentity.sameCommercialModel(source.title(),
            "Apple iPhone 18 Pro (Silver, 256 GB)", source.brand())).isTrue();
        assertThat(ComparisonIdentity.titleConflict(source,
            "Apple 2024 iPad Air (M2) 256 GB ROM 13.0 Inch")).isEqualTo("conflicting_product_type");
    }

    @Test
    void queryDeduplicatesEquivalentCapacityFormattingWithoutMergingRam() {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Samsung Galaxy S25 Edge 5G Titanium Silver 256 GB (12 GB RAM, 256GB Storage)", "Samsung", null,
            null, null, null, ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("colour=Titanium Silver", "storage=256GB", "ram=12GB"));

        assertThat(ComparisonIdentity.query(source))
            .isEqualTo("Samsung Galaxy S25 Edge 5G Titanium Silver 256GB");
        assertThat(source.attributes()).contains("ram=12GB", "storage=256GB");
    }

    @Test
    void trustworthyManufacturerIdentifiersAllowFormattingButRejectGenuineConflict() {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (Silver, 256GB)", "Example", "AB-123 X", null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN", List.of("storage=256GB", "colour=Silver"));
        var matcher = new ExactProductMatcher();

        assertThat(matcher.conflictReason(source, null, "Example", "AB123X", source.attributes())).isNull();
        assertThat(matcher.conflictReason(source, null, "Example", "AB123Y", source.attributes()))
            .isEqualTo("conflicting_model");
        assertThat(ProductIdentityFields.manufacturerIdentifierFingerprint("AB-123 X"))
            .isEqualTo(ProductIdentityFields.manufacturerIdentifierFingerprint("ab123x"));
    }

    @Test
    void smartphoneCommercialPolicyRequiresStorageColourAndKnownRam() {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (Silver, 12GB RAM, 256GB)", "Example", null, null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("ram=12GB", "storage=256GB", "colour=Silver"));
        var matcher = new ExactProductMatcher();

        var withoutRam = new ExactProductMatcher.Candidate(null, "Example", null, null, "Silver",
            ProductCategory.ELECTRONICS, List.of("storage=256 GB", "colour=Silver"),
            "Example Phone 10 (256GB, Silver)");
        assertThat(matcher.verify(source, withoutRam).reason()).isEqualTo("missing_required_ram");
        assertThat(matcher.verify(source, withoutRam).path()).isEqualTo("commercial_identity");

        var wrongRam = new ExactProductMatcher.Candidate(null, "Example", null, null, "Silver",
            ProductCategory.ELECTRONICS, List.of("ram=8GB", "storage=256GB", "colour=Silver"),
            "Example Phone 10 (8GB RAM, 256GB, Silver)");
        assertThat(matcher.verify(source, wrongRam).reason()).isEqualTo("conflicting_ram");

        var missingColour = new ExactProductMatcher.Candidate(null, "Example", null, null, null,
            ProductCategory.ELECTRONICS, List.of("storage=256GB"), "Example Phone 10 256GB");
        assertThat(matcher.verify(source, missingColour).reason()).isEqualTo("missing_required_colour");
    }

    @Test
    void manufacturerSpecificColoursAreDiscoveryEvidenceWithoutAColourDictionary() throws Exception {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (256GB, Silver)", "Example", null, null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("storage=256GB", "colour=Silver"));
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = ComparisonIdentity.query(source);
        when(client.search(Retailer.FLIPKART, query)).thenReturn(json.readTree("""
            {"products":[
              {"id":"GLACIER1","brand":"Example","title":"Example Phone 10 (256GB)","colour":"Glacier"},
              {"id":"BURGUNDY1","brand":"Example","title":"Example Phone 10 (256GB)","colour":"Burgundy"}]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(),
            new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator()), new ExactProductMatcher());

        assertThat(provider.compare(source, "INR", "").status())
            .isEqualTo(ComparisonResultStatus.UNABLE_TO_VERIFY_EXACT_MATCH);
        verify(client, never()).product(eq(Retailer.FLIPKART), anyMap());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"PHONE100, Burgundy", "OTHER100, Silver"})
    void conflictingSearchAndDetailEvidenceIsNeverMerged(String detailId, String colour) throws Exception {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (256GB, Silver)", "Example", null, null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("storage=256GB", "colour=Silver"));
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = ComparisonIdentity.query(source);
        when(client.search(Retailer.FLIPKART, query)).thenReturn(json.readTree("""
            {"products":[{"id":"PHONE100","brand":"Example","title":"Example Phone 10 (256GB, Silver)"}]}
            """));
        when(client.product(Retailer.FLIPKART, Map.of("id", "PHONE100"))).thenReturn(json.readTree("""
            {"id":"%s","brand":"Example","title":"Example Phone 10 (256GB, Silver)",
             "colour":"%s",
             "price":49999,"currency":"INR","in_stock":true,
             "url":"https://www.flipkart.com/example-phone-10/p/item10?pid=%s"}
            """.formatted(detailId, colour, detailId)));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(),
            new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator()), new ExactProductMatcher());

        assertThat(provider.compare(source, "INR", "").status()).isNotEqualTo(ComparisonResultStatus.AVAILABLE);
        verify(client).product(Retailer.FLIPKART, Map.of("id", "PHONE100"));
    }

    @Test
    void iphoneDiscoveryRejectsTabletBeforeDetailsAndVerifiesExactPhoneVariant() throws Exception {
        var source = source("iPhone 18 Pro (256 GB) - Silver", "Apple", ProductCategory.ELECTRONICS);
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = "Apple iPhone 18 Pro Silver 256GB";
        when(client.search(Retailer.FLIPKART, query)).thenReturn(json.readTree("""
            {"products":[
              {"id":"PHONE18PRO","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)"},
              {"id":"TABLET2024","brand":"Apple","title":"Apple 2024 iPad Air (M2) 256 GB ROM 13.0 Inch"}]}
            """));
        when(client.product(Retailer.FLIPKART, Map.of("id", "PHONE18PRO"))).thenReturn(json.readTree("""
            {"id":"PHONE18PRO","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)",
             "price":149999,"currency":"INR","in_stock":true,
             "url":"https://www.flipkart.com/apple-iphone-18-pro/p/item18?pid=PHONE18PRO",
             "selected_attributes":[{"name":"Storage","value":"256 GB"},{"name":"Color","value":"Silver"}]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(),
            new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator()), new ExactProductMatcher());

        var result = provider.compare(source, "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.currentPrice()).isEqualByComparingTo("149999");
        verify(client).product(Retailer.FLIPKART, Map.of("id", "PHONE18PRO"));
        verify(client, never()).product(Retailer.FLIPKART, Map.of("id", "TABLET2024"));
    }

    @Test
    void legacyOtherCategoryIsRepairedFromStoredIdentityWithoutProviderCall() {
        UUID user = UUID.randomUUID(), id = UUID.randomUUID();
        var record = mock(SavedProduct.class);
        when(record.getId()).thenReturn(id);
        when(record.getRetailer()).thenReturn(Retailer.AMAZON);
        when(record.getRetailerProductId()).thenReturn("B0IPHONE18");
        when(record.getAsin()).thenReturn("B0IPHONE18");
        when(record.getCanonicalUrl()).thenReturn("https://www.amazon.in/dp/B0IPHONE18");
        when(record.getTitle()).thenReturn("iPhone 18 Pro (256 GB) - Silver");
        when(record.getBrand()).thenReturn("Apple");
        when(record.getProductCategory()).thenReturn(ProductCategory.OTHER);
        var repository = mock(SavedProductRepository.class);
        when(repository.findByIdAndUser_Id(id, user)).thenReturn(Optional.of(record));

        var subject = new ComparisonSubjectLoader(repository).load(user, id);

        assertThat(subject.category()).isEqualTo(ProductCategory.ELECTRONICS);
        verify(record).setProductCategory(ProductCategory.ELECTRONICS);
    }

    @Test
    void mockedIphoneComparisonRoutesElectronicsRejectsTabletAndSelectsLowestVerifiedQuote() throws Exception {
        UUID user = UUID.randomUUID(), id = UUID.randomUUID();
        String asin = "B0IPHONE18";
        String amazonUrl = "https://www.amazon.in/dp/" + asin;
        var record = mock(SavedProduct.class);
        when(record.getId()).thenReturn(id);
        when(record.getRetailer()).thenReturn(Retailer.AMAZON);
        when(record.getRetailerProductId()).thenReturn(asin);
        when(record.getAsin()).thenReturn(asin);
        when(record.getCanonicalUrl()).thenReturn(amazonUrl);
        when(record.getTitle()).thenReturn("iPhone 18 Pro (256 GB) - Silver");
        when(record.getBrand()).thenReturn("Apple");
        when(record.getModelNumber()).thenReturn("A-3294");
        when(record.getProductCategory()).thenReturn(ProductCategory.OTHER);
        var repository = mock(SavedProductRepository.class);
        when(repository.findByIdAndUser_Id(id, user)).thenReturn(Optional.of(record));
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        when(client.product(eq(Retailer.AMAZON), eq(Map.of("url", asin, "domain", "in")), any()))
            .thenReturn(json.readTree("""
                {"asin":"B0IPHONE18","domain":"in","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)",
                 "price_value":160990,"availability":"IN_STOCK"}
                """));
        String query = "Apple iPhone 18 Pro Silver 256GB";
        when(client.search(eq(Retailer.FLIPKART), eq(query), any())).thenReturn(json.readTree("""
            {"products":[
              {"id":"PHONE18PRO","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)"},
              {"id":"TABLET2024","brand":"Apple","title":"Apple 2024 iPad Air (M2) 256 GB ROM 13.0 Inch"}]}
            """));
        when(client.product(eq(Retailer.FLIPKART), eq(Map.of("id", "PHONE18PRO")), any()))
            .thenReturn(json.readTree("""
                {"id":"PHONE18PRO","brand":"Apple","model":"RETAILER-LOCAL-18","title":"Apple iPhone 18 Pro (Silver, 256 GB)",
                 "price":149999,"currency":"INR","in_stock":true,
                 "url":"https://www.flipkart.com/apple-iphone-18-pro/p/item18?pid=PHONE18PRO",
                 "selected_attributes":[{"name":"Storage","value":"256 GB"},{"name":"Color","value":"Silver"}]}
                """));
        when(client.search(eq(Retailer.CROMA), eq(query), any()))
            .thenReturn(json.readTree("{\"count\":0,\"total\":0,\"products\":[]}"));
        var validator = new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator());
        var matcher = new ExactProductMatcher();
        var properties = new ApiShProperties();
        List<RetailerComparisonProvider> providers = List.of(Retailer.AMAZON, Retailer.FLIPKART, Retailer.CROMA).stream()
            .<RetailerComparisonProvider>map(retailer -> new ApiShRetailerComparisonProvider(retailer, client, properties,
                validator, matcher)).toList();
        var service = new PriceComparisonService(new ComparisonSubjectLoader(repository), providers, matcher, validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()), Runnable::run, Runnable::run, properties);

        var response = service.compare(user, id, null);

        assertThat(response.category()).isEqualTo("ELECTRONICS");
        assertThat(response.results()).extracting(RetailerPriceResult::retailer)
            .containsExactly("AMAZON", "FLIPKART", "CROMA");
        assertThat(response.results().get(0).status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(response.results().get(1).status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(response.lowestPriceRetailer()).isEqualTo("FLIPKART");
        assertThat(response.lowestPrice()).isEqualByComparingTo("149999");
        verify(client, never()).product(eq(Retailer.FLIPKART), eq(Map.of("id", "TABLET2024")), any());
        verify(record).setProductCategory(ProductCategory.ELECTRONICS);
    }

    @Test
    void verifiedSearchVariantEvidenceSurvivesSparseFlipkartAndCromaDetails() throws Exception {
        UUID user = UUID.randomUUID(), id = UUID.randomUUID();
        String asin = "B0IPHONE18";
        var record = mock(SavedProduct.class);
        when(record.getId()).thenReturn(id);
        when(record.getRetailer()).thenReturn(Retailer.AMAZON);
        when(record.getRetailerProductId()).thenReturn(asin);
        when(record.getAsin()).thenReturn(asin);
        when(record.getCanonicalUrl()).thenReturn("https://www.amazon.in/dp/" + asin);
        when(record.getTitle()).thenReturn("iPhone 18 Pro (256 GB) - Silver");
        when(record.getBrand()).thenReturn("Apple");
        when(record.getModelNumber()).thenReturn("EX256-S");
        when(record.getSpecifications()).thenReturn(json.readTree("""
            [{"name":"Manufacturer Part Number","value":"EX256-S"}]
            """));
        when(record.getProductCategory()).thenReturn(ProductCategory.OTHER);
        var repository = mock(SavedProductRepository.class);
        when(repository.findByIdAndUser_Id(id, user)).thenReturn(Optional.of(record));

        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        when(client.product(eq(Retailer.AMAZON), eq(Map.of("url", asin, "domain", "in")), any()))
            .thenReturn(json.readTree("""
                {"asin":"B0IPHONE18","domain":"in","brand":"Apple","title":"Apple iPhone 18 Pro (256GB, Silver)",
                 "price_value":160990,"availability":"IN_STOCK"}
                """));
        String query = "Apple iPhone 18 Pro Silver 256GB";
        when(client.search(eq(Retailer.FLIPKART), eq(query), any())).thenReturn(json.readTree("""
            {"products":[{"id":"PHONE18PRO","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)"}]}
            """));
        when(client.product(eq(Retailer.FLIPKART), eq(Map.of("id", "PHONE18PRO")), any()))
            .thenReturn(json.readTree("""
                {"id":"PHONE18PRO","brand":"Apple","model_number":"EX256-S","mpn":"EX256-S",
                 "condition":"New","title":"Apple iPhone 18 Pro",
                 "price":149999,"currency":"INR","in_stock":true,
                 "url":"https://www.flipkart.com/apple-iphone-18-pro/p/item18?pid=PHONE18PRO"}
                """));
        String cromaUrl = "https://www.croma.com/apple-iphone-18-pro/p/12345";
        when(client.search(eq(Retailer.CROMA), eq(query), any())).thenReturn(json.readTree("""
            {"count":1,"total":1,"products":[{"code":"12345","brand":"Apple",
             "name":"Apple iPhone 18 Pro (256GB, Silver)","url":"https://www.croma.com/apple-iphone-18-pro/p/12345"}]}
            """));
        when(client.product(eq(Retailer.CROMA), eq(Map.of("url", cromaUrl)), any()))
            .thenReturn(json.readTree("""
                {"code":"12345","brand":"Apple","model_number":"EX256-S","mpn":"EX256-S",
                 "name":"Apple iPhone 18 Pro","condition":"New","specifications":{"RAM":"12GB"},
                 "price":145999,"currency":"INR","availability":"UNKNOWN",
                 "url":"https://www.croma.com/apple-iphone-18-pro/p/12345"}
                """));

        var validator = new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator());
        var matcher = new ExactProductMatcher();
        var properties = new ApiShProperties();
        List<RetailerComparisonProvider> providers = List.of(Retailer.AMAZON, Retailer.FLIPKART, Retailer.CROMA).stream()
            .<RetailerComparisonProvider>map(retailer -> new ApiShRetailerComparisonProvider(retailer, client, properties,
                validator, matcher)).toList();
        var service = new PriceComparisonService(new ComparisonSubjectLoader(repository), providers, matcher, validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()), Runnable::run, Runnable::run, properties);

        var response = service.compare(user, id, null);

        assertThat(response.category()).isEqualTo("ELECTRONICS");
        assertThat(response.results()).extracting(RetailerPriceResult::status)
            .containsExactly(ComparisonResultStatus.AVAILABLE, ComparisonResultStatus.AVAILABLE,
                ComparisonResultStatus.AVAILABLE);
        assertThat(response.lowestPriceRetailer()).isEqualTo("FLIPKART");
        assertThat(response.lowestPrice()).isEqualByComparingTo("149999");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"condition=new", "ram=12GB"})
    void matchingManufacturerPartNumberAllowsOneSidedOptionalEvidence(String extra) {
        var subject = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (256GB, Silver)", "Example", "EX256-S", null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("mpn=EX256-S", "storage=256GB", "colour=Silver"));
        var candidateAttributes = new java.util.ArrayList<>(List.of("mpn=EX256-S", "storage=256GB", "colour=Silver"));
        candidateAttributes.add(extra);
        String title = extra.startsWith("ram") ? "Example Phone 10 (256GB, Silver) | Factory sealed"
            : "Example Phone 10 (256GB, Silver)";
        var candidate = new ExactProductMatcher.Candidate(null, "Example", "EX256-S", null, null,
            ProductCategory.ELECTRONICS, candidateAttributes, title);
        assertThat(new ExactProductMatcher().verify(subject, candidate).matched()).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "EX256-S,EX256-S,256GB,Silver,12GB,unknown,unverified_listing_condition",
        "EX256-S,EX256-S,256GB,Silver,12GB,refurbished,conflicting_condition",
        "EX256-S,EX256-S,256GB,Silver,12GB,renewed,conflicting_condition",
        "EX256-S,EX256-S,256GB,Silver,12GB,used,conflicting_condition",
        "EX256-S,EX256-S,512GB,Silver,12GB,new,conflicting_storage",
        "EX256-S,EX256-S,256GB,Black,12GB,new,conflicting_colour",
        "EX256-S,EX256-S,256GB,Silver,8GB,new,conflicting_ram",
        "EX256-S,EX256-S,256GB,Silver,12GB,new,conflicting_model",
        "EX256-S,OTHER-PART,256GB,Silver,12GB,new,conflicting_manufacturer_part_number",
        "EX256-S,,256GB,Silver,12GB,new,missing_source_condition"
    })
    void partNumberVerificationRetainsNegativeChecks(String sourcePart, String candidatePart, String storage,
                                                       String colour, String ram, String condition, String reason) {
        var subject = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "Example Phone 10 (256GB, Silver)", "Example", "EX256-S", null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN",
            List.of("mpn=" + sourcePart, "storage=256GB", "colour=Silver", "ram=12GB"));
        var attributes = new java.util.ArrayList<>(List.of("storage=" + storage, "colour=" + colour,
            "ram=" + ram, "condition=" + condition, "sku=EX256-S"));
        if (candidatePart != null) attributes.add("mpn=" + candidatePart);
        String model = reason.equals("conflicting_model") ? "OTHER-MODEL" : "EX256-S";
        var candidate = new ExactProductMatcher.Candidate(null, "Example", model, null, null,
            ProductCategory.ELECTRONICS, attributes, "Example Phone 10");
        assertThat(new ExactProductMatcher().verify(subject, candidate).reason()).isEqualTo(reason);
    }

    @Test
    void trustworthyCandidateManufacturerConflictStillRejectsIphone() throws Exception {
        var source = new ComparisonContext(UUID.randomUUID(), UUID.randomUUID(), Retailer.AMAZON, ASIN, ASIN,
            "iPhone 18 Pro (256 GB) - Silver", "Apple", "A-3294", null, null, null,
            ProductCategory.ELECTRONICS, URL, null, null, "INR", "UNKNOWN", List.of());
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = "Apple iPhone 18 Pro Silver 256GB";
        when(client.search(Retailer.FLIPKART, query)).thenReturn(json.readTree("""
            {"products":[{"id":"PHONE18PRO","brand":"Apple","title":"Apple iPhone 18 Pro (Silver, 256 GB)"}]}
            """));
        when(client.product(Retailer.FLIPKART, Map.of("id", "PHONE18PRO"))).thenReturn(json.readTree("""
            {"id":"PHONE18PRO","brand":"Apple","model_number":"A-9999","title":"Apple iPhone 18 Pro (Silver, 256 GB)",
             "price":149999,"currency":"INR","in_stock":true,
             "url":"https://www.flipkart.com/apple-iphone-18-pro/p/item18?pid=PHONE18PRO",
             "selected_attributes":[{"name":"Storage","value":"256 GB"},{"name":"Color","value":"Silver"}]}
            """));
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(),
            new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator()), new ExactProductMatcher());

        assertThat(provider.compare(source, "INR", "").status())
            .isEqualTo(ComparisonResultStatus.PRODUCT_NOT_FOUND);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void comparesLegacySavedPhoneWithNormalizedIdentityAndKeepsVerifiedQuote(boolean cromaHasMatch) throws Exception {
        UUID user = UUID.randomUUID(), id = UUID.randomUUID();
        var record = mock(SavedProduct.class);
        when(record.getId()).thenReturn(id);
        when(record.getRetailer()).thenReturn(Retailer.AMAZON);
        when(record.getAsin()).thenReturn(ASIN);
        when(record.getRetailerProductId()).thenReturn(ASIN);
        when(record.getCanonicalUrl()).thenReturn(URL);
        when(record.getBrand()).thenReturn("Visit the Samsung Store");
        when(record.getModelNumber()).thenReturn("2026");
        when(record.getTitle()).thenReturn(TITLE);
        when(record.getProductCategory()).thenReturn(ProductCategory.ELECTRONICS);
        when(record.getSpecifications()).thenReturn(json.readTree("""
            [{"name":"Memory Storage Capacity","value":"256GB"},{"name":"Model Year","value":"2026"}]
            """));
        var repository = mock(SavedProductRepository.class);
        when(repository.findByIdAndUser_Id(id,user)).thenReturn(Optional.of(record));
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        when(client.product(Retailer.AMAZON,Map.of("url",ASIN,"domain","in"))).thenReturn(json.readTree("""
            {"asin":"B0TEST1234","domain":"amazon.in","brand":"Samsung","title":"Samsung Galaxy S26 5G",
             "price_value":79999,"availability":null,"details":{"Item model number":"SM-EX100"}}
            """));
        when(client.product(eq(Retailer.AMAZON),eq(Map.of("url",ASIN,"domain","in")),any()))
            .thenReturn(json.readTree("""
                {"asin":"B0TEST1234","domain":"amazon.in","brand":"Samsung","title":"Samsung Galaxy S26 5G",
                 "price_value":79999,"availability":null,"price_fetched_at":"2026-11-20T09:00:00Z",
                 "details":{"Item model number":"SM-EX100"}}
                """));
        String query = "Samsung Galaxy S26 5G White 256GB";
        when(client.search(Retailer.FLIPKART,query)).thenReturn(json.readTree("""
            {"products":[{"brand":"Samsung","title":"Samsung Galaxy S26 Ultra 5G","id":"OTHER123"},
                         {"brand":"Another","title":"Samsung Galaxy S26","id":"BRAND123"},
                         {"brand":"Samsung","title":"Replacement charger for Galaxy S26","id":"PART123"}]}
            """));
        when(client.search(eq(Retailer.FLIPKART),eq(query),any())).thenReturn(json.readTree("""
            {"products":[{"brand":"Samsung","title":"Samsung Galaxy S26 Ultra 5G","id":"OTHER123"},
                         {"brand":"Another","title":"Samsung Galaxy S26","id":"BRAND123"},
                         {"brand":"Samsung","title":"Replacement charger for Galaxy S26","id":"PART123"}]}
            """));
        when(client.search(Retailer.CROMA,query)).thenReturn(json.readTree("{\"count\":0,\"products\":[]}"));
        String cromaUrl = "https://www.croma.com/samsung-galaxy-s26/p/12345";
        when(client.search(eq(Retailer.CROMA),eq(query),any())).thenReturn(json.readTree(cromaHasMatch ? """
            {"count":1,"products":[{"code":"12345","brand":"Samsung","name":"Samsung Galaxy S26 5G (White, 12GB RAM, 256GB)",
             "url":"https://www.croma.com/samsung-galaxy-s26/p/12345"}]}
            """ : "{\"count\":0,\"products\":[]}"));
        if (cromaHasMatch) when(client.product(eq(Retailer.CROMA), eq(Map.of("url", cromaUrl)), any()))
            .thenReturn(json.readTree("""
                {"code":"12345","brand":"Samsung","name":"Samsung Galaxy S26 5G (White, 12GB RAM, 256GB)",
                 "url":"https://www.croma.com/samsung-galaxy-s26/p/12345","price":80999,"in_stock":true}
                """));
        var validator = new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator());
        var matcher = new ExactProductMatcher();
        List<RetailerComparisonProvider> providers = List.of(Retailer.AMAZON,Retailer.FLIPKART,Retailer.CROMA).stream()
            .<RetailerComparisonProvider>map(r -> new ApiShRetailerComparisonProvider(r,client,new ApiShProperties(),validator,matcher)).toList();
        var service = new PriceComparisonService(new ComparisonSubjectLoader(repository),providers,matcher,validator,
            ComparisonCacheConfiguration.create(Ticker.systemTicker()),Runnable::run,Runnable::run);
        var response = service.compare(user,id,null);
        var amazon = response.results().getFirst();
        assertThat(amazon.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(amazon.currentPrice()).isEqualByComparingTo("79999");
        assertThat(amazon.productUrl()).isEqualTo(URL);
        assertThat(amazon.availability()).isEqualTo("UNKNOWN");
        assertThat(amazon.priceFetchedAt()).isEqualTo(java.time.Instant.parse("2026-11-20T09:00:00Z"));
        if (cromaHasMatch) {
            assertThat(response.results().get(2).status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
            assertThat(response.lowestPriceRetailer()).isEqualTo("CROMA");
            assertThat(response.lowestPrice()).isEqualByComparingTo("80999");
        } else {
            assertThat(response.lowestPrice()).isNull();
        }
        verify(client).search(eq(Retailer.FLIPKART),eq(query),any());
        verify(client).search(eq(Retailer.CROMA),eq(query),any());
        verify(client,never()).product(eq(Retailer.FLIPKART),anyMap());
    }

    @Test
    void commercialModelAndExactVariantCanVerifyAcrossRetailersWithoutAnInventedManufacturerModel() throws Exception {
        var source = source(TITLE, "Visit the Samsung Store", ProductCategory.ELECTRONICS);
        var client = mock(ApiShClient.class);
        when(client.configured()).thenReturn(true);
        String query = "Samsung Galaxy S26 5G White 256GB";
        when(client.search(Retailer.FLIPKART, query)).thenReturn(json.readTree("""
            {"products":[{"id":"MOBEXAMPLE1","brand":"Samsung",
              "title":"Samsung Galaxy S26 5G (White, 12GB RAM, 256GB Storage)"}]}
            """));
        when(client.product(Retailer.FLIPKART, Map.of("id", "MOBEXAMPLE1"))).thenReturn(json.readTree("""
            {"id":"MOBEXAMPLE1","brand":"Brand: Samsung",
             "title":"Samsung Galaxy S26 5G (White, 12GB RAM, 256GB Storage)",
             "price":78999,"in_stock":true,
             "url":"https://www.flipkart.com/samsung-galaxy-s26/p/item123?pid=MOBEXAMPLE1",
             "selected_attributes":[{"name":"RAM","value":"12 GB"},{"name":"Storage","value":"256 GB"},
                                    {"name":"Color","value":"White"}]}
            """));
        var validator = new RetailerProductUrlValidator(new AmazonIndiaProductUrlValidator());
        var provider = new ApiShRetailerComparisonProvider(Retailer.FLIPKART, client, new ApiShProperties(),
            validator, new ExactProductMatcher());

        var result = provider.compare(source, "INR", "");

        assertThat(result.status()).isEqualTo(ComparisonResultStatus.AVAILABLE);
        assertThat(result.currentPrice()).isEqualByComparingTo("78999");
        verify(client).search(Retailer.FLIPKART, query);
    }

    @Test
    void normalizedBrandsCannotOverrideConflictingVariantOrMissingManufacturerEvidence() {
        var subject = new ComparisonContext(UUID.randomUUID(),UUID.randomUUID(),Retailer.AMAZON,ASIN,ASIN,TITLE,
            "Visit the Samsung Store","SM-100",null,null,null,ProductCategory.ELECTRONICS,URL,null,null,"INR","UNKNOWN",List.of());
        var matcher = new ExactProductMatcher();
        var attrs = List.of("RAM=12 GB","Storage=256GB","Color=White");
        assertThat(matcher.matches(subject,new ExactProductMatcher.Candidate(null,"BRAND: samsung","SM-100",null,null,
            ProductCategory.ELECTRONICS,attrs))).isTrue();
        for (var conflicting : List.of(List.of("RAM=8GB","Storage=256GB","Color=White"),
            List.of("RAM=12GB","Storage=512GB","Color=White"),List.of("RAM=12GB","Storage=256GB","Color=Black"))) {
            assertThat(matcher.matches(subject,new ExactProductMatcher.Candidate(null,"Samsung","SM-100",null,null,
                ProductCategory.ELECTRONICS,conflicting))).isFalse();
        }
        assertThat(matcher.matches(subject,new ExactProductMatcher.Candidate(null,"Another Brand","SM-100",null,null,
            ProductCategory.ELECTRONICS,attrs))).isFalse();
        assertThat(matcher.matches(subject,new ExactProductMatcher.Candidate(null,"Samsung","2026",null,null,
            ProductCategory.ELECTRONICS,attrs))).isFalse();
    }

    private ComparisonContext source(String title,String brand,ProductCategory category) {
        return new ComparisonContext(UUID.randomUUID(),UUID.randomUUID(),Retailer.AMAZON,ASIN,ASIN,title,brand,"2026",null,
            null,null,category,URL,null,null,"INR","UNKNOWN",List.of());
    }
}
