package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.ChannelClassificationRule;
import com.ebs.biocrop.entity.MarketingAuditLog;
import com.ebs.biocrop.repository.ChannelClassificationRuleRepository;
import com.ebs.biocrop.repository.MarketingAuditLogRepository;
import com.ebs.biocrop.repository.MarketingSessionRepository;
import com.ebs.biocrop.security.user.CustomUserDetails;
import com.ebs.biocrop.service.AttributionEnrichmentService;
import com.ebs.biocrop.service.MarketingAnalyticsService;
import com.ebs.biocrop.service.MarketingExportService;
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

    public AdminMarketingController(
            MarketingAnalyticsService analyticsService,
            MarketingExportService exportService,
            ChannelClassificationRuleRepository ruleRepository,
            MarketingAuditLogRepository auditLogRepository,
            MarketingSessionRepository sessionRepository) {
        this.analyticsService = analyticsService;
        this.exportService = exportService;
        this.ruleRepository = ruleRepository;
        this.auditLogRepository = auditLogRepository;
        this.sessionRepository = sessionRepository;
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
            @RequestParam(required = false) String to) {
        LocalDate toDate = parseDate(to, LocalDate.now(AttributionEnrichmentService.IST_ZONE));
        LocalDate fromDate = parseDate(from, toDate.minusDays(29));
        return ResponseEntity.ok(ApiResponse.ok("Marketing overview loaded", analyticsService.getOverview(fromDate, toDate)));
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

    @GetMapping("/rules")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.has(authentication, 'MARKETING_VIEW')")
    @Operation(summary = "List ordered channel classification rules")
    public ResponseEntity<ApiResponse<List<ChannelClassificationRule>>> getRules() {
        return ResponseEntity.ok(ApiResponse.ok("Rules loaded", ruleRepository.findAllByOrderByPriorityAsc()));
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
