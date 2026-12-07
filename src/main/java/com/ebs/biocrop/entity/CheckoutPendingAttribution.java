package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;
import java.util.Map;

@Document(collection = "checkout_pending_attributions")
public class CheckoutPendingAttribution {
    @Id
    private String id;
    private String lookupKey; // e.g. rzp:<orderId> or fastrr:<orderId>
    private String customerId;
    private String eventId;
    private Map<String, Object> rawAttribution;
    private String ipAddress;
    private String userAgent;
    private Instant createdAt = Instant.now();
    private Instant expiresAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getLookupKey() { return lookupKey; }
    public void setLookupKey(String lookupKey) { this.lookupKey = lookupKey; }

    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public Map<String, Object> getRawAttribution() { return rawAttribution; }
    public void setRawAttribution(Map<String, Object> rawAttribution) { this.rawAttribution = rawAttribution; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}
