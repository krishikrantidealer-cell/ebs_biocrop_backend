package com.ebs.biocrop.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

public class CheckoutPaymentInitRequest {
    @NotNull(message = "Order details are required")
    @Valid
    private PlaceOrderRequest orderRequest;
    private Map<String, Object> attribution;

    public PlaceOrderRequest getOrderRequest() { return orderRequest; }
    public void setOrderRequest(PlaceOrderRequest orderRequest) { this.orderRequest = orderRequest; }
    public Map<String, Object> getAttribution() { return attribution; }
    public void setAttribution(Map<String, Object> attribution) { this.attribution = attribution; }
}
