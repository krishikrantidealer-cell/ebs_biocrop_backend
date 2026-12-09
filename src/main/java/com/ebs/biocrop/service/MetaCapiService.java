package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.ConversionDeliveryLog;
import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderAttribution;
import com.ebs.biocrop.repository.ConversionDeliveryLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class MetaCapiService {

    private static final Logger log = LoggerFactory.getLogger(MetaCapiService.class);
    private final ConversionDeliveryLogRepository deliveryLogRepository;
    private final RestClient restClient = RestClient.create();

    @Value("${app.meta.pixel-id:${META_PIXEL_ID:1618725316676589}}")
    private String pixelId;

    @Value("${app.meta.capi-access-token:${META_CAPI_ACCESS_TOKEN:}}")
    private String accessToken;

    @Value("${app.meta.test-event-code:${META_TEST_EVENT_CODE:}}")
    private String testEventCode;

    public MetaCapiService(ConversionDeliveryLogRepository deliveryLogRepository) {
        this.deliveryLogRepository = deliveryLogRepository;
    }

    @Async
    public void sendPurchaseEvent(Order order, OrderAttribution attr) {
        if (order == null || attr == null) return;
        String eventId = attr.getEventId() != null && !attr.getEventId().isBlank()
                ? attr.getEventId()
                : "pur_" + order.getCheckoutGroupId();

        if (deliveryLogRepository.findByTargetAndEventId("META_CAPI", eventId).isPresent()) {
            return;
        }

        ConversionDeliveryLog logEntry = new ConversionDeliveryLog();
        logEntry.setTarget("META_CAPI");
        logEntry.setEventName("Purchase");
        logEntry.setEventId(eventId);
        logEntry.setEntityType("ORDER");
        logEntry.setEntityId(order.getId());

        if (accessToken == null || accessToken.isBlank()) {
            logEntry.setStatus("SKIPPED");
            logEntry.setLastError("META_CAPI_ACCESS_TOKEN not configured");
            deliveryLogRepository.save(logEntry);
            return;
        }

        Map<String, Object> userData = new LinkedHashMap<>();
        if (attr.getFbp() != null) userData.put("fbp", attr.getFbp());
        if (attr.getFbc() != null) userData.put("fbc", attr.getFbc());
        if (attr.getIpAddress() != null) userData.put("client_ip_address", attr.getIpAddress());
        if (attr.getUserAgent() != null) userData.put("client_user_agent", attr.getUserAgent());
        if (order.getCustomerSnapshot() != null) {
            String ph = normalizePhone(order.getCustomerSnapshot().getPhoneNumber());
            if (!ph.isEmpty()) userData.put("ph", List.of(sha256(ph)));
            String em = order.getCustomerSnapshot().getEmail();
            if (em != null && !em.isBlank()) userData.put("em", List.of(sha256(em.trim().toLowerCase(Locale.ROOT))));
        }

        double value = order.getFinancialSummary() != null && order.getFinancialSummary().getCurrentOrderTotal() != null
                ? order.getFinancialSummary().getCurrentOrderTotal().doubleValue()
                : 0.0;

        List<String> contentIds = new ArrayList<>();
        int numItems = 0;
        if (order.getItems() != null) {
            for (var item : order.getItems()) {
                numItems += item.getQuantity() != null ? item.getQuantity() : 1;
                String sku = item.getVariantSnapshot() != null ? item.getVariantSnapshot().getSku() : null;
                String cid = (sku != null && !sku.isBlank()) ? sku.trim() : item.getProductId();
                if (cid != null && !cid.isBlank() && !contentIds.contains(cid)) {
                    contentIds.add(cid);
                }
            }
        }

        Map<String, Object> customData = new LinkedHashMap<>();
        customData.put("currency", "INR");
        customData.put("value", value);
        customData.put("order_id", order.getOrderNumber() != null ? order.getOrderNumber() : order.getId());
        if (!contentIds.isEmpty()) {
            customData.put("content_ids", contentIds);
            customData.put("content_type", "product");
        }
        if (numItems > 0) {
            customData.put("num_items", numItems);
        }

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("event_name", "Purchase");
        event.put("event_time", Instant.now().getEpochSecond());
        event.put("event_id", eventId);
        event.put("action_source", "website");
        if (attr.getLastTouch() != null && attr.getLastTouch().getLandingPageUrl() != null) {
            event.put("event_source_url", attr.getLastTouch().getLandingPageUrl());
        }
        event.put("user_data", userData);
        event.put("custom_data", customData);

        dispatch(logEntry, event);
    }

    private void dispatch(ConversionDeliveryLog entry, Map<String, Object> event) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("data", List.of(event));
        if (testEventCode != null && !testEventCode.isBlank()) {
            body.put("test_event_code", testEventCode);
        }

        entry.setAttempts(entry.getAttempts() + 1);
        entry.setUpdatedAt(Instant.now());
        try {
            String url = "https://graph.facebook.com/v20.0/" + pixelId + "/events?access_token=" + accessToken;
            restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            entry.setStatus("SENT");
            entry.setLastHttpStatus(200);
            entry.setSentAt(Instant.now());
            entry.setLastError(null);
        } catch (Exception e) {
            log.warn("Meta CAPI dispatch failed for event {}: {}", entry.getEventId(), e.getMessage());
            entry.setStatus("FAILED");
            entry.setLastError(e.getMessage());
            long delayMinutes = (long) Math.pow(2, Math.min(5, entry.getAttempts()));
            entry.setNextRetryAt(Instant.now().plusSeconds(delayMinutes * 60));
        }
        deliveryLogRepository.save(entry);
    }

    @Scheduled(fixedDelayString = "${app.meta.capi-retry-interval-ms:300000}")
    public void retryFailedDeliveries() {
        if (accessToken == null || accessToken.isBlank()) return;
        List<ConversionDeliveryLog> failed = deliveryLogRepository
                .findByStatusAndAttemptsLessThanAndNextRetryAtBefore("FAILED", 5, Instant.now());
        for (ConversionDeliveryLog item : failed) {
            log.info("Meta CAPI retry scheduled for event {} (attempt {})", item.getEventId(), item.getAttempts() + 1);
        }
    }

    public static String normalizePhone(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 10) return "91" + digits;
        return digits;
    }

    public static String sha256(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            return "";
        }
    }
}
