package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;

@Document(collection = "order_attributions")
public class OrderAttribution {
    @Id
    private String id;
    private String orderId;
    private String orderNumber;
    private String checkoutGroupId;
    private String customerId;
    private String sessionId;
    private String eventId;
    private String channel;
    private TouchPoint firstTouch;
    private TouchPoint lastTouch;
    private String fbp;
    private String fbc;
    private String gaClientId;
    private String userAgent;
    private String deviceType;
    private String browser;
    private String inAppBrowser;
    private String ipAddress;
    private String state;
    private String pincode;
    private Instant firstVisitAt;
    private Instant lastVisitAt;
    private Instant orderAt;
    private Integer daysToConvert;
    private Boolean isReturningCustomer;
    private Instant piiRedactedAt;
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }

    public String getOrderNumber() { return orderNumber; }
    public void setOrderNumber(String orderNumber) { this.orderNumber = orderNumber; }

    public String getCheckoutGroupId() { return checkoutGroupId; }
    public void setCheckoutGroupId(String checkoutGroupId) { this.checkoutGroupId = checkoutGroupId; }

    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }

    public TouchPoint getFirstTouch() { return firstTouch; }
    public void setFirstTouch(TouchPoint firstTouch) { this.firstTouch = firstTouch; }

    public TouchPoint getLastTouch() { return lastTouch; }
    public void setLastTouch(TouchPoint lastTouch) { this.lastTouch = lastTouch; }

    public String getFbp() { return fbp; }
    public void setFbp(String fbp) { this.fbp = fbp; }

    public String getFbc() { return fbc; }
    public void setFbc(String fbc) { this.fbc = fbc; }

    public String getGaClientId() { return gaClientId; }
    public void setGaClientId(String gaClientId) { this.gaClientId = gaClientId; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }

    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }

    public String getBrowser() { return browser; }
    public void setBrowser(String browser) { this.browser = browser; }

    public String getInAppBrowser() { return inAppBrowser; }
    public void setInAppBrowser(String inAppBrowser) { this.inAppBrowser = inAppBrowser; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getPincode() { return pincode; }
    public void setPincode(String pincode) { this.pincode = pincode; }

    public Instant getFirstVisitAt() { return firstVisitAt; }
    public void setFirstVisitAt(Instant firstVisitAt) { this.firstVisitAt = firstVisitAt; }

    public Instant getLastVisitAt() { return lastVisitAt; }
    public void setLastVisitAt(Instant lastVisitAt) { this.lastVisitAt = lastVisitAt; }

    public Instant getOrderAt() { return orderAt; }
    public void setOrderAt(Instant orderAt) { this.orderAt = orderAt; }

    public Integer getDaysToConvert() { return daysToConvert; }
    public void setDaysToConvert(Integer daysToConvert) { this.daysToConvert = daysToConvert; }

    public Boolean getIsReturningCustomer() { return isReturningCustomer; }
    public void setIsReturningCustomer(Boolean isReturningCustomer) { this.isReturningCustomer = isReturningCustomer; }

    public Instant getPiiRedactedAt() { return piiRedactedAt; }
    public void setPiiRedactedAt(Instant piiRedactedAt) { this.piiRedactedAt = piiRedactedAt; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
