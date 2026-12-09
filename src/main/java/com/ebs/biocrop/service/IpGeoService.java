package com.ebs.biocrop.service;

import com.ebs.biocrop.repository.MarketingSessionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
                .connectTimeout(Duration.ofMillis(1500))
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
     * Resolves location from headers, in-memory IP cache, or quick IP lookup (1.5s timeout).
     */
    public GeoLocation resolveLocation(HttpServletRequest request, String ip) {
        GeoLocation fromHdr = fromHeaders(request);
        if (fromHdr != null && fromHdr.city() != null) {
            return fromHdr;
        }
        if (isPrivateOrEmptyIp(ip)) return fromHdr;

        GeoLocation cached = cache.get(ip);
        if (cached != null) return cached;

        GeoLocation lookedUp = lookupIp(ip);
        if (lookedUp != null) {
            if (cache.size() > 10000) cache.clear();
            cache.put(ip, lookedUp);
            return lookedUp;
        }
        return fromHdr;
    }

    public void enrichSessionAsync(String sessionId, String ip, MarketingSessionRepository repo) {
        if (sessionId == null || sessionId.isBlank() || isPrivateOrEmptyIp(ip)) return;
        GeoLocation cached = cache.get(ip);
        if (cached != null) {
            applyToSession(sessionId, cached, repo);
            return;
        }
        CompletableFuture.runAsync(() -> {
            GeoLocation geo = lookupIp(ip);
            if (geo != null) {
                if (cache.size() > 10000) cache.clear();
                cache.put(ip, geo);
                applyToSession(sessionId, geo, repo);
            }
        });
    }

    private GeoLocation lookupIp(String ip) {
        try {
            String url = "https://ipwho.is/" + URLEncoder.encode(ip, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(1500))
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
                }
            }
        } catch (Exception ex) {
            log.debug("[IP-GEO] ipwho.is lookup failed for {}: {}", ip, ex.getMessage());
        }

        try {
            String url = "http://ip-api.com/json/" + URLEncoder.encode(ip, StandardCharsets.UTF_8)
                    + "?fields=status,country,regionName,city";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(1500))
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
                }
            }
        } catch (Exception ex) {
            log.debug("[IP-GEO] ip-api.com fallback failed for {}: {}", ip, ex.getMessage());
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

    private static boolean isPrivateOrEmptyIp(String ip) {
        if (ip == null || ip.isBlank()) return true;
        String t = ip.trim();
        return t.equals("127.0.0.1") || t.equals("::1") || t.startsWith("10.")
                || t.startsWith("192.168.") || t.equalsIgnoreCase("unknown");
    }
}
