package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.ConversionDeliveryLog;
import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderAttribution;
import com.ebs.biocrop.repository.ConversionDeliveryLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side GA4 Measurement Protocol dispatch for purchase events.
 */
@Service
public class Ga4MeasurementService {

    private static final Logger log = LoggerFactory.getLogger(Ga4MeasurementService.class);

    @Value("${app.ga4.measurement-id:${GA4_MEASUREMENT_ID:G-N9L7EN9BYK}}")
    private String measurementId;

    @Value("${app.ga4.api-secret:${GA4_API_SECRET:}}")
    private String apiSecret;

    private final ConversionDeliveryLogRepository deliveryLogRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public Ga4MeasurementService(
            ConversionDeliveryLogRepository deliveryLogRepository,
            ObjectMapper objectMapper) {
        this.deliveryLogRepository = deliveryLogRepository;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Async
    public void sendPurchaseEvent(Order order, OrderAttribution attr) {
        if (order == null || attr == null) return;
        String eventId = attr.getEventId() != null && !attr.getEventId().isBlank()
                ? attr.getEventId()
                : "pur_" + order.getCheckoutGroupId();

        if (deliveryLogRepository.findByTargetAndEventId("GA4_MP", eventId).isPresent()) {
            return;
        }

        ConversionDeliveryLog logEntry = new ConversionDeliveryLog();
        logEntry.setTarget("GA4_MP");
        logEntry.setEventName("purchase");
        logEntry.setEventId(eventId);
        logEntry.setEntityType("ORDER");
        logEntry.setEntityId(order.getId());

        if (measurementId == null || measurementId.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            logEntry.setStatus("SKIPPED");
            logEntry.setLastError("GA4_MEASUREMENT_ID or GA4_API_SECRET not configured");
            deliveryLogRepository.save(logEntry);
            return;
        }

        String clientId = (attr.getGaClientId() != null && !attr.getGaClientId().isBlank())
                ? attr.getGaClientId().trim()
                : ((attr.getSessionId() != null && !attr.getSessionId().isBlank())
                        ? attr.getSessionId()
                        : (order.getCustomerId() != null && !order.getCustomerId().isBlank()
                                ? order.getCustomerId()
                                : eventId));

        double value = order.getFinancialSummary() != null && order.getFinancialSummary().getCurrentOrderTotal() != null
                ? order.getFinancialSummary().getCurrentOrderTotal().doubleValue()
                : 0.0;

        List<Map<String, Object>> items = new ArrayList<>();
        if (order.getItems() != null) {
            for (var item : order.getItems()) {
                Map<String, Object> m = new LinkedHashMap<>();
                if (item.getProductId() != null) m.put("item_id", item.getProductId());
                if (item.getProductSnapshot() != null && item.getProductSnapshot().getTitle() != null) {
                    m.put("item_name", item.getProductSnapshot().getTitle());
                }
                if (item.getVariantSnapshot() != null && item.getVariantSnapshot().getLabel() != null) {
                    m.put("item_variant", item.getVariantSnapshot().getLabel());
                }
                m.put("quantity", item.getQuantity() != null ? item.getQuantity() : 1);
                if (item.getUnitPrice() != null) m.put("price", item.getUnitPrice().doubleValue());
                items.add(m);
            }
        }

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("transaction_id", order.getOrderNumber() != null ? order.getOrderNumber() : order.getId());
        params.put("currency", "INR");
        params.put("value", value);
        if (!items.isEmpty()) params.put("items", items);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("name", "purchase");
        event.put("params", params);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("client_id", clientId);
        if (order.getCustomerId() != null && !order.getCustomerId().isBlank()) {
            payload.put("user_id", order.getCustomerId());
        }
        payload.put("events", List.of(event));

        logEntry.setAttempts(1);
        logEntry.setUpdatedAt(Instant.now());

        try {
            String url = "https://www.google-analytics.com/mp/collect?measurement_id="
                    + URLEncoder.encode(measurementId, StandardCharsets.UTF_8)
                    + "&api_secret=" + URLEncoder.encode(apiSecret, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            logEntry.setLastHttpStatus(resp.statusCode());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                logEntry.setStatus("SENT");
                logEntry.setSentAt(Instant.now());
            } else {
                logEntry.setStatus("FAILED");
                logEntry.setLastError("GA4 MP HTTP " + resp.statusCode() + ": " + resp.body());
            }
        } catch (Exception e) {
            logEntry.setStatus("FAILED");
            logEntry.setLastError(e.getMessage());
            log.warn("GA4 Measurement Protocol dispatch failed for event {}: {}", eventId, e.getMessage());
        }
        deliveryLogRepository.save(logEntry);
    }
}
