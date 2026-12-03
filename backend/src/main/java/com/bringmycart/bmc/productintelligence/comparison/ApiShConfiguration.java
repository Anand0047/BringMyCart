package com.bringmycart.bmc.productintelligence.comparison;

import java.net.http.HttpClient;
import com.bringmycart.bmc.retailer.Retailer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(ApiShProperties.class)
public class ApiShConfiguration {
    @Bean("apiShRestClient")
    RestClient apiShRestClient(RestClient.Builder builder, ApiShProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.getConnectTimeout()).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());
        return builder.baseUrl(properties.getBaseUrl()).requestFactory(requestFactory).build();
    }

    @Bean
    ApiShClient apiShClient(@Qualifier("apiShRestClient") RestClient client, ApiShProperties properties,
            ApiShCreditBudget creditBudget, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new ApiShClient(client, properties, creditBudget, objectMapper);
    }

    @Bean RetailerComparisonProvider amazonApiShComparisonProvider(ApiShClient client, ApiShProperties properties,
            com.bringmycart.bmc.retailer.RetailerProductUrlValidator validator) {
        return provider(Retailer.AMAZON, client, properties, validator);
    }
    @Bean RetailerComparisonProvider flipkartApiShComparisonProvider(ApiShClient client, ApiShProperties properties,
            com.bringmycart.bmc.retailer.RetailerProductUrlValidator validator) {
        return provider(Retailer.FLIPKART, client, properties, validator);
    }
    @Bean RetailerComparisonProvider myntraApiShComparisonProvider(ApiShClient client, ApiShProperties properties,
            com.bringmycart.bmc.retailer.RetailerProductUrlValidator validator) {
        return provider(Retailer.MYNTRA, client, properties, validator);
    }
    @Bean RetailerComparisonProvider cromaApiShComparisonProvider(ApiShClient client, ApiShProperties properties,
            com.bringmycart.bmc.retailer.RetailerProductUrlValidator validator) {
        return provider(Retailer.CROMA, client, properties, validator);
    }

    private RetailerComparisonProvider provider(Retailer retailer, ApiShClient client, ApiShProperties properties,
            com.bringmycart.bmc.retailer.RetailerProductUrlValidator validator) {
        return new ApiShRetailerComparisonProvider(retailer, client, properties, validator,
            new ExactProductMatcher());
    }
}
