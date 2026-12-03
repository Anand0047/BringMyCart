package com.bringmycart.bmc.productintelligence.comparison;
import com.bringmycart.bmc.retailer.Retailer;
public interface RetailerComparisonProvider {
    Retailer retailer();
    RetailerComparisonCandidate compare(ComparisonContext product, String currency, String deliveryLocation);
}
