package com.ebs.biocrop.controller;

import com.ebs.biocrop.common.pagination.PageRequestSupport;
import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.dto.response.PagedResponse;
import com.ebs.biocrop.dto.response.PublicProductResponse;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.User;
import com.ebs.biocrop.entity.enums.UserRole;
import com.ebs.biocrop.repository.UserRepository;
import com.ebs.biocrop.service.GcsImageStorageService;
import com.ebs.biocrop.service.ProductCatalogService;
import com.ebs.biocrop.service.RedisJsonCache;
import com.ebs.biocrop.service.SellerShopNameLookup;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.type.TypeFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Products", description = "Public product catalog endpoints. List endpoints use bounded server-side pagination.")
public class ProductController {
    private final ProductCatalogService productCatalog;
    private final GcsImageStorageService imageStorage;
    private final RedisJsonCache redisCache;
    private final SellerShopNameLookup sellerNames;
    private final UserRepository userRepository;
    private final TypeFactory typeFactory;

    public ProductController(ProductCatalogService productCatalog, GcsImageStorageService imageStorage,
                             RedisJsonCache redisCache, SellerShopNameLookup sellerNames,
                             UserRepository userRepository, ObjectMapper objectMapper) {
        this.productCatalog = productCatalog;
        this.imageStorage = imageStorage;
        this.redisCache = redisCache;
        this.sellerNames = sellerNames;
        this.userRepository = userRepository;
        this.typeFactory = objectMapper.getTypeFactory();
    }

    // List available products.
    @GetMapping
    @Operation(summary = "List available products")
    public ResponseEntity<ApiResponse<PagedResponse<PublicProductResponse>>> getProducts(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        int resolvedPage = PageRequestSupport.resolvePageNumber(page);
        int resolvedSize = PageRequestSupport.resolvePageSize(page, size);
        return pageResponse("list|page=" + resolvedPage + "|size=" + resolvedSize,
                () -> productCatalog.listPublic(resolvedPage, resolvedSize), "Products retrieved successfully");
    }

    // List public partner brands from active sellers (with their uploaded logos).
    @GetMapping("/brands")
    @Operation(summary = "List public partner brands with logos")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getPartnerBrands() {
        JavaType listType = typeFactory.constructCollectionType(List.class,
                typeFactory.constructMapType(Map.class, String.class, Object.class));
        List<Map<String, Object>> brands = redisCache.getOrLoad("public-brands", "all", listType,
                Duration.ofSeconds(60), () -> userRepository.findActiveByRole(UserRole.ROLE_SELLER).stream()
                        .map(u -> {
                            String brand = u.getBrandName() != null && !u.getBrandName().isBlank()
                                    ? u.getBrandName().trim()
                                    : (u.getShopName() != null ? u.getShopName().trim() : "");
                            return new java.util.AbstractMap.SimpleEntry<>(u, brand);
                        })
                        .filter(entry -> !entry.getValue().isBlank())
                        .map(entry -> {
                            var u = entry.getKey();
                            String name = entry.getValue();
                            String lower = name.toLowerCase();
                            boolean isOurBrand = lower.contains("ebs") || lower.contains("essential bio");
                            String logo = u.getShopImage() != null ? u.getShopImage().trim() : "";
                            Map<String, Object> item = new java.util.LinkedHashMap<>();
                            item.put("id", u.getId());
                            item.put("name", name);
                            item.put("logoUrl", logo);
                            item.put("sellerCode", u.getSellerCode() != null ? u.getSellerCode() : "");
                            item.put("isOurBrand", isOurBrand);
                            return item;
                        })
                        .sorted((a, b) -> {
                            boolean aHasLogo = !((String) a.get("logoUrl")).isBlank();
                            boolean bHasLogo = !((String) b.get("logoUrl")).isBlank();
                            if (aHasLogo != bHasLogo) return aHasLogo ? -1 : 1;
                            return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
                        })
                        .toList());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(60)))
                .body(ApiResponse.ok("Partner brands retrieved successfully", brands));
    }

    // Get available product details.
    @GetMapping("/{id}")
    @Operation(summary = "Get available product details")
    public ResponseEntity<ApiResponse<PublicProductResponse>> getProductById(@PathVariable String id) {
        PublicProductResponse response = redisCache.getOrLoad("public-products", "id=" + id,
                typeFactory.constructType(PublicProductResponse.class), Duration.ofSeconds(30),
                () -> {
                    Product product = productCatalog.getPublic(id);
                    String shopName = (product.getSellerId() != null && !product.getSellerId().isBlank())
                            ? sellerNames.findCurrentShopNames(List.of(product.getSellerId())).get(product.getSellerId())
                            : null;
                    return PublicProductResponse.from(product, shopName, imageStorage);
                });
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().mustRevalidate())
                .body(ApiResponse.ok("Product retrieved successfully", response));
    }

    // List available products in a category subtree.
    @GetMapping("/category/{categoryId}")
    @Operation(summary = "List available products in a category subtree")
    public ResponseEntity<ApiResponse<PagedResponse<PublicProductResponse>>> getProductsByCategory(
            @PathVariable String categoryId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        int resolvedPage = PageRequestSupport.resolvePageNumber(page);
        int resolvedSize = PageRequestSupport.resolvePageSize(page, size);
        return pageResponse("category=" + categoryId + "|page=" + resolvedPage + "|size=" + resolvedSize,
                () -> productCatalog.listByCategory(categoryId, resolvedPage, resolvedSize), "Products retrieved successfully");
    }

    // Search available products.
    @GetMapping("/search")
    @Operation(summary = "Search available products")
    public ResponseEntity<ApiResponse<PagedResponse<PublicProductResponse>>> searchProducts(
            @RequestParam String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        int resolvedPage = PageRequestSupport.resolvePageNumber(page);
        int resolvedSize = PageRequestSupport.resolvePageSize(page, size);
        String normalizedKey = q == null ? "" : q.trim().toLowerCase();
        return pageResponse("search=" + normalizedKey + "|page=" + resolvedPage + "|size=" + resolvedSize,
                () -> productCatalog.search(q, resolvedPage, resolvedSize), "Products retrieved successfully");
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    @Operation(summary = "Dynamic XML Sitemap for Google Search Console")
    public ResponseEntity<String> getSitemapXml() {
        List<PublicProductResponse> allProducts = new ArrayList<>();
        int pageNum = 0;
        while (pageNum < 20) {
            Page<Product> page = productCatalog.listPublic(pageNum, 500);
            PagedResponse<PublicProductResponse> mapped = mapPage(page);
            if (mapped.content() != null) {
                allProducts.addAll(mapped.content());
            }
            if (mapped.last() || mapped.content() == null || mapped.content().isEmpty()) {
                break;
            }
            pageNum++;
        }

        StringBuilder xml = new StringBuilder(32768);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        appendSitemapUrl(xml, "https://ebskrishidukaan.com/", "daily", "1.0");
        appendSitemapUrl(xml, "https://ebskrishidukaan.com/be-a-partner", "weekly", "0.7");
        appendSitemapUrl(xml, "https://ebskrishidukaan.com/bulk-enquiry", "weekly", "0.7");
        appendSitemapUrl(xml, "https://ebskrishidukaan.com/sell-with-us", "weekly", "0.7");
        for (PublicProductResponse p : allProducts) {
            if (p.id() == null || p.id().isBlank()) continue;
            appendSitemapUrl(xml, "https://ebskrishidukaan.com/product/" + escapeXml(p.id()), "daily", "0.9");
        }
        xml.append("</urlset>\n");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_XML)
                .body(xml.toString());
    }

    private void appendSitemapUrl(StringBuilder xml, String loc, String freq, String priority) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(loc).append("</loc>\n");
        xml.append("    <changefreq>").append(freq).append("</changefreq>\n");
        xml.append("    <priority>").append(priority).append("</priority>\n");
        xml.append("  </url>\n");
    }

    @GetMapping(value = "/merchant-feed.xml", produces = MediaType.APPLICATION_XML_VALUE)
    @Operation(summary = "Google Merchant Center RSS 2.0 XML product feed")
    public ResponseEntity<String> getGoogleMerchantFeed() {
        List<PublicProductResponse> allProducts = new ArrayList<>();
        int pageNum = 0;
        while (pageNum < 20) {
            Page<Product> page = productCatalog.listPublic(pageNum, 500);
            PagedResponse<PublicProductResponse> mapped = mapPage(page);
            if (mapped.content() != null) {
                allProducts.addAll(mapped.content());
            }
            if (mapped.last() || mapped.content() == null || mapped.content().isEmpty()) {
                break;
            }
            pageNum++;
        }

        StringBuilder xml = new StringBuilder(65536);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<rss xmlns:g=\"http://base.google.com/ns/1.0\" version=\"2.0\">\n");
        xml.append("  <channel>\n");
        xml.append("    <title>EBS Krishi Dukaan</title>\n");
        xml.append("    <link>https://ebskrishidukaan.com</link>\n");
        xml.append("    <description>EBS Krishi Dukaan Agricultural Inputs Catalog</description>\n");

        for (PublicProductResponse p : allProducts) {
            if (!Boolean.TRUE.equals(p.isAvailable())) continue;
            if (p.variants() == null || p.variants().isEmpty()) continue;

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
            if (images.isEmpty()) continue;

            String primaryImage = images.get(0);
            String baseTitle = p.title() != null ? p.title().trim() : "Agricultural Input";
            String plainDesc = stripHtml(p.description());
            if (plainDesc.isBlank()) plainDesc = baseTitle;
            if (plainDesc.length() > 5000) plainDesc = plainDesc.substring(0, 4997) + "...";

            String brand = (p.brandName() != null && !p.brandName().isBlank())
                    ? p.brandName().trim()
                    : ((p.sellerName() != null && !p.sellerName().isBlank())
                            ? p.sellerName().trim()
                            : "EBS Krishi Dukaan");
            String productUrl = "https://ebskrishidukaan.com/product/" + p.id();
            boolean hasMultipleVariants = p.variants().size() > 1;

            for (PublicProductResponse.PublicVariant v : p.variants()) {
                if (v.displayRate() == null || v.displayRate() <= 0) continue;

                String itemId = (v.sku() != null && !v.sku().isBlank()) ? v.sku().trim() : v.id();
                if (itemId == null || itemId.isBlank()) continue;

                String label = v.label() != null ? v.label().trim() : "";
                String itemTitle = (!label.isBlank() && !baseTitle.toLowerCase(Locale.ROOT).contains(label.toLowerCase(Locale.ROOT)))
                        ? baseTitle + " - " + label
                        : baseTitle;
                if (itemTitle.length() > 150) itemTitle = itemTitle.substring(0, 147) + "...";

                String availability = (v.stock() != null && v.stock() > 0) ? "in_stock" : "out_of_stock";
                double rate = v.displayRate();
                Double mrp = v.printedMrp();

                xml.append("    <item>\n");
                appendXmlTag(xml, "g:id", itemId);
                if (hasMultipleVariants && p.id() != null && !p.id().isBlank()) {
                    appendXmlTag(xml, "g:item_group_id", p.id());
                }
                appendXmlTag(xml, "g:title", itemTitle);
                appendXmlTag(xml, "g:description", plainDesc);
                appendXmlTag(xml, "g:link", productUrl);
                appendXmlTag(xml, "g:image_link", primaryImage);
                for (int i = 1; i < images.size() && i <= 10; i++) {
                    appendXmlTag(xml, "g:additional_image_link", images.get(i));
                }
                appendXmlTag(xml, "g:availability", availability);
                if (mrp != null && mrp > rate) {
                    appendXmlTag(xml, "g:price", formatInr(mrp));
                    appendXmlTag(xml, "g:sale_price", formatInr(rate));
                } else {
                    appendXmlTag(xml, "g:price", formatInr(rate));
                }
                appendXmlTag(xml, "g:brand", brand);
                appendXmlTag(xml, "g:condition", "new");
                appendXmlTag(xml, "g:identifier_exists", "no");
                if (v.sku() != null && !v.sku().isBlank()) {
                    appendXmlTag(xml, "g:mpn", v.sku().trim());
                }
                if (!label.isBlank()) {
                    appendXmlTag(xml, "g:size", label);
                }
                if (v.productWeight() != null && v.productWeight() > 0) {
                    String wtUnit = (v.productWeightUnit() != null && !v.productWeightUnit().isBlank())
                            ? v.productWeightUnit().trim()
                            : "g";
                    appendXmlTag(xml, "g:shipping_weight", String.format(Locale.ROOT, "%.0f %s", v.productWeight(), wtUnit));
                }
                xml.append("    </item>\n");
            }
        }

        xml.append("  </channel>\n");
        xml.append("</rss>\n");

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .contentType(MediaType.APPLICATION_XML)
                .body(xml.toString());
    }

    private static void appendXmlTag(StringBuilder xml, String tag, String value) {
        if (value == null) return;
        xml.append("      <").append(tag).append('>')
                .append(escapeXml(value))
                .append("</").append(tag).append(">\n");
    }

    private static String escapeXml(String input) {
        if (input == null) return "";
        String cleaned = input.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
        return cleaned
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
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

    private static String formatInr(double amount) {
        return String.format(Locale.ROOT, "%.2f INR", amount);
    }

    private ResponseEntity<ApiResponse<PagedResponse<PublicProductResponse>>> pageResponse(
        String queryKey, java.util.function.Supplier<Page<Product>> loader, String message) {
        JavaType responseType = typeFactory.constructParametricType(PagedResponse.class, PublicProductResponse.class);
        PagedResponse<PublicProductResponse> response = redisCache.getOrLoad(
                "public-products", queryKey, responseType, Duration.ofSeconds(30),
                () -> mapPage(loader.get()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().mustRevalidate())
                .body(ApiResponse.ok(message, response));
    }

    private PagedResponse<PublicProductResponse> mapPage(Page<Product> products) {
        Map<String, String> currentSellerNames = sellerNames.findCurrentShopNames(products.getContent().stream()
                .map(Product::getSellerId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList());
        List<PublicProductResponse> content = products.getContent().stream()
                .map(product -> {
                    String sellerName = (product.getSellerId() != null && !product.getSellerId().isBlank())
                            ? currentSellerNames.get(product.getSellerId())
                            : null;
                    return PublicProductResponse.from(product, sellerName, imageStorage);
                })
                .toList();
        return new PagedResponse<>(content, products.getNumber(), products.getSize(),
                products.getTotalElements(), products.getTotalPages(), products.isFirst(), products.isLast());
    }
}
