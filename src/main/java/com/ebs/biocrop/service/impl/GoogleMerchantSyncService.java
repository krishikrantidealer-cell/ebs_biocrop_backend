package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.dto.response.PublicProductResponse;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.repository.ProductRepository;
import com.ebs.biocrop.service.GcsImageStorageService;
import com.ebs.biocrop.service.SellerShopNameLookup;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Real-time catalog sync to Google Merchant Center via Merchant API v1.
 * Uses Cloud Run Application Default Credentials (no static JSON keys).
 */
@Service
public class GoogleMerchantSyncService {

    private static final Logger log = LoggerFactory.getLogger(GoogleMerchantSyncService.class);
    private static final String MERCHANT_API_BASE = "https://merchantapi.googleapis.com/products/v1";
    private static final String CONTENT_SCOPE = "https://www.googleapis.com/auth/content";

    @Value("${app.merchant.enabled:true}")
    private boolean enabled;

    @Value("${app.merchant.account-id:5847015148}")
    private String accountId;

    @Value("${app.merchant.data-source-id:10804537042}")
    private String dataSourceId;

    @Value("${app.merchant.content-language:en}")
    private String contentLanguage;

    @Value("${app.merchant.feed-label:IN}")
    private String feedLabel;

    private final ProductRepository productRepository;
    private final SellerShopNameLookup sellerNames;
    private final GcsImageStorageService imageStorage;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private volatile GoogleCredentials cachedCredentials;

    public GoogleMerchantSyncService(
            ProductRepository productRepository,
            SellerShopNameLookup sellerNames,
            GcsImageStorageService imageStorage,
            ObjectMapper objectMapper) {
        this.productRepository = productRepository;
        this.sellerNames = sellerNames;
        this.imageStorage = imageStorage;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isConfigured() {
        return enabled
                && accountId != null && !accountId.isBlank()
                && dataSourceId != null && !dataSourceId.isBlank();
    }

    /** Asynchronously syncs a single product's variants to Google Merchant Center after save. */
    public void syncProductAsync(Product product) {
        if (product == null || !isConfigured()) return;
        CompletableFuture.runAsync(() -> {
            try {
                String token = resolveAccessToken();
                if (token == null) return;
                syncSingleProduct(product, token);
            } catch (Exception ex) {
                log.warn("[MERCHANT-SYNC] Failed async sync for product {}: {}", product.getId(), ex.getMessage());
            }
        });
    }

    /** Synchronously pushes all active public products to Google Merchant Center. */
    public Map<String, Object> syncAllActiveProducts() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("accountId", accountId);
        summary.put("dataSourceId", dataSourceId);
        if (!isConfigured()) {
            summary.put("status", "DISABLED");
            return summary;
        }
        String token = resolveAccessToken();
        if (token == null) {
            summary.put("status", "NO_CREDENTIALS");
            summary.put("message", "Could not obtain Google OAuth access token from Application Default Credentials.");
            return summary;
        }

        int synced = 0;
        int deleted = 0;
        int failed = 0;
        String lastError = null;
        int pageNum = 0;
        while (pageNum < 20) {
            Page<Product> page = productRepository.findAll(PageRequest.of(pageNum, 250));
            for (Product p : page.getContent()) {
                try {
                    int[] res = syncSingleProduct(p, token);
                    synced += res[0];
                    deleted += res[1];
                    failed += res[2];
                } catch (Exception ex) {
                    failed++;
                    lastError = ex.getMessage();
                    log.warn("[MERCHANT-SYNC] Error syncing product {}: {}", p.getId(), ex.getMessage());
                }
            }
            if (page.isLast() || page.getContent().isEmpty()) break;
            pageNum++;
        }

        summary.put("status", failed == 0 ? "SUCCESS" : (synced > 0 ? "PARTIAL" : "FAILED"));
        summary.put("syncedVariants", synced);
        summary.put("deletedVariants", deleted);
        summary.put("failedVariants", failed);
        if (lastError != null) {
            summary.put("lastError", lastError);
        }
        return summary;
    }

    private int[] syncSingleProduct(Product product, String token) throws Exception {
        int synced = 0;
        int deleted = 0;
        int failed = 0;

        String sellerName = null;
        if (product.getSellerId() != null && !product.getSellerId().isBlank()) {
            Map<String, String> names = sellerNames.findCurrentShopNames(List.of(product.getSellerId()));
            sellerName = names.get(product.getSellerId());
        }
        PublicProductResponse p = PublicProductResponse.from(product, sellerName, imageStorage);

        boolean shouldBeLive = !Boolean.TRUE.equals(product.getIsDeleted())
                && Boolean.TRUE.equals(product.getIsAvailable())
                && "ACTIVE".equalsIgnoreCase(product.getStatus());

        if (p.variants() == null || p.variants().isEmpty()) {
            return new int[]{0, 0, 0};
        }

        List<String> images = new ArrayList<>();
        if (p.productImages() != null) {
            p.productImages().stream()
                    .sorted(Comparator.comparingInt(img -> img.displayOrder() != null ? img.displayOrder() : 0))
                    .forEach(img -> {
                        String url = (img.midUrl() != null && !img.midUrl().isBlank())
                                ? img.midUrl().trim()
                                : (img.lowUrl() != null ? img.lowUrl().trim() : "");
                        if (!url.isBlank() && !images.contains(url)) {
                            images.add(url);
                        }
                    });
        }

        if (!shouldBeLive || images.isEmpty()) {
            for (PublicProductResponse.PublicVariant v : p.variants()) {
                String offerId = resolveOfferId(v);
                if (offerId == null) continue;
                if (deleteOffer(offerId, token)) {
                    deleted++;
                }
            }
            return new int[]{synced, deleted, failed};
        }

        String baseTitle = p.title() != null ? p.title().trim() : "Agricultural Input";
        String plainDesc = stripHtml(p.description());
        if (plainDesc.isBlank()) plainDesc = baseTitle;
        if (plainDesc.length() > 5000) plainDesc = plainDesc.substring(0, 4997) + "...";

        String brand = (p.brandName() != null && !p.brandName().isBlank())
                ? p.brandName().trim()
                : ((p.sellerName() != null && !p.sellerName().isBlank())
                        ? p.sellerName().trim()
                        : "EBS Krishi Dukaan");
        String productUrl = "https://ebskrishidukaan.com/#/product/" + p.id();
        boolean hasMultipleVariants = p.variants().size() > 1;

        for (PublicProductResponse.PublicVariant v : p.variants()) {
            if (v.displayRate() == null || v.displayRate() <= 0) continue;
            String offerId = resolveOfferId(v);
            if (offerId == null) continue;

            String label = v.label() != null ? v.label().trim() : "";
            String itemTitle = (!label.isBlank() && !baseTitle.toLowerCase(Locale.ROOT).contains(label.toLowerCase(Locale.ROOT)))
                    ? baseTitle + " - " + label
                    : baseTitle;
            if (itemTitle.length() > 150) itemTitle = itemTitle.substring(0, 147) + "...";

            Map<String, Object> attrs = new LinkedHashMap<>();
            attrs.put("title", itemTitle);
            attrs.put("description", plainDesc);
            attrs.put("link", productUrl);
            attrs.put("imageLink", images.get(0));
            if (images.size() > 1) {
                attrs.put("additionalImageLinks", images.subList(1, Math.min(images.size(), 11)));
            }
            attrs.put("availability", (v.stock() != null && v.stock() > 0) ? "IN_STOCK" : "OUT_OF_STOCK");
            attrs.put("condition", "NEW");
            attrs.put("brand", brand);
            attrs.put("identifierExists", false);
            if (v.sku() != null && !v.sku().isBlank()) {
                attrs.put("mpn", v.sku().trim());
            }
            if (hasMultipleVariants && p.id() != null && !p.id().isBlank()) {
                attrs.put("itemGroupId", p.id());
            }
            if (!label.isBlank()) {
                attrs.put("sizes", List.of(label));
            }
            double rate = v.displayRate();
            Double mrp = v.printedMrp();
            if (mrp != null && mrp > rate) {
                attrs.put("price", Map.of("amountMicros", toMicros(mrp), "currencyCode", "INR"));
                attrs.put("salePrice", Map.of("amountMicros", toMicros(rate), "currencyCode", "INR"));
            } else {
                attrs.put("price", Map.of("amountMicros", toMicros(rate), "currencyCode", "INR"));
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("offerId", offerId);
            body.put("contentLanguage", contentLanguage);
            body.put("feedLabel", feedLabel);
            body.put("productAttributes", attrs);

            String dataSourceParam = URLEncoder.encode(
                    "accounts/" + accountId + "/dataSources/" + dataSourceId, StandardCharsets.UTF_8);
            String url = MERCHANT_API_BASE + "/accounts/" + accountId + "/productInputs:insert?dataSource=" + dataSourceParam;

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                synced++;
            } else {
                failed++;
                log.warn("[MERCHANT-SYNC] Insert failed for {} (HTTP {}): {}", offerId, resp.statusCode(), resp.body());
                if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                    throw new IllegalStateException("Merchant API HTTP " + resp.statusCode() + ": " + resp.body());
                }
            }
        }
        return new int[]{synced, deleted, failed};
    }

    private boolean deleteOffer(String offerId, String token) {
        try {
            String productInputId = URLEncoder.encode(contentLanguage + "~" + feedLabel + "~" + offerId, StandardCharsets.UTF_8);
            String dataSourceParam = URLEncoder.encode(
                    "accounts/" + accountId + "/dataSources/" + dataSourceId, StandardCharsets.UTF_8);
            String url = MERCHANT_API_BASE + "/accounts/" + accountId + "/productInputs/" + productInputId
                    + "?dataSource=" + dataSourceParam;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + token)
                    .DELETE()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() >= 200 && resp.statusCode() < 300;
        } catch (Exception ex) {
            return false;
        }
    }

    private String resolveAccessToken() {
        try {
            GoogleCredentials creds = cachedCredentials;
            if (creds == null) {
                creds = GoogleCredentials.getApplicationDefault().createScoped(List.of(CONTENT_SCOPE));
                cachedCredentials = creds;
            }
            creds.refreshIfExpired();
            AccessToken token = creds.getAccessToken();
            return token != null ? token.getTokenValue() : null;
        } catch (Exception ex) {
            log.warn("[MERCHANT-SYNC] Unable to acquire Google Merchant API token: {}", ex.getMessage());
            return null;
        }
    }

    private static String resolveOfferId(PublicProductResponse.PublicVariant v) {
        if (v.sku() != null && !v.sku().isBlank()) return v.sku().trim();
        if (v.id() != null && !v.id().isBlank()) return v.id().trim();
        return null;
    }

    private static String toMicros(double amount) {
        return String.valueOf(Math.round(amount * 1_000_000.0));
    }

    private static String stripHtml(String html) {
        if (html == null || html.isBlank()) return "";
        return html
                .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
