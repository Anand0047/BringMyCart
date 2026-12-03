package com.bringmycart.bmc.productintelligence.comparison;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "bmc.product-intelligence.api-sh")
public class ApiShProperties {
    private String apiKey = "";
    private String baseUrl = "https://api.api.sh";
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration readTimeout = Duration.ofSeconds(20);
    private int monthlyBudgetCredits = 900;
    private int maxCandidatesToVerify = 2;
    private int maxConcurrentRequests = 1;
    private Duration permitWait = Duration.ofSeconds(45);
    private Duration retailerTimeout = Duration.ofSeconds(85);
    private Duration overallTimeout = Duration.ofSeconds(90);
    private final Map<String, String> searchPaths = new java.util.LinkedHashMap<>(Map.of(
        "AMAZON", "/amazon/v1/search", "FLIPKART", "/flipkart/v1/search",
        "MYNTRA", "/myntra/v1/search", "CROMA", "/croma/v1/search"));
    private final Map<String, String> productPaths = new java.util.LinkedHashMap<>(Map.of(
        "AMAZON", "/amazon/v1/product", "FLIPKART", "/flipkart/v1/product",
        "MYNTRA", "/myntra/v1/product", "CROMA", "/croma/v1/product"));

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey == null ? "" : apiKey.trim(); }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public Duration getConnectTimeout() { return connectTimeout; }
    public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }
    public Duration getReadTimeout() { return readTimeout; }
    public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }
    public int getMonthlyBudgetCredits() { return monthlyBudgetCredits; }
    public void setMonthlyBudgetCredits(int monthlyBudgetCredits) { this.monthlyBudgetCredits = monthlyBudgetCredits; }
    public int getMaxCandidatesToVerify() { return maxCandidatesToVerify; }
    public void setMaxCandidatesToVerify(int maxCandidatesToVerify) { this.maxCandidatesToVerify = maxCandidatesToVerify; }
    public int getMaxConcurrentRequests() { return maxConcurrentRequests; }
    public void setMaxConcurrentRequests(int value) { this.maxConcurrentRequests = value; }
    public Duration getPermitWait() { return permitWait; }
    public void setPermitWait(Duration value) { this.permitWait = value; }
    public Duration getRetailerTimeout() { return retailerTimeout; }
    public void setRetailerTimeout(Duration value) { this.retailerTimeout = value; }
    public Duration getOverallTimeout() { return overallTimeout; }
    public void setOverallTimeout(Duration value) { this.overallTimeout = value; }
    public Map<String, String> getSearchPaths() { return searchPaths; }
    public Map<String, String> getProductPaths() { return productPaths; }
}
