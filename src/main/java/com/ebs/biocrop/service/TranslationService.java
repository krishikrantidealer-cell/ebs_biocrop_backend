package com.ebs.biocrop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

@Service
public class TranslationService {
    private static final Logger log = LoggerFactory.getLogger(TranslationService.class);
    private static final Set<String> SUPPORTED_LANGS = Set.of("hi", "mr", "pa", "gu", "te", "ta");
    private static final int MAX_BATCH_SIZE = 40;
    private static final int MAX_MEMORY_CACHE = 25_000;

    private final RedisJsonCache redisCache;
    private final ObjectMapper objectMapper;
    private final com.fasterxml.jackson.databind.JavaType stringJavaType;
    private final String googleApiKey;
    private final HttpClient httpClient;
    private final ConcurrentHashMap<String, String> memoryCache = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(8);

    public TranslationService(
            RedisJsonCache redisCache,
            ObjectMapper objectMapper,
            @Value("${app.translate.google-api-key:}") String googleApiKey) {
        this.redisCache = redisCache;
        this.objectMapper = objectMapper;
        this.stringJavaType = objectMapper.getTypeFactory().constructType(String.class);
        this.googleApiKey = googleApiKey != null ? googleApiKey.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public Map<String, String> translateBatch(String targetLang, List<String> texts) {
        Map<String, String> result = new LinkedHashMap<>();
        if (texts == null || texts.isEmpty()) return result;

        String lang = targetLang == null ? "en" : targetLang.trim().toLowerCase(Locale.ROOT);
        if ("en".equals(lang) || !SUPPORTED_LANGS.contains(lang)) {
            for (String t : texts) {
                if (t != null && !t.isBlank()) result.put(t, t);
            }
            return result;
        }

        List<String> uniqueTexts = texts.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty() && s.length() <= 600)
                .distinct()
                .limit(MAX_BATCH_SIZE)
                .toList();

        List<String> misses = new ArrayList<>();
        for (String text : uniqueTexts) {
            String key = cacheKey(lang, text);
            String cached = memoryCache.get(key);
            if (cached == null && redisCache != null) {
                cached = redisCache.getOrLoad("translations", key, stringJavaType, Duration.ofDays(30), () -> null);
            }
            if (cached != null && !cached.isBlank()) {
                putMemory(key, cached);
                result.put(text, cached);
            } else {
                misses.add(text);
            }
        }

        if (!misses.isEmpty()) {
            List<CompletableFuture<Void>> futures = new ArrayList<>(misses.size());
            for (String text : misses) {
                futures.add(CompletableFuture.runAsync(() -> {
                    String translated = translateSingle(lang, text);
                    String key = cacheKey(lang, text);
                    if (translated != null && !translated.isBlank() && !translated.equals(text)) {
                        putMemory(key, translated);
                        if (redisCache != null) {
                            redisCache.getOrLoad("translations", key, stringJavaType, Duration.ofDays(30), () -> translated);
                        }
                        synchronized (result) {
                            result.put(text, translated);
                        }
                    } else {
                        synchronized (result) {
                            result.put(text, text);
                        }
                    }
                }, executor));
            }
            try {
                CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                        .get(6, TimeUnit.SECONDS);
            } catch (Exception ex) {
                log.debug("[TranslationService] Batch partially timed out: {}", ex.getMessage());
            }
            for (String text : misses) {
                result.putIfAbsent(text, text);
            }
        }

        return result;
    }

    private String translateSingle(String targetLang, String text) {
        if (!googleApiKey.isEmpty()) {
            String viaGoogle = translateViaGoogleCloud(targetLang, text);
            if (viaGoogle != null && !viaGoogle.isBlank()) return viaGoogle;
        }
        String viaClients5 = translateViaGoogleClients5(targetLang, text);
        if (viaClients5 != null && !viaClients5.isBlank() && !viaClients5.equals(text)) {
            return viaClients5;
        }
        return translateViaMyMemory(targetLang, text);
    }

    private String translateViaGoogleClients5(String targetLang, String text) {
        try {
            String url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=en&tl="
                    + URLEncoder.encode(targetLang, StandardCharsets.UTF_8)
                    + "&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", "Mozilla/5.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                if (root.isArray() && !root.isEmpty()) {
                    JsonNode first = root.get(0);
                    if (first.isTextual()) {
                        return first.asText();
                    }
                    if (first.isArray() && !first.isEmpty()) {
                        return first.get(0).asText(text);
                    }
                }
            } else {
                log.warn("[TranslationService] clients5 HTTP {}: {}", resp.statusCode(), resp.body());
            }
        } catch (Exception ex) {
            log.warn("[TranslationService] clients5 failed: {}", ex.getMessage());
        }
        return null;
    }

    private String translateViaGoogleCloud(String targetLang, String text) {
        try {
            String payload = objectMapper.writeValueAsString(Map.of(
                    "q", text,
                    "source", "en",
                    "target", targetLang,
                    "format", "text"));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://translation.googleapis.com/language/translate/v2?key="
                            + URLEncoder.encode(googleApiKey, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode translations = root.path("data").path("translations");
                if (translations.isArray() && !translations.isEmpty()) {
                    return translations.get(0).path("translatedText").asText(text);
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private String translateViaMyMemory(String targetLang, String text) {
        try {
            String url = "https://api.mymemory.translated.net/get?q="
                    + URLEncoder.encode(text, StandardCharsets.UTF_8)
                    + "&langpair=en|" + URLEncoder.encode(targetLang, StandardCharsets.UTF_8)
                    + "&de=support@ebskrishidukaan.com";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", "EBS-Krishi-Dukaan/1.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                String translated = root.path("responseData").path("translatedText").asText("");
                if (!translated.isBlank() && !translated.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING")) {
                    return translated;
                }
                log.warn("[TranslationService] MyMemory warning/empty: {}", translated);
            } else {
                log.warn("[TranslationService] MyMemory HTTP {}", resp.statusCode());
            }
        } catch (Exception ex) {
            log.warn("[TranslationService] MyMemory failed: {}", ex.getMessage());
        }
        return text;
    }

    private void putMemory(String key, String value) {
        if (memoryCache.size() >= MAX_MEMORY_CACHE) {
            memoryCache.clear();
        }
        memoryCache.put(key, value);
    }

    private String cacheKey(String lang, String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(lang).append(':');
            for (int i = 0; i < 12 && i < hash.length; i++) {
                sb.append(String.format("%02x", hash[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return lang + ":" + text.hashCode();
        }
    }
}
