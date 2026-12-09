package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.ChannelClassificationRule;
import com.ebs.biocrop.entity.LeadAttribution;
import com.ebs.biocrop.entity.MarketingSession;
import com.ebs.biocrop.entity.TouchPoint;
import com.ebs.biocrop.repository.ChannelClassificationRuleRepository;
import com.ebs.biocrop.repository.LeadAttributionRepository;
import com.ebs.biocrop.repository.MarketingSessionRepository;
import com.ebs.biocrop.service.RateLimitGuard;
import com.ebs.biocrop.service.AttributionEnrichmentService;
import com.ebs.biocrop.service.IpGeoService;
import com.ebs.biocrop.websocket.WebSocketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/tracking")
@Tag(name = "Marketing Tracking", description = "Public first-party visit and click attribution endpoints")
public class TrackingController {

    private final MarketingSessionRepository sessionRepository;
    private final LeadAttributionRepository leadAttributionRepository;
    private final ChannelClassificationRuleRepository ruleRepository;
    private final AttributionEnrichmentService enrichmentService;
    private final RateLimitGuard rateLimitGuard;
    private final WebSocketService webSocketService;
    private final IpGeoService ipGeoService;

    public TrackingController(
            MarketingSessionRepository sessionRepository,
            LeadAttributionRepository leadAttributionRepository,
            ChannelClassificationRuleRepository ruleRepository,
            AttributionEnrichmentService enrichmentService,
            RateLimitGuard rateLimitGuard,
            WebSocketService webSocketService,
            IpGeoService ipGeoService) {
        this.sessionRepository = sessionRepository;
        this.leadAttributionRepository = leadAttributionRepository;
        this.ruleRepository = ruleRepository;
        this.enrichmentService = enrichmentService;
        this.rateLimitGuard = rateLimitGuard;
        this.webSocketService = webSocketService;
        this.ipGeoService = ipGeoService;
    }

    @GetMapping("/config")
    @Operation(summary = "Get active channel classification rules and cookie lifetimes")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getConfig(HttpServletRequest request) {
        String ip = enrichmentService.extractClientIp(request);
        rateLimitGuard.enforce("tracking-config", ip != null ? ip : "unknown", 60, Duration.ofMinutes(1));

        List<ChannelClassificationRule> rules = ruleRepository.findAllByOrderByPriorityAsc();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("firstTouchCookieDays", 90);
        data.put("lastTouchCookieDays", 30);
        data.put("rules", rules);
        return ResponseEntity.ok(ApiResponse.ok("Tracking config loaded", data));
    }

    @PostMapping("/visit")
    @Operation(summary = "Log an eligible landing session for visitor and conversion-rate tracking")
    @SuppressWarnings("unchecked")
    public ResponseEntity<ApiResponse<Map<String, Object>>> logVisit(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        String ip = enrichmentService.extractClientIp(request);
        rateLimitGuard.enforce("tracking-visit", ip != null ? ip : "unknown", 30, Duration.ofMinutes(1));

        String sessionId = body.get("sessionId") != null ? body.get("sessionId").toString().trim() : "";
        if (sessionId.isEmpty()) {
            return ResponseEntity.ok(ApiResponse.ok("Ignored empty session", Map.of()));
        }
        Instant now = Instant.now();
        String currentPage = extractCurrentPage(body);
        var existingOpt = sessionRepository.findBySessionId(sessionId);
        if (existingOpt.isPresent()) {
            MarketingSession existing = existingOpt.get();
            existing.setLastSeenAt(now);
            if (currentPage != null) existing.setCurrentPage(currentPage);
            if (existing.getCity() == null && existing.getCountry() == null) {
                var geo = ipGeoService.resolveLocation(request, ip);
                if (geo != null) {
                    existing.setCity(geo.city());
                    existing.setRegion(geo.region());
                    existing.setCountry(geo.country());
                }
            }
            sessionRepository.save(existing);
            broadcastLiveVisitors();
            return ResponseEntity.ok(ApiResponse.ok("Session already logged", Map.of("sessionId", sessionId)));
        }

        MarketingSession session = buildSession(sessionId, body, request, now);
        if (currentPage != null) session.setCurrentPage(currentPage);
        var geo = ipGeoService.resolveLocation(request, ip);
        if (geo != null) {
            session.setCity(geo.city());
            session.setRegion(geo.region());
            session.setCountry(geo.country());
        }
        sessionRepository.save(session);
        broadcastLiveVisitors();
        return ResponseEntity.ok(ApiResponse.ok("Visit logged", Map.of("sessionId", sessionId, "channel", session.getChannel())));
    }

    @PostMapping("/heartbeat")
    @Operation(summary = "Refresh active visitor last-seen timestamp for live user count")
    public ResponseEntity<ApiResponse<Map<String, Object>>> heartbeat(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        String ip = enrichmentService.extractClientIp(request);
        rateLimitGuard.enforce("tracking-heartbeat", ip != null ? ip : "unknown", 300, Duration.ofMinutes(1));

        String sessionId = body.get("sessionId") != null ? body.get("sessionId").toString().trim() : "";
        if (sessionId.isEmpty()) {
            return ResponseEntity.ok(ApiResponse.ok("Ignored empty session", Map.of()));
        }

        Instant now = Instant.now();
        String currentPage = extractCurrentPage(body);
        MarketingSession session = sessionRepository.findBySessionId(sessionId)
                .orElseGet(() -> buildSession(sessionId, body, request, now));
        session.setLastSeenAt(now);
        if (currentPage != null) session.setCurrentPage(currentPage);
        if (session.getCity() == null && session.getCountry() == null) {
            var geo = ipGeoService.resolveLocation(request, ip);
            if (geo != null) {
                session.setCity(geo.city());
                session.setRegion(geo.region());
                session.setCountry(geo.country());
            }
        }
        sessionRepository.save(session);
        broadcastLiveVisitors();
        return ResponseEntity.ok(ApiResponse.ok("Heartbeat recorded", Map.of("sessionId", sessionId)));
    }

    @PostMapping("/leave")
    @Operation(summary = "Mark visitor session as inactive when tab closes")
    public ResponseEntity<ApiResponse<Map<String, Object>>> leave(
            @RequestBody(required = false) String rawBody,
            HttpServletRequest request) {
        String ip = enrichmentService.extractClientIp(request);
        rateLimitGuard.enforce("tracking-leave", ip != null ? ip : "unknown", 300, Duration.ofMinutes(1));

        String sessionId = extractSessionId(rawBody);
        if (sessionId.isEmpty()) {
            return ResponseEntity.ok(ApiResponse.ok("Ignored empty session", Map.of()));
        }
        sessionRepository.findBySessionId(sessionId).ifPresent(session -> {
            session.setLastSeenAt(Instant.now().minus(10, ChronoUnit.MINUTES));
            sessionRepository.save(session);
        });
        broadcastLiveVisitors();
        return ResponseEntity.ok(ApiResponse.ok("Leave recorded", Map.of("sessionId", sessionId)));
    }

    private void broadcastLiveVisitors() {
        try {
            long liveVisitors = sessionRepository.countByLastSeenAtAfter(Instant.now().minusSeconds(90));
            webSocketService.sendToRole("ROLE_ADMIN", "analytics:live_visitors", Map.of(
                    "liveVisitors", liveVisitors,
                    "windowSeconds", 90
            ));
        } catch (Exception ignored) {}
    }

    private String extractSessionId(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) return "";
        String trimmed = rawBody.trim();
        if (trimmed.startsWith("{")) {
            try {
                var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(trimmed);
                if (node.has("sessionId")) {
                    return node.get("sessionId").asText("").trim();
                }
            } catch (Exception ignored) {}
        }
        return trimmed.length() <= 128 ? trimmed : "";
    }

    private String extractCurrentPage(Map<String, Object> body) {
        Object raw = body != null ? body.get("currentPage") : null;
        if (raw == null) return null;
        String page = raw.toString().trim();
        if (page.isEmpty()) return null;
        return page.length() > 300 ? page.substring(0, 300) : page;
    }

    @SuppressWarnings("unchecked")
    private MarketingSession buildSession(
            String sessionId,
            Map<String, Object> body,
            HttpServletRequest request,
            Instant now) {
        Map<String, Object> rawLast = body.get("lastTouch") instanceof Map
                ? (Map<String, Object>) body.get("lastTouch")
                : body;
        TouchPoint tp = enrichmentService.parseTouchPoint(rawLast);
        String ua = enrichmentService.extractUserAgent(request);

        MarketingSession session = new MarketingSession();
        session.setSessionId(sessionId);
        session.setChannel(tp != null && tp.getChannel() != null ? tp.getChannel() : "Direct");
        if (tp != null) {
            session.setUtmSource(tp.getUtmSource());
            session.setUtmMedium(tp.getUtmMedium());
            session.setUtmCampaign(tp.getUtmCampaign());
            session.setUtmId(tp.getUtmId());
            session.setLandingPageUrl(tp.getLandingPageUrl());
            session.setReferrer(tp.getReferrer());
        }
        session.setDeviceType(enrichmentService.detectDeviceType(ua));
        session.setInAppBrowser(enrichmentService.detectInAppBrowser(ua));
        session.setVisitedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(now.plus(180, ChronoUnit.DAYS));
        return session;
    }

    @PostMapping("/click")
    @Operation(summary = "Log a WhatsApp or Call click with first/last touch attribution")
    @SuppressWarnings("unchecked")
    public ResponseEntity<ApiResponse<Map<String, Object>>> logClick(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        String ip = enrichmentService.extractClientIp(request);
        rateLimitGuard.enforce("tracking-click", ip != null ? ip : "unknown", 30, Duration.ofMinutes(1));

        String clickType = body.get("clickType") != null ? body.get("clickType").toString().trim().toUpperCase() : "WHATSAPP";
        String leadType = "CALL".equals(clickType) ? "CALL_CLICK" : "WHATSAPP_CLICK";
        String target = body.get("target") != null ? body.get("target").toString().trim() : "";

        Map<String, Object> rawFirst = body.get("firstTouch") instanceof Map ? (Map<String, Object>) body.get("firstTouch") : null;
        Map<String, Object> rawLast = body.get("lastTouch") instanceof Map ? (Map<String, Object>) body.get("lastTouch") : null;

        TouchPoint ft = enrichmentService.parseTouchPoint(rawFirst);
        TouchPoint lt = enrichmentService.parseTouchPoint(rawLast);
        if (lt == null) lt = ft;

        String ua = enrichmentService.extractUserAgent(request);
        Instant now = Instant.now();

        LeadAttribution la = new LeadAttribution();
        la.setLeadType(leadType);
        la.setTarget(target);
        la.setSessionId(body.get("sessionId") != null ? body.get("sessionId").toString() : null);
        la.setFirstTouch(ft);
        la.setLastTouch(lt);
        la.setChannel(lt != null && lt.getChannel() != null ? lt.getChannel() : "Direct");
        la.setFbp(body.get("fbp") != null ? body.get("fbp").toString() : null);
        la.setFbc(body.get("fbc") != null ? body.get("fbc").toString() : null);
        la.setGaClientId(body.get("gaClientId") != null ? body.get("gaClientId").toString() : null);
        la.setIpAddress(ip);
        la.setUserAgent(ua);
        la.setDeviceType(enrichmentService.detectDeviceType(ua));
        la.setBrowser(enrichmentService.detectBrowser(ua));
        la.setInAppBrowser(enrichmentService.detectInAppBrowser(ua));
        la.setFirstVisitAt(ft != null && ft.getVisitedAt() != null ? ft.getVisitedAt() : now);
        la.setLastVisitAt(lt != null && lt.getVisitedAt() != null ? lt.getVisitedAt() : now);
        la.setConvertedAt(now);
        la.setDaysToConvert(enrichmentService.computeDaysToConvert(la.getFirstVisitAt(), now));

        leadAttributionRepository.save(la);
        return ResponseEntity.ok(ApiResponse.ok("Click logged", Map.of("leadType", leadType, "channel", la.getChannel())));
    }
}
