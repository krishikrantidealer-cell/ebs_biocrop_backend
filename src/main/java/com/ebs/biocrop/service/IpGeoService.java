package com.ebs.biocrop.service;

import com.ebs.biocrop.repository.MarketingSessionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight cached IP geolocation enrichment for live website visitor sessions.
 * Caches IP -> (city, region, country) in memory so repeated visits/heartbeats add 0ms overhead.
 */
@Service
public class IpGeoService {

    private static final Logger log = LoggerFactory.getLogger(IpGeoService.class);

    public record GeoLocation(String city, String region, String country) {
        public String formatDisplay() {
            StringBuilder sb = new StringBuilder();
            if (city != null && !city.isBlank()) sb.append(city);
            if (region != null && !region.isBlank()) {
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(region);
            }
            if (sb.isEmpty() && country != null && !country.isBlank()) {
                sb.append(country);
            }
            return sb.isEmpty() ? "Unknown" : sb.toString();
        }
    }

    private final Map<String, GeoLocation> cache = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public IpGeoService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public GeoLocation fromHeaders(HttpServletRequest request) {
        if (request == null) return null;
        String city = trimHeader(request.getHeader("X-Appengine-City"));
        String region = trimHeader(request.getHeader("X-Appengine-Region"));
        String country = trimHeader(request.getHeader("X-Appengine-Country"));
        if (city != null || region != null || country != null) {
            return new GeoLocation(city, region, country);
        }
        return null;
    }

    /**
     * Resolves location from headers, in-memory IP cache, or quick IP lookup.
     */
    public GeoLocation resolveLocation(HttpServletRequest request, String ip) {
        GeoLocation fromHdr = fromHeaders(request);
        if (fromHdr != null && fromHdr.city() != null) {
            return fromHdr;
        }
        String cleanIp = normalizeIp(ip);
        if (!isValidPublicIp(cleanIp)) {
            log.warn("[IP-GEO] Skipping non-public or invalid ip='{}' (normalized='{}')", ip, cleanIp);
            return fromHdr;
        }

        GeoLocation cached = cache.get(cleanIp);
        if (cached != null) return cached;

        GeoLocation lookedUp = lookupIp(cleanIp);
        if (lookedUp != null) {
            if (cache.size() > 10000) cache.clear();
            cache.put(cleanIp, lookedUp);
            return lookedUp;
        }
        return fromHdr;
    }

    public void enrichSessionAsync(String sessionId, String ip, MarketingSessionRepository repo) {
        String cleanIp = normalizeIp(ip);
        if (sessionId == null || sessionId.isBlank() || !isValidPublicIp(cleanIp)) return;
        GeoLocation cached = cache.get(cleanIp);
        if (cached != null) {
            applyToSession(sessionId, cached, repo);
            return;
        }
        CompletableFuture.runAsync(() -> {
            GeoLocation geo = lookupIp(cleanIp);
            if (geo != null) {
                if (cache.size() > 10000) cache.clear();
                cache.put(cleanIp, geo);
                applyToSession(sessionId, geo, repo);
            }
        });
    }

    private GeoLocation lookupIp(String ip) {
        // 1. ip-api.com
        try {
            String url = "http://ip-api.com/json/" + ip + "?fields=status,message,country,regionName,city";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonNode root = objectMapper.readTree(resp.body());
                if ("success".equalsIgnoreCase(root.path("status").asText(""))) {
                    String city = trimHeader(root.path("city").asText(null));
                    String region = trimHeader(root.path("regionName").asText(null));
                    String country = trimHeader(root.path("country").asText(null));
                    if (city != null || region != null || country != null) {
                        return new GeoLocation(city, region, country);
                    }
                } else {
                    log.warn("[IP-GEO] ip-api.com status={} msg={} for {}",
                            root.path("status").asText(), root.path("message").asText(), ip);
                }
            } else {
                log.warn("[IP-GEO] ip-api.com HTTP {} for {}", resp.statusCode(), ip);
            }
        } catch (Exception ex) {
            log.warn("[IP-GEO] ip-api.com failed for {}: {}", ip, ex.getMessage());
        }

        // 2. ipwho.is fallback
        try {
            String url = "https://ipwho.is/" + ip;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonNode root = objectMapper.readTree(resp.body());
                if (root.path("success").asBoolean(true)) {
                    String city = trimHeader(root.path("city").asText(null));
                    String region = trimHeader(root.path("region").asText(null));
                    String country = trimHeader(root.path("country").asText(null));
                    if (city != null || region != null || country != null) {
                        return new GeoLocation(city, region, country);
                    }
                } else {
                    log.warn("[IP-GEO] ipwho.is success=false msg={} for {}",
                            root.path("message").asText(), ip);
                }
            } else {
                log.warn("[IP-GEO] ipwho.is HTTP {} for {}", resp.statusCode(), ip);
            }
        } catch (Exception ex) {
            log.warn("[IP-GEO] ipwho.is failed for {}: {}", ip, ex.getMessage());
        }

        // 3. ipinfo.io fallback
        try {
            String url = "https://ipinfo.io/" + ip + "/json";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonNode root = objectMapper.readTree(resp.body());
                String city = trimHeader(root.path("city").asText(null));
                String region = trimHeader(root.path("region").asText(null));
                String country = trimHeader(root.path("country").asText(null));
                if (city != null || region != null || country != null) {
                    return new GeoLocation(city, region, country);
                }
            } else {
                log.warn("[IP-GEO] ipinfo.io HTTP {} for {}", resp.statusCode(), ip);
            }
        } catch (Exception ex) {
            log.warn("[IP-GEO] ipinfo.io failed for {}: {}", ip, ex.getMessage());
        }

        return null;
    }

    private void applyToSession(String sessionId, GeoLocation geo, MarketingSessionRepository repo) {
        repo.findBySessionId(sessionId).ifPresent(s -> {
            s.setCity(geo.city());
            s.setRegion(geo.region());
            s.setCountry(geo.country());
            repo.save(s);
        });
    }

    private static String trimHeader(String value) {
        if (value == null) return null;
        String t = value.trim();
        return t.isEmpty() || "?".equals(t) || "null".equalsIgnoreCase(t) ? null : t;
    }

    private static String normalizeIp(String ip) {
        if (ip == null) return "";
        String t = ip.trim();
        if (t.startsWith("[") && t.contains("]")) {
            t = t.substring(1, t.indexOf(']'));
        }
        int pct = t.indexOf('%');
        if (pct > 0) {
            t = t.substring(0, pct);
        }
        return t.trim();
    }

    private static boolean isValidPublicIp(String ip) {
        if (ip == null || ip.isBlank()) return false;
        if (!ip.matches("[0-9a-fA-F.:]+")) return false;
        return !ip.equals("127.0.0.1") && !ip.equals("::1") && !ip.startsWith("10.")
                && !ip.startsWith("192.168.") && !ip.equalsIgnoreCase("unknown");
    }
}
