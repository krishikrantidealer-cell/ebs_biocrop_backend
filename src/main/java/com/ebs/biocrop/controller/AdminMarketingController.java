package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.ChannelClassificationRule;
import com.ebs.biocrop.entity.ConversionDeliveryLog;
import com.ebs.biocrop.entity.MarketingAuditLog;
import com.ebs.biocrop.repository.ChannelClassificationRuleRepository;
import com.ebs.biocrop.repository.ConversionDeliveryLogRepository;
import com.ebs.biocrop.repository.MarketingAuditLogRepository;
import com.ebs.biocrop.repository.MarketingSessionRepository;
import com.ebs.biocrop.security.user.CustomUserDetails;
import com.ebs.biocrop.service.AttributionEnrichmentService;
import com.ebs.biocrop.service.Ga4MeasurementService;
import com.ebs.biocrop.service.MarketingAnalyticsService;
import com.ebs.biocrop.service.MarketingExportService;
import com.ebs.biocrop.service.MetaCapiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/marketing")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Marketing Intelligence", description = "Attribution analytics, drill-down, rules, and CSV exports")
public class AdminMarketingController {

    private final MarketingAnalyticsService analyticsService;
    private final MarketingExportService exportService;
    private final ChannelClassificationRuleRepository ruleRepository;
    private final MarketingAuditLogRepository auditLogRepository;
    private final MarketingSessionRepository sessionRepository;
    private final ConversionDeliveryLogRepository deliveryLogRepository;
    private final MetaCapiService metaCapiService;
    private final Ga4MeasurementService ga4MeasurementService;

    public AdminMarketingController(
            MarketingAnalyticsService analyticsService,
            MarketingExportService exportService,
            ChannelClassificationRuleRepository ruleRepository,
            MarketingAuditLogRepository auditLogRepository,
            MarketingSessionRepository sessionRepository,
            ConversionDeliveryLogRepository deliveryLogRepository,
            MetaCapiService metaCapiService,
            Ga4MeasurementService ga4MeasurementService) {
        this.analyticsService = analyticsService;
        this.exportService = exportService;
        this.ruleRepository = ruleRepository;
        this.auditLogRepository = auditLogRepository;
        this.sessionRepository = sessionRepository;
        this.deliveryLogRepository = deliveryLogRepository;
        this.metaCapiService = metaCapiService;
        this.ga4MeasurementService = ga4MeasurementService;
    }

    @GetMapping("/live-visitors")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get live website visitor count and real-time breakdown (last 90 seconds)")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getLiveVisitors() {
        Instant cutoff = Instant.now().minusSeconds(90);
        var active = sessionRepository.findByLastSeenAtAfterOrderByLastSeenAtDesc(cutoff);

        Map<String, Long> channelCounts = new java.util.LinkedHashMap<>();
        Map<String, Long> deviceCounts = new java.util.LinkedHashMap<>();
        Map<String, Long> pageCounts = new java.util.LinkedHashMap<>();
        Map<String, Long> locationCounts = new java.util.LinkedHashMap<>();
        List<Map<String, Object>> sessions = new java.util.ArrayList<>();

        for (var s : active) {
            String ch = (s.getChannel() != null && !s.getChannel().isBlank()) ? s.getChannel() : "Direct";
            String dev = (s.getDeviceType() != null && !s.getDeviceType().isBlank()) ? s.getDeviceType() : "Unknown";
            String rawPage = (s.getCurrentPage() != null && !s.getCurrentPage().isBlank())
                    ? s.getCurrentPage()
                    : (s.getLandingPageUrl() != null && !s.getLandingPageUrl().isBlank() ? s.getLandingPageUrl() : "/");
            String page = rawPage.replace("/#/", "/");
            String loc = new com.ebs.biocrop.service.IpGeoService.GeoLocation(
                    s.getCity(), s.getRegion(), s.getCountry()).formatDisplay();

            channelCounts.merge(ch, 1L, Long::sum);
            deviceCounts.merge(dev, 1L, Long::sum);
            pageCounts.merge(page, 1L, Long::sum);
            locationCounts.merge(loc, 1L, Long::sum);

            if (sessions.size() < 50) {
                Map<String, Object> item = new java.util.LinkedHashMap<>();
                item.put("sessionId", s.getSessionId());
                item.put("channel", ch);
                item.put("deviceType", dev);
                item.put("inAppBrowser", s.getInAppBrowser() != null ? s.getInAppBrowser() : "");
                item.put("currentPage", page);
                item.put("location", loc);
                item.put("city", s.getCity() != null ? s.getCity() : "");
                item.put("region", s.getRegion() != null ? s.getRegion() : "");
                item.put("country", s.getCountry() != null ? s.getCountry() : "");
                item.put("utmCampaign", s.getUtmCampaign() != null ? s.getUtmCampaign() : "");
                item.put("lastSeenAt", s.getLastSeenAt() != null ? s.getLastSeenAt().toString() : "");
                sessions.add(item);
            }
        }

        List<Map<String, Object>> byChannel = channelCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> Map.<String, Object>of("channel", e.getKey(), "count", e.getValue()))
                .toList();
        List<Map<String, Object>> byDevice = deviceCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> Map.<String, Object>of("deviceType", e.getKey(), "count", e.getValue()))
                .toList();
        List<Map<String, Object>> byLocation = locationCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10)
                .map(e -> Map.<String, Object>of("location", e.getKey(), "count", e.getValue()))
                .toList();
        List<Map<String, Object>> topPages = pageCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10)
                .map(e -> Map.<String, Object>of("page", e.getKey(), "count", e.getValue()))
                .toList();

        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("liveVisitors", active.size());
        payload.put("windowSeconds", 90);
        payload.put("byChannel", byChannel);
        payload.put("byDevice", byDevice);
        payload.put("byLocation", byLocation);
        payload.put("topPages", topPages);
        payload.put("sessions", sessions);
        return ResponseEntity.ok(ApiResponse.ok("Live visitors loaded", payload));
    }

    @GetMapping("/overview")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get marketing overview KPIs with previous-period comparison")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getOverview(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String orderStatus,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(required = false) String deviceType,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String pincode) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Marketing overview loaded",
                analyticsService.getOverview(fromDate, toDate, channel, orderStatus, paymentStatus, deviceType, state, pincode)));
    }

    @GetMapping("/trends")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get daily order/revenue trends, funnel, and first-vs-last touch comparison")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getTrends(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String orderStatus,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(required = false) String deviceType,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String pincode) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Marketing trends loaded",
                analyticsService.getDailyTrends(fromDate, toDate, channel, orderStatus, paymentStatus, deviceType, state, pincode)));
    }

    @GetMapping("/channels")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get performance breakdown across all 13 marketing channels")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getChannels(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Channel performance loaded", analyticsService.getChannelPerformance(fromDate, toDate)));
    }

    @GetMapping("/campaigns")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get campaign intelligence grouped by campaign/source/medium/utm_id")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getCampaigns(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String q) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Campaigns loaded", analyticsService.getCampaignPerformance(fromDate, toDate, channel, q)));
    }

    @GetMapping("/landing-pages")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Get landing page performance intelligence")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getLandingPages(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Landing pages loaded", analyticsService.getLandingPages(fromDate, toDate, channel)));
    }

    @GetMapping("/orders")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'MARKETING_VIEW', 'ORDERS_VIEW')")
    @Operation(summary = "List orders with marketing attribution summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAttributedOrders(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String campaign,
            @RequestParam(required = false) String orderStatus,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(required = false) String deviceType,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String pincode,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Attributed orders loaded",
                analyticsService.getAttributedOrders(
                        fromDate, toDate, channel, campaign,
                        orderStatus, paymentStatus, deviceType, state, pincode,
                        q, page, size)));
    }

    @GetMapping("/orders/{orderId}/attribution")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'MARKETING_VIEW', 'ORDERS_VIEW')")
    @Operation(summary = "Get full First-Touch & Last-Touch attribution for an order")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getOrderAttribution(
            @PathVariable String orderId,
            Authentication authentication) {
        boolean isAdmin = hasAdminRole(authentication);
        return ResponseEntity.ok(ApiResponse.ok("Order attribution loaded",
                analyticsService.getOrderAttribution(orderId, isAdmin)));
    }

    @GetMapping("/leads/{leadType}/{leadId}/attribution")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'MARKETING_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "Get full First-Touch & Last-Touch attribution for a lead or enquiry")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getLeadAttribution(
            @PathVariable String leadType,
            @PathVariable String leadId,
            Authentication authentication) {
        boolean isAdmin = hasAdminRole(authentication);
        return ResponseEntity.ok(ApiResponse.ok("Lead attribution loaded",
                analyticsService.getLeadAttribution(leadType, leadId, isAdmin)));
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_EXPORT')")
    @Operation(summary = "Download attributed orders CSV report")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String campaign,
            Authentication authentication,
            @AuthenticationPrincipal CustomUserDetails actor) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        boolean isAdmin = hasAdminRole(authentication);

        String csv = exportService.exportOrdersCsv(fromDate, toDate, channel, campaign, isAdmin);
        if (actor != null) {
            auditLogRepository.save(new MarketingAuditLog(
                    actor.getId(),
                    isAdmin ? "ROLE_ADMIN" : "ROLE_MARKETING",
                    "EXPORT_CSV",
                    "from=" + fromDate + ",to=" + toDate + ",channel=" + channel));
        }

        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"ebs-marketing-orders-" + fromDate + "-to-" + toDate + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(bytes);
    }

    @GetMapping(value = "/export/channels.csv", produces = "text/csv")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_EXPORT')")
    @Operation(summary = "Download channel performance CSV report")
    public ResponseEntity<byte[]> exportChannelsCsv(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        String csv = exportService.exportChannelsCsv(fromDate, toDate);
        String filename = "ebs-marketing-channels-" + fromDate + "-to-" + toDate + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping(value = "/export/campaigns.csv", produces = "text/csv")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_EXPORT')")
    @Operation(summary = "Download campaign performance CSV report")
    public ResponseEntity<byte[]> exportCampaignsCsv(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String q) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        String csv = exportService.exportCampaignsCsv(fromDate, toDate, channel, q);
        String filename = "ebs-marketing-campaigns-" + fromDate + "-to-" + toDate + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/rules")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "List ordered channel classification rules")
    public ResponseEntity<ApiResponse<List<ChannelClassificationRule>>> getRules() {
        return ResponseEntity.ok(ApiResponse.ok("Rules loaded", ruleRepository.findAllByOrderByPriorityAsc()));
    }

    @GetMapping("/deliveries")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "List outgoing conversion delivery logs (Meta CAPI / GA4 MP) and health summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getDeliveries(
            @RequestParam(required = false) String target,
            @RequestParam(required = false) String status) {
        List<ConversionDeliveryLog> recent = deliveryLogRepository.findTop100ByOrderByCreatedAtDesc();

        long sent = 0, failed = 0, skipped = 0, pendingRetry = 0, deadLetter = 0;
        Instant lastSentAt = null;
        List<Map<String, Object>> items = new java.util.ArrayList<>();

        for (ConversionDeliveryLog d : recent) {
            if ("SENT".equalsIgnoreCase(d.getStatus())) {
                sent++;
                if (d.getSentAt() != null && (lastSentAt == null || d.getSentAt().isAfter(lastSentAt))) {
                    lastSentAt = d.getSentAt();
                }
            } else if ("FAILED".equalsIgnoreCase(d.getStatus())) {
                failed++;
                if (d.getAttempts() < 5) pendingRetry++;
                else deadLetter++;
            } else if ("SKIPPED".equalsIgnoreCase(d.getStatus())) {
                skipped++;
            }

            if (target != null && !target.isBlank() && !target.equalsIgnoreCase(d.getTarget())) continue;
            if (status != null && !status.isBlank() && !status.equalsIgnoreCase(d.getStatus())) continue;
            items.add(toDeliveryDto(d));
        }

        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("total", recent.size());
        summary.put("sent", sent);
        summary.put("failed", failed);
        summary.put("skipped", skipped);
        summary.put("pendingRetry", pendingRetry);
        summary.put("deadLetter", deadLetter);
        summary.put("lastSentAt", lastSentAt != null ? lastSentAt.toString() : null);

        return ResponseEntity.ok(ApiResponse.ok("Delivery logs loaded", Map.of(
                "summary", summary,
                "items", items
        )));
    }

    @PostMapping("/deliveries/{id}/retry")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "Manually retry a failed or skipped Meta CAPI / GA4 conversion delivery")
    public ResponseEntity<ApiResponse<Map<String, Object>>> retryDelivery(
            @PathVariable String id,
            Authentication authentication,
            @AuthenticationPrincipal CustomUserDetails actor) {
        ConversionDeliveryLog existing = deliveryLogRepository.findById(id)
                .orElseThrow(() -> new com.ebs.biocrop.exception.AppException(
                        "Delivery log not found", org.springframework.http.HttpStatus.NOT_FOUND));

        ConversionDeliveryLog updated;
        if ("GA4_MP".equalsIgnoreCase(existing.getTarget())) {
            updated = ga4MeasurementService.retryById(id);
        } else {
            updated = metaCapiService.retryById(id);
        }

        if (actor != null) {
            boolean isAdmin = hasAdminRole(authentication);
            auditLogRepository.save(new MarketingAuditLog(
                    actor.getId(),
                    isAdmin ? "ROLE_ADMIN" : "ROLE_MARKETING",
                    "RETRY_DELIVERY",
                    "id=" + id + ",target=" + updated.getTarget() + ",status=" + updated.getStatus()));
        }

        return ResponseEntity.ok(ApiResponse.ok("Delivery retried", toDeliveryDto(updated)));
    }

    private Map<String, Object> toDeliveryDto(ConversionDeliveryLog d) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("target", d.getTarget());
        m.put("eventName", d.getEventName());
        m.put("eventId", d.getEventId());
        m.put("entityType", d.getEntityType());
        m.put("entityId", d.getEntityId());
        m.put("status", d.getStatus());
        m.put("attempts", d.getAttempts());
        m.put("lastHttpStatus", d.getLastHttpStatus());
        m.put("lastError", d.getLastError());
        m.put("nextRetryAt", d.getNextRetryAt() != null ? d.getNextRetryAt().toString() : null);
        m.put("sentAt", d.getSentAt() != null ? d.getSentAt().toString() : null);
        m.put("createdAt", d.getCreatedAt() != null ? d.getCreatedAt().toString() : null);
        m.put("canRetry", !"SENT".equalsIgnoreCase(d.getStatus())
                && d.getPayloadJson() != null && !d.getPayloadJson().isBlank());
        return m;
    }

    private static boolean hasAdminRole(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private static LocalDate parseDate(String raw, LocalDate fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
