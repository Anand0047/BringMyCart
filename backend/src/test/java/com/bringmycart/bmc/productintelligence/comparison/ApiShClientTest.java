package com.bringmycart.bmc.productintelligence.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.bringmycart.bmc.retailer.Retailer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ApiShClientTest {
    @Test
    void amazonProductRequestUsesIndiaDomainKeyAndThreeCredits() throws Exception {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(3)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/amazon/v1/product?")))
            .andExpect(method(org.springframework.http.HttpMethod.GET))
            .andExpect(header("x-api-key", "unit-test-key"))
            .andExpect(queryParam("url", "B0TEST1234"))
            .andExpect(queryParam("domain", "in"))
            .andRespond(withSuccess("{\"asin\":\"B0TEST1234\",\"price_value\":1234}", MediaType.APPLICATION_JSON));

        ApiShClient client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        assertThat(client.product(Retailer.AMAZON, java.util.Map.of("url", "B0TEST1234", "domain", "in"))
            .path("price_value").decimalValue()).isEqualByComparingTo("1234");
        verify(budget).reserve(3);
        server.verify();
    }

    @Test
    void searchQueryIsEncodedByUriBuilderAndCostsOneCredit() throws Exception {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/myntra/v1/search?")))
            .andExpect(method(org.springframework.http.HttpMethod.GET))
            .andExpect(header("x-api-key", "unit-test-key"))
            .andExpect(decodedQueryParam("q", "Nike Pegasus 41"))
            .andRespond(withSuccess("{\"products\":[]}", MediaType.APPLICATION_JSON));

        ApiShClient client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        assertThat(client.search(Retailer.MYNTRA, "Nike Pegasus 41").path("products").isArray()).isTrue();
        verify(budget).reserve(1);
        server.verify();
    }

    @Test
    void routesSearchAndProductRequestsForAllFourRetailersWithDocumentedCreditCosts() throws Exception {
        var expected = java.util.Map.of(
            Retailer.AMAZON, new String[]{"/amazon/v1/search", "/amazon/v1/product", "3"},
            Retailer.FLIPKART, new String[]{"/flipkart/v1/search", "/flipkart/v1/product", "1"},
            Retailer.MYNTRA, new String[]{"/myntra/v1/search", "/myntra/v1/product", "1"},
            Retailer.CROMA, new String[]{"/croma/v1/search", "/croma/v1/product", "1"});

        for (var entry : expected.entrySet()) {
            Retailer retailer = entry.getKey();
            String[] contract = entry.getValue();
            var properties = configured();
            var builder = RestClient.builder().baseUrl("https://api.api.sh");
            var server = MockRestServiceServer.bindTo(builder).build();
            var budget = mock(ApiShCreditBudget.class);
            when(budget.reserve(1)).thenReturn(true);
            when(budget.reserve(Integer.parseInt(contract[2]))).thenReturn(true);
            server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh" + contract[0] + "?")))
                .andExpect(header("x-api-key", "unit-test-key"))
                .andExpect(decodedQueryParam("q", "Acme M100"))
                .andRespond(withSuccess("{\"products\":[]}", MediaType.APPLICATION_JSON));
            java.util.Map<String, String> params = retailer == Retailer.AMAZON
                ? java.util.Map.of("url", "B0TEST1234", "domain", "in")
                : retailer == Retailer.CROMA ? java.util.Map.of("url", "https://www.croma.com/x/p/12345")
                : java.util.Map.of("id", retailer == Retailer.FLIPKART ? "PID1234567" : "12345678");
            server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh" + contract[1] + "?")))
                .andExpect(header("x-api-key", "unit-test-key"))
                .andRespond(withSuccess("{\"product\":{}}", MediaType.APPLICATION_JSON));

            ApiShClient client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
            client.search(retailer, "Acme M100");
            client.product(retailer, params);

            if ("1".equals(contract[2])) {
                org.mockito.Mockito.verify(budget, org.mockito.Mockito.times(2)).reserve(1);
            } else {
                verify(budget).reserve(1);
                verify(budget).reserve(3);
            }
            server.verify();
        }
    }

    @Test
    void encodesSpecialSearchCharactersOnceAndPreservesDecodedProviderQuery() {
        String query = "Nike & Pegasus+41/Blue";
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/flipkart/v1/search?")))
            .andExpect(decodedQueryParam("q", query))
            .andExpect(request -> {
                String rawQuery = request.getURI().getRawQuery();
                assertThat(rawQuery).contains("q=Nike%20%26%20Pegasus%2B41%2FBlue")
                    .doesNotContain("%2520", "%2526", "%252B", "%252F");
            })
            .andRespond(withSuccess("{\"products\":[]}", MediaType.APPLICATION_JSON));

        new ApiShClient(builder.build(), properties, budget, new ObjectMapper()).search(Retailer.FLIPKART, query);
        server.verify();
    }

    @Test
    void mapsProviderAuthenticationFailureWithoutExposingResponseBody() {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/amazon/v1/search?")))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"private provider response\"}"));
        ApiShClient client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());

        assertThatThrownBy(() -> client.search(Retailer.AMAZON, "Brand Model"))
            .isInstanceOfSatisfying(ApiShCallException.class,
                error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.AUTHENTICATION))
            .hasMessage("API.SH request failed");
        server.verify();
    }

    @Test
    void refusesCallsBeforeNetworkWhenApplicationBudgetIsExhausted() {
        var properties = configured();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(false);
        var client = new ApiShClient(RestClient.builder().baseUrl("https://api.api.sh").build(), properties, budget,
            new ObjectMapper());

        assertThatThrownBy(() -> client.search(Retailer.AMAZON, "Brand Model"))
            .isInstanceOfSatisfying(ApiShCallException.class,
                error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.APPLICATION_BUDGET_EXHAUSTED));
        verify(budget).reserve(1);
    }

    @Test
    void mapsProviderCreditExhaustionAndRateLimitsSeparately() {
        assertFailure(HttpStatus.PAYMENT_REQUIRED, ApiShCallException.Kind.PROVIDER_BUDGET_EXHAUSTED);
        assertFailure(HttpStatus.TOO_MANY_REQUESTS, ApiShCallException.Kind.RATE_LIMITED);
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE, ApiShCallException.Kind.REMOTE_FAILURE);
    }

    @Test
    void rejectsMalformedJsonAsInvalidProviderResponse() {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/amazon/v1/search?")))
            .andRespond(withSuccess("not-json", MediaType.APPLICATION_JSON));
        var client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        assertThatThrownBy(() -> client.search(Retailer.AMAZON, "Brand Model"))
            .isInstanceOfSatisfying(ApiShCallException.class,
                error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.INVALID_RESPONSE));
        server.verify();
    }

    @Test
    void missingApiKeyPreventsCreditReservationAndNetworkCall() {
        var properties = new ApiShProperties();
        var budget = mock(ApiShCreditBudget.class);
        var client = new ApiShClient(RestClient.builder().baseUrl("https://api.api.sh").build(), properties, budget,
            new ObjectMapper());
        assertThatThrownBy(() -> client.search(Retailer.AMAZON, "Brand Model"))
            .isInstanceOfSatisfying(ApiShCallException.class,
                error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.NOT_CONFIGURED));
        org.mockito.Mockito.verifyNoInteractions(budget);
    }

    private void assertFailure(HttpStatus status, ApiShCallException.Kind expected) {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("https://api.api.sh/amazon/v1/search?")))
            .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"sanitized test error\"}"));
        var client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        assertThatThrownBy(() -> client.search(Retailer.AMAZON, "Brand Model"))
            .isInstanceOfSatisfying(ApiShCallException.class, error -> {
                assertThat(error.kind()).isEqualTo(expected);
                assertThat(error.status()).isEqualTo(status.value());
            });
        server.verify();
    }

    @Test
    void sharedPermitTimesOutAcrossRetailersBeforeCreditsAndIsReleasedAfterAnErrorEnvelope() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var properties = configured();
        properties.setPermitWait(java.time.Duration.ofMillis(50));
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(3)).thenReturn(true);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/amazon/v1/product"))).andRespond(request -> {
            entered.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("Timed out awaiting test release");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.IOException(e);
            }
            return withSuccess("{\"success\":false,\"error\":\"fixture\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/croma/v1/search")))
            .andRespond(withSuccess("{\"products\":[]}", MediaType.APPLICATION_JSON));
        var client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> client.product(Retailer.AMAZON, java.util.Map.of("url","B0TEST1234","domain","in")));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> client.search(Retailer.CROMA, "example"))
                .isInstanceOfSatisfying(ApiShCallException.class, e -> assertThat(e.kind()).isEqualTo(ApiShCallException.Kind.TIMEOUT));
            verify(budget, org.mockito.Mockito.never()).reserve(1);
            release.countDown();
            assertThatThrownBy(() -> first.get(5, java.util.concurrent.TimeUnit.SECONDS))
                .cause().isInstanceOfSatisfying(ApiShCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(ApiShCallException.Kind.REMOTE_FAILURE);
                    assertThat(e.status()).isEqualTo(200);
                });
            client.search(Retailer.CROMA, "example");
            verify(budget).reserve(1);
            server.verify();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void timeoutDefaultsAreConfigurableAndLeaveRoomForSerializedCalls() {
        var properties = new ApiShProperties();
        assertThat(properties.getConnectTimeout()).isEqualTo(java.time.Duration.ofSeconds(5));
        assertThat(properties.getReadTimeout()).isEqualTo(java.time.Duration.ofSeconds(20));
        assertThat(properties.getPermitWait()).isEqualTo(java.time.Duration.ofSeconds(45));
        assertThat(properties.getRetailerTimeout()).isEqualTo(java.time.Duration.ofSeconds(85));
        assertThat(properties.getOverallTimeout()).isEqualTo(java.time.Duration.ofSeconds(90));
        properties.setReadTimeout(java.time.Duration.ofSeconds(11));
        assertThat(properties.getReadTimeout()).isEqualTo(java.time.Duration.ofSeconds(11));
    }

    @Test
    void expiredDeadlineDoesNotAcquireCreditsOrStartARequest() {
        var properties = configured();
        var budget = mock(ApiShCreditBudget.class);
        var client = new ApiShClient(RestClient.builder().baseUrl("https://api.api.sh").build(), properties, budget,
            new ObjectMapper());

        assertThatThrownBy(() -> client.search(Retailer.FLIPKART, "query",
            java.time.Instant.now().plus(properties.getReadTimeout()).minusMillis(1)))
            .isInstanceOfSatisfying(ApiShCallException.class,
                error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.TIMEOUT));
        org.mockito.Mockito.verifyNoInteractions(budget);
    }

    @Test
    void connectionTimeoutIsClassifiedAndPermitIsReleased() throws Exception {
        var properties = configured();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        var requestFactory = mock(org.springframework.http.client.ClientHttpRequestFactory.class);
        var request = mock(org.springframework.http.client.ClientHttpRequest.class);
        when(requestFactory.createRequest(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(request);
        when(request.getHeaders()).thenReturn(new org.springframework.http.HttpHeaders());
        when(request.getBody()).thenReturn(new java.io.ByteArrayOutputStream());
        when(request.execute()).thenThrow(new org.springframework.web.client.ResourceAccessException("connect",
            new java.net.http.HttpConnectTimeoutException("connect timed out")));
        var client = new ApiShClient(RestClient.builder().baseUrl("https://api.api.sh")
            .requestFactory(requestFactory).build(), properties, budget, new ObjectMapper());

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> client.search(Retailer.FLIPKART, "query"))
                .isInstanceOfSatisfying(ApiShCallException.class,
                    error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.TIMEOUT));
        }
        verify(budget, org.mockito.Mockito.times(2)).reserve(1);
    }

    @Test
    void responseBodyTimeoutAfterHttp200PreservesStatusAndReleasesPermit() throws Exception {
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(1)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/flipkart/v1/search"))).andRespond(request -> {
            var response = mock(org.springframework.http.client.ClientHttpResponse.class);
            when(response.getStatusCode()).thenReturn(HttpStatus.OK);
            when(response.getHeaders()).thenReturn(new org.springframework.http.HttpHeaders());
            when(response.getBody()).thenReturn(new java.io.InputStream() {
                @Override public int read() throws java.io.IOException {
                    throw new java.net.SocketTimeoutException("fixture body timed out");
                }
            });
            return response;
        });
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/croma/v1/search")))
            .andRespond(withSuccess("{\"products\":[]}", MediaType.APPLICATION_JSON));
        var client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());

        assertThatThrownBy(() -> client.search(Retailer.FLIPKART, "query"))
            .isInstanceOfSatisfying(ApiShCallException.class, error -> {
                assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.TIMEOUT);
                assertThat(error.status()).isEqualTo(200);
            });
        assertThat(client.search(Retailer.CROMA, "query").path("products").isArray()).isTrue();
        server.verify();
    }

    @Test
    void interruptedPermitWaitPreservesInterruptAndDoesNotReserveCredits() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var properties = configured();
        var builder = RestClient.builder().baseUrl("https://api.api.sh");
        var server = MockRestServiceServer.bindTo(builder).build();
        var budget = mock(ApiShCreditBudget.class);
        when(budget.reserve(3)).thenReturn(true);
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/amazon/v1/product"))).andRespond(request -> {
            entered.countDown();
            try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return withSuccess("{\"asin\":\"B0TEST1234\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        var client = new ApiShClient(builder.build(), properties, budget, new ObjectMapper());
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var holder = executor.submit(() -> client.product(Retailer.AMAZON,
                java.util.Map.of("url", "B0TEST1234", "domain", "in")));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Thread.currentThread().interrupt();
            try {
                assertThatThrownBy(() -> client.search(Retailer.CROMA, "query"))
                    .isInstanceOfSatisfying(ApiShCallException.class,
                        error -> assertThat(error.kind()).isEqualTo(ApiShCallException.Kind.TIMEOUT));
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            verify(budget, org.mockito.Mockito.never()).reserve(1);
            release.countDown();
            holder.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private ApiShProperties configured() {
        var properties = new ApiShProperties();
        properties.setApiKey("unit-test-key");
        return properties;
    }

    private org.springframework.test.web.client.RequestMatcher decodedQueryParam(String name, String expected) {
        return request -> {
            String rawQuery = request.getURI().getRawQuery();
            String found = java.util.Arrays.stream(rawQuery == null ? new String[0] : rawQuery.split("&"))
                .map(pair -> pair.split("=", 2))
                .filter(parts -> parts.length == 2
                    && java.net.URLDecoder.decode(parts[0], java.nio.charset.StandardCharsets.UTF_8).equals(name))
                .map(parts -> java.net.URLDecoder.decode(parts[1], java.nio.charset.StandardCharsets.UTF_8))
                .findFirst().orElse(null);
            assertThat(found).isEqualTo(expected);
        };
    }
}
