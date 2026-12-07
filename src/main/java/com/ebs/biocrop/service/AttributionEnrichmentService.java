package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.AttributionSummary;
import com.ebs.biocrop.entity.TouchPoint;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;

@Service
public class AttributionEnrichmentService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private final ChannelClassificationService classificationService;

    public AttributionEnrichmentService(ChannelClassificationService classificationService) {
        this.classificationService = classificationService;
    }

    public TouchPoint parseTouchPoint(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        TouchPoint tp = new TouchPoint();
        tp.setUtmSource(str(raw.get("utmSource")));
        tp.setUtmMedium(str(raw.get("utmMedium")));
        tp.setUtmCampaign(str(raw.get("utmCampaign")));
        tp.setUtmTerm(str(raw.get("utmTerm")));
        tp.setUtmContent(str(raw.get("utmContent")));
        tp.setUtmId(str(raw.get("utmId")));
        tp.setFbclid(str(raw.get("fbclid")));
        tp.setGclid(str(raw.get("gclid")));
        tp.setGbraid(str(raw.get("gbraid")));
        tp.setWbraid(str(raw.get("wbraid")));
        tp.setSrsltid(str(raw.get("srsltid")));
        tp.setMsclkid(str(raw.get("msclkid")));
        tp.setReferrer(str(raw.get("referrer")));
        tp.setLandingPageUrl(sanitizeLandingUrl(str(raw.get("landingPageUrl"))));
        tp.setVisitedAt(parseInstant(raw.get("visitedAt")));
        tp.setChannel(classificationService.classify(tp));
        return tp;
    }

    public AttributionSummary toSummary(TouchPoint firstTouch, TouchPoint lastTouch, Integer daysToConvert) {
        TouchPoint primary = lastTouch != null ? lastTouch : firstTouch;
        if (primary == null) {
            return null;
        }
        return new AttributionSummary(
                primary.getChannel(),
                firstTouch != null ? firstTouch.getChannel() : primary.getChannel(),
                primary.getUtmSource(),
                primary.getUtmMedium(),
                primary.getUtmCampaign(),
                primary.getUtmId(),
                daysToConvert
        );
    }

    public int computeDaysToConvert(Instant firstVisitAt, Instant convertedAt) {
        if (firstVisitAt == null || convertedAt == null) return 0;
        long days = ChronoUnit.DAYS.between(
                firstVisitAt.atZone(IST_ZONE).toLocalDate(),
                convertedAt.atZone(IST_ZONE).toLocalDate()
        );
        return (int) Math.max(0, days);
    }

    public String extractClientIp(HttpServletRequest request) {
        if (request == null) return null;
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String first = xff.split(",")[0].trim();
            if (!first.isEmpty()) return first;
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) return realIp.trim();
        return request.getRemoteAddr();
    }

    public String extractUserAgent(HttpServletRequest request) {
        if (request == null) return null;
        String ua = request.getHeader("User-Agent");
        return (ua != null && !ua.isBlank()) ? ua : null;
    }

    public String detectDeviceType(String ua) {
        if (ua == null || ua.isBlank()) return "unknown";
        String l = ua.toLowerCase(Locale.ROOT);
        if (l.contains("mobile") || l.contains("android") || l.contains("iphone") || l.contains("ipad")) {
            return "mobile";
        }
        return "desktop";
    }

    public String detectInAppBrowser(String ua) {
        if (ua == null || ua.isBlank()) return "";
        String l = ua.toLowerCase(Locale.ROOT);
        if (l.contains("fb_iab") || l.contains("fbav") || l.contains("fban")) return "Facebook app";
        if (l.contains("instagram")) return "Instagram";
        if (l.contains("whatsapp")) return "WhatsApp";
        return "";
    }

    public String detectBrowser(String ua) {
        if (ua == null || ua.isBlank()) return "unknown";
        String l = ua.toLowerCase(Locale.ROOT);
        String inApp = detectInAppBrowser(ua);
        if (!inApp.isEmpty()) return inApp;
        if (l.contains("edg/")) return "Edge";
        if (l.contains("chrome/") && !l.contains("edg/")) return "Chrome";
        if (l.contains("safari/") && !l.contains("chrome/")) return "Safari";
        if (l.contains("firefox/")) return "Firefox";
        return "Other";
    }

    public String sanitizeLandingUrl(String url) {
        if (url == null || url.isBlank()) return null;
        // Strip accidental PII query parameters (phone, mobile, email, name)
        return url.replaceAll("(?i)([?&])(phone|mobile|email|name|customer_name)=[^&#]*", "$1")
                .replaceAll("\\?&", "?")
                .replaceAll("&&+", "&")
                .replaceAll("[?&]$", "");
    }

    private Instant parseInstant(Object raw) {
        if (raw == null) return null;
        try {
            return Instant.parse(raw.toString().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String str(Object obj) {
        if (obj == null) return null;
        String s = obj.toString().trim();
        return s.isEmpty() ? null : s;
    }
}
