package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.*;
import com.ebs.biocrop.repository.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

@Service
public class AttributionPersistenceService {

    private final AttributionEnrichmentService enrichmentService;
    private final OrderAttributionRepository orderAttributionRepository;
    private final LeadAttributionRepository leadAttributionRepository;
    private final CheckoutPendingAttributionRepository pendingRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final MetaCapiService metaCapiService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private Ga4MeasurementService ga4MeasurementService;

    public AttributionPersistenceService(
            AttributionEnrichmentService enrichmentService,
            OrderAttributionRepository orderAttributionRepository,
            LeadAttributionRepository leadAttributionRepository,
            CheckoutPendingAttributionRepository pendingRepository,
            OrderRepository orderRepository,
            UserRepository userRepository,
            MetaCapiService metaCapiService) {
        this.enrichmentService = enrichmentService;
        this.orderAttributionRepository = orderAttributionRepository;
        this.leadAttributionRepository = leadAttributionRepository;
        this.pendingRepository = pendingRepository;
        this.orderRepository = orderRepository;
        this.userRepository = userRepository;
        this.metaCapiService = metaCapiService;
    }

    public void savePendingAttribution(
            String lookupKey,
            String customerId,
            Map<String, Object> rawAttribution,
            HttpServletRequest request) {
        if (lookupKey == null || lookupKey.isBlank() || rawAttribution == null || rawAttribution.isEmpty()) {
            return;
        }
        CheckoutPendingAttribution pending = pendingRepository.findByLookupKey(lookupKey)
                .orElseGet(CheckoutPendingAttribution::new);
        pending.setLookupKey(lookupKey);
        pending.setCustomerId(customerId);
        pending.setEventId(str(rawAttribution.get("eventId")));
        pending.setRawAttribution(rawAttribution);
        pending.setIpAddress(enrichmentService.extractClientIp(request));
        pending.setUserAgent(enrichmentService.extractUserAgent(request));
        pending.setExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
        pendingRepository.save(pending);
    }

    @SuppressWarnings("unchecked")
    public OrderAttribution bindOrderAttribution(
            Order order,
            Map<String, Object> rawAttribution,
            String pendingLookupKey,
            HttpServletRequest request) {
        if (order == null || order.getId() == null) return null;
        if (orderAttributionRepository.existsByOrderId(order.getId())) {
            return orderAttributionRepository.findByOrderId(order.getId()).orElse(null);
        }

        CheckoutPendingAttribution pending = (pendingLookupKey != null && !pendingLookupKey.isBlank())
                ? pendingRepository.findByLookupKey(pendingLookupKey).orElse(null)
                : null;

        Map<String, Object> sourceMap = (rawAttribution != null && !rawAttribution.isEmpty())
                ? rawAttribution
                : (pending != null ? pending.getRawAttribution() : null);

        TouchPoint ft = null;
        TouchPoint lt = null;
        if (sourceMap != null) {
            if (sourceMap.get("firstTouch") instanceof Map) {
                ft = enrichmentService.parseTouchPoint((Map<String, Object>) sourceMap.get("firstTouch"));
            }
            if (sourceMap.get("lastTouch") instanceof Map) {
                lt = enrichmentService.parseTouchPoint((Map<String, Object>) sourceMap.get("lastTouch"));
            }
        }

        User customer = (order.getCustomerId() != null && !order.getCustomerId().isBlank())
                ? userRepository.findById(order.getCustomerId()).orElse(null)
                : null;
        if (ft == null && customer != null && customer.getFirstTouchAttribution() != null) {
            ft = customer.getFirstTouchAttribution();
        }
        if (lt == null) {
            lt = ft;
        }

        if (ft != null && customer != null && customer.getFirstTouchAttribution() == null) {
            customer.setFirstTouchAttribution(ft);
            userRepository.save(customer);
        }

        String ip = (pending != null && pending.getIpAddress() != null && !pending.getIpAddress().isBlank())
                ? pending.getIpAddress()
                : enrichmentService.extractClientIp(request);
        String ua = (pending != null && pending.getUserAgent() != null && !pending.getUserAgent().isBlank())
                ? pending.getUserAgent()
                : enrichmentService.extractUserAgent(request);

        Instant orderAt = order.getPlacedAt() != null
                ? order.getPlacedAt().atZone(AttributionEnrichmentService.IST_ZONE).toInstant()
                : Instant.now();
        Instant firstVisitAt = ft != null && ft.getVisitedAt() != null ? ft.getVisitedAt() : orderAt;
        Instant lastVisitAt = lt != null && lt.getVisitedAt() != null ? lt.getVisitedAt() : firstVisitAt;
        int daysToConvert = enrichmentService.computeDaysToConvert(firstVisitAt, orderAt);

        OrderAttribution oa = new OrderAttribution();
        oa.setOrderId(order.getId());
        oa.setOrderNumber(order.getOrderNumber());
        oa.setCheckoutGroupId(order.getCheckoutGroupId());
        oa.setCustomerId(order.getCustomerId());
        oa.setSessionId(sourceMap != null ? str(sourceMap.get("sessionId")) : null);
        oa.setEventId(sourceMap != null && str(sourceMap.get("eventId")) != null
                ? str(sourceMap.get("eventId"))
                : (pending != null && pending.getEventId() != null ? pending.getEventId() : "pur_" + order.getCheckoutGroupId()));
        oa.setFirstTouch(ft);
        oa.setLastTouch(lt);
        oa.setChannel(lt != null && lt.getChannel() != null ? lt.getChannel() : "Direct");
        if (sourceMap != null) {
            oa.setFbp(str(sourceMap.get("fbp")));
            oa.setFbc(str(sourceMap.get("fbc")));
            oa.setGaClientId(str(sourceMap.get("gaClientId")));
        }
        oa.setIpAddress(ip);
        oa.setUserAgent(ua);
        oa.setDeviceType(enrichmentService.detectDeviceType(ua));
        oa.setBrowser(enrichmentService.detectBrowser(ua));
        oa.setInAppBrowser(enrichmentService.detectInAppBrowser(ua));
        if (order.getShippingAddress() != null) {
            oa.setState(order.getShippingAddress().getState());
            oa.setPincode(order.getShippingAddress().getPincode());
        }
        oa.setFirstVisitAt(firstVisitAt);
        oa.setLastVisitAt(lastVisitAt);
        oa.setOrderAt(orderAt);
        oa.setDaysToConvert(daysToConvert);
        if (customer != null) {
            String rawGroup = order.getCheckoutGroupId();
            String baseGroup = (rawGroup != null && !rawGroup.isBlank())
                    ? rawGroup.replaceFirst("-S\\d+$", "")
                    : null;
            boolean returning;
            if (baseGroup != null) {
                returning = orderRepository.findByCustomerId(
                                customer.getId(),
                                org.springframework.data.domain.PageRequest.of(0, 50))
                        .getContent().stream()
                        .anyMatch(other -> {
                            String og = other.getCheckoutGroupId();
                            String ob = (og != null && !og.isBlank()) ? og.replaceFirst("-S\\d+$", "") : null;
                            return ob != null ? !ob.equals(baseGroup) : !other.getId().equals(order.getId());
                        });
            } else {
                returning = orderRepository.countByCustomerId(customer.getId()) > 1;
            }
            oa.setIsReturningCustomer(returning);
        }

        OrderAttribution saved = orderAttributionRepository.save(oa);
        AttributionSummary summary = enrichmentService.toSummary(ft, lt, daysToConvert);
        if (summary != null) {
            order.setAttributionSummary(summary);
            orderRepository.save(order);
        }
        // Keep pending attribution until its 24h TTL expires so multi-seller sub-orders (-S1, -S2, -S3)
        // in the same Fastrr checkout all receive the customer's browser UA, IP, and touchpoints.
        try {
            metaCapiService.sendPurchaseEvent(order, saved);
        } catch (Exception ignored) {}
        try {
            if (ga4MeasurementService != null) {
                ga4MeasurementService.sendPurchaseEvent(order, saved);
            }
        } catch (Exception ignored) {}
        return saved;
    }

    @SuppressWarnings("unchecked")
    public AttributionSummary bindLeadAttribution(
            String leadType,
            String leadId,
            String customerId,
            Map<String, Object> rawAttribution,
            HttpServletRequest request) {
        TouchPoint ft = null;
        TouchPoint lt = null;
        if (rawAttribution != null) {
            if (rawAttribution.get("firstTouch") instanceof Map) {
                ft = enrichmentService.parseTouchPoint((Map<String, Object>) rawAttribution.get("firstTouch"));
            }
            if (rawAttribution.get("lastTouch") instanceof Map) {
                lt = enrichmentService.parseTouchPoint((Map<String, Object>) rawAttribution.get("lastTouch"));
            }
        }
        if (lt == null) lt = ft;

        String ip = enrichmentService.extractClientIp(request);
        String ua = enrichmentService.extractUserAgent(request);
        Instant now = Instant.now();
        Instant firstVisitAt = ft != null && ft.getVisitedAt() != null ? ft.getVisitedAt() : now;
        Instant lastVisitAt = lt != null && lt.getVisitedAt() != null ? lt.getVisitedAt() : firstVisitAt;
        int daysToConvert = enrichmentService.computeDaysToConvert(firstVisitAt, now);

        LeadAttribution la = new LeadAttribution();
        la.setLeadType(leadType);
        la.setLeadId(leadId);
        la.setCustomerId(customerId);
        la.setSessionId(rawAttribution != null ? str(rawAttribution.get("sessionId")) : null);
        la.setEventId(rawAttribution != null && str(rawAttribution.get("eventId")) != null
                ? str(rawAttribution.get("eventId"))
                : "lead_" + leadType.toLowerCase() + "_" + leadId);
        la.setFirstTouch(ft);
        la.setLastTouch(lt);
        la.setChannel(lt != null && lt.getChannel() != null ? lt.getChannel() : "Direct");
        if (rawAttribution != null) {
            la.setFbp(str(rawAttribution.get("fbp")));
            la.setFbc(str(rawAttribution.get("fbc")));
            la.setGaClientId(str(rawAttribution.get("gaClientId")));
        }
        la.setIpAddress(ip);
        la.setUserAgent(ua);
        la.setDeviceType(enrichmentService.detectDeviceType(ua));
        la.setBrowser(enrichmentService.detectBrowser(ua));
        la.setInAppBrowser(enrichmentService.detectInAppBrowser(ua));
        la.setFirstVisitAt(firstVisitAt);
        la.setLastVisitAt(lastVisitAt);
        la.setConvertedAt(now);
        la.setDaysToConvert(daysToConvert);
        leadAttributionRepository.save(la);

        return enrichmentService.toSummary(ft, lt, daysToConvert);
    }

    private String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }
}
