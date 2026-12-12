package com.ebs.biocrop.controller;

import com.ebs.biocrop.common.pagination.PageRequestSupport;
import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.dto.response.PagedResponse;
import com.ebs.biocrop.dto.response.PublicProductResponse;
import com.ebs.biocrop.entity.Blog;
import com.ebs.biocrop.entity.Category;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.User;
import com.ebs.biocrop.entity.enums.BlogStatus;
import com.ebs.biocrop.entity.enums.UserRole;
import com.ebs.biocrop.repository.BlogRepository;
import com.ebs.biocrop.repository.CategoryRepository;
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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CategoryRepository categoryRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BlogRepository blogRepository;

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
        if (categoryRepository != null) {
            List<Category> activeCategories = categoryRepository.findByIsActiveTrueOrderBySortOrderAscNameAsc();
            Map<String, Category> byId = new java.util.HashMap<>();
            for (Category c : activeCategories) {
                if (c.getId() != null) byId.put(c.getId(), c);
            }
            for (Category c : activeCategories) {
                if (c.getSlug() == null || c.getSlug().isBlank()) continue;
                int lvl = c.getLevel() != null ? c.getLevel() : (c.getParentId() == null ? 0 : 1);
                if (lvl == 0) {
                    appendSitemapUrl(xml, "https://ebskrishidukaan.com/category/" + escapeXml(c.getSlug()), "daily", "0.85");
                } else if (lvl == 1 && c.getParentId() != null) {
                    Category parent = byId.get(c.getParentId());
                    if (parent != null && parent.getSlug() != null && !parent.getSlug().isBlank()) {
                        appendSitemapUrl(xml,
                                "https://ebskrishidukaan.com/category/" + escapeXml(parent.getSlug()) + "/" + escapeXml(c.getSlug()),
                                "daily", "0.8");
                    }
                }
            }
        }
        for (PublicProductResponse p : allProducts) {
            if (p.id() == null || p.id().isBlank()) continue;
            appendSitemapUrl(xml, "https://ebskrishidukaan.com" + escapeXml(productSeoPath(p.title(), p.id())), "daily", "0.9");
        }
        if (blogRepository != null) {
            for (Blog blog : blogRepository.findByStatusAndDeletedAtIsNullOrderByPublishedAtDesc(BlogStatus.PUBLISHED)) {
                if (blog.getSlug() == null || blog.getSlug().isBlank()) continue;
                appendSitemapUrl(xml, "https://ebskrishidukaan.com/blog/" + escapeXml(blog.getSlug()), "weekly", "0.75");
            }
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

    @GetMapping(value = "/llms.txt", produces = "text/plain; charset=UTF-8")
    @Operation(summary = "GEO llms.txt catalog summary for AI search engines")
    public ResponseEntity<String> getLlmsTxt() {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("# EBS Krishi Dukaan (Essential BioCrop Science)\n\n");
        sb.append("> Official direct-from-brand Indian agricultural inputs marketplace offering genuine insecticides, fungicides, herbicides, bio-pesticides, bio-fertilizers, and crop nutrition products with pan-India delivery.\n\n");
        sb.append("- Website: https://ebskrishidukaan.com/\n");
        sb.append("- Country / Currency: India (IN) / INR\n");
        sb.append("- Support: +91-9229712888 | support@ebskrishidukaan.com\n");
        sb.append("- Sitemap: https://ebskrishidukaan.com/sitemap.xml\n\n");

        sb.append("## Key Store Pages\n");
        sb.append("- [Home Storefront](https://ebskrishidukaan.com/)\n");
        sb.append("- [Be a Partner](https://ebskrishidukaan.com/be-a-partner)\n");
        sb.append("- [Bulk Enquiry](https://ebskrishidukaan.com/bulk-enquiry)\n");
        sb.append("- [Sell With Us](https://ebskrishidukaan.com/sell-with-us)\n\n");

        if (categoryRepository != null) {
            List<Category> activeCategories = categoryRepository.findByIsActiveTrueOrderBySortOrderAscNameAsc();
            Map<String, Category> byId = new java.util.HashMap<>();
            for (Category c : activeCategories) {
                if (c.getId() != null) byId.put(c.getId(), c);
            }
            sb.append("## Categories\n");
            for (Category c : activeCategories) {
                if (c.getSlug() == null || c.getSlug().isBlank()) continue;
                int lvl = c.getLevel() != null ? c.getLevel() : (c.getParentId() == null ? 0 : 1);
                if (lvl == 0) {
                    sb.append("- [").append(c.getName()).append("](https://ebskrishidukaan.com/category/")
                            .append(c.getSlug()).append(")\n");
                } else if (lvl == 1 && c.getParentId() != null && byId.containsKey(c.getParentId())) {
                    Category parent = byId.get(c.getParentId());
                    if (parent.getSlug() != null && !parent.getSlug().isBlank()) {
                        sb.append("  - [").append(c.getName()).append("](https://ebskrishidukaan.com/category/")
                                .append(parent.getSlug()).append("/").append(c.getSlug()).append(")\n");
                    }
                }
            }
            sb.append("\n");
        }

        Page<Product> firstPage = productCatalog.listPublic(0, 60);
        PagedResponse<PublicProductResponse> mapped = mapPage(firstPage);
        if (mapped.content() != null && !mapped.content().isEmpty()) {
            sb.append("## Popular Agricultural Products\n");
            for (PublicProductResponse p : mapped.content()) {
                if (p.id() == null || p.title() == null) continue;
                sb.append("- [").append(p.title()).append("](https://ebskrishidukaan.com")
                        .append(productSeoPath(p.title(), p.id())).append(")");
                if (p.brandName() != null && !p.brandName().isBlank()) {
                    sb.append(" by ").append(p.brandName());
                }
                if (p.technicalName() != null && !p.technicalName().isBlank()) {
                    sb.append(" (").append(p.technicalName()).append(")");
                }
                if (p.variants() != null && !p.variants().isEmpty()
                        && p.variants().get(0).displayRate() != null && p.variants().get(0).displayRate() > 0) {
                    sb.append(" — ₹").append(Math.round(p.variants().get(0).displayRate()));
                }
                sb.append("\n");
            }
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/plain; charset=UTF-8"))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(15)).cachePublic())
                .body(sb.toString());
    }

    @GetMapping(value = "/seo-page", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(summary = "Crawler-friendly semantic HTML + JSON-LD metadata for product and category routes")
    public ResponseEntity<String> getSeoPage(@RequestParam(required = false, defaultValue = "/") String path) {
        String cleanPath = path == null ? "/" : path.split("\\?")[0].trim();
        if (!cleanPath.startsWith("/")) cleanPath = "/" + cleanPath;

        String title = "EBS Krishi Dukaan | Essential BioCrop Science";
        String description = "Buy 100% Genuine Agricultural Inputs, Crop Nutrition & Protection Direct from Essential BioCrop Science. Fast Delivery Across India.";
        String canonical = "https://ebskrishidukaan.com" + cleanPath;
        String ogImage = "https://ebskrishidukaan.com/icons/Icon-512.png";
        String ogType = "website";
        StringBuilder bodyHtml = new StringBuilder();
        StringBuilder jsonLd = new StringBuilder();

        if (cleanPath.startsWith("/product/")) {
            String rawSeg = cleanPath.substring("/product/".length()).split("/")[0].trim();
            java.util.regex.Matcher hexMatcher = java.util.regex.Pattern.compile("([a-fA-F0-9]{24})$").matcher(rawSeg);
            String prodId = hexMatcher.find() ? hexMatcher.group(1) : rawSeg;
            try {
                Product product = productCatalog.getPublic(prodId);
                String sellerName = (product.getSellerId() != null && !product.getSellerId().isBlank())
                        ? sellerNames.findCurrentShopNames(List.of(product.getSellerId())).get(product.getSellerId())
                        : null;
                PublicProductResponse dto = PublicProductResponse.from(product, sellerName, imageStorage);
                canonical = "https://ebskrishidukaan.com" + productSeoPath(dto.title(), dto.id());
                title = (dto.title() != null ? dto.title() : "Product") + " | EBS Krishi Dukaan";
                String rawDesc = dto.description() != null && !dto.description().isBlank()
                        ? dto.description().replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim()
                        : description;
                description = rawDesc.length() > 160 ? rawDesc.substring(0, 157) + "..." : rawDesc;
                if (dto.productImages() != null && !dto.productImages().isEmpty()) {
                    var firstImg = dto.productImages().get(0);
                    String cand = (firstImg.midUrl() != null && !firstImg.midUrl().isBlank())
                            ? firstImg.midUrl() : firstImg.lowUrl();
                    if (cand != null && !cand.isBlank()) ogImage = cand;
                }
                ogType = "product";
                String brand = dto.brandName() != null && !dto.brandName().isBlank() ? dto.brandName() : "Essential BioCrop Science";
                String availability = Boolean.TRUE.equals(dto.isAvailable()) ? "https://schema.org/InStock" : "https://schema.org/OutOfStock";

                double lowPrice = Double.MAX_VALUE;
                double highPrice = 0.0;
                int offerCount = 0;
                if (dto.variants() != null) {
                    for (PublicProductResponse.PublicVariant v : dto.variants()) {
                        if (v.displayRate() != null && v.displayRate() > 0) {
                            lowPrice = Math.min(lowPrice, v.displayRate());
                            highPrice = Math.max(highPrice, v.displayRate());
                            offerCount++;
                        }
                    }
                }
                if (offerCount == 0) {
                    lowPrice = 0.0;
                    highPrice = 0.0;
                }

                StringBuilder prodLd = new StringBuilder();
                prodLd.append("{\"@type\":\"Product\",")
                        .append("\"name\":\"").append(escapeJson(dto.title())).append("\",")
                        .append("\"description\":\"").append(escapeJson(rawDesc)).append("\",")
                        .append("\"image\":[\"").append(escapeJson(ogImage)).append("\"],");
                if (dto.sku() != null && !dto.sku().isBlank()) {
                    prodLd.append("\"sku\":\"").append(escapeJson(dto.sku())).append("\",");
                }
                prodLd.append("\"brand\":{\"@type\":\"Brand\",\"name\":\"").append(escapeJson(brand)).append("\"},");
                if (dto.averageRating() != null && dto.averageRating() > 0
                        && dto.totalReviews() != null && dto.totalReviews() > 0) {
                    prodLd.append("\"aggregateRating\":{\"@type\":\"AggregateRating\",")
                            .append("\"ratingValue\":\"").append(String.format(Locale.ROOT, "%.1f", dto.averageRating())).append("\",")
                            .append("\"reviewCount\":").append(dto.totalReviews()).append("},");
                }
                if (offerCount > 1) {
                    prodLd.append("\"offers\":{\"@type\":\"AggregateOffer\",\"url\":\"").append(escapeJson(canonical)).append("\",")
                            .append("\"priceCurrency\":\"INR\",")
                            .append("\"lowPrice\":\"").append(String.format(Locale.ROOT, "%.2f", lowPrice)).append("\",")
                            .append("\"highPrice\":\"").append(String.format(Locale.ROOT, "%.2f", highPrice)).append("\",")
                            .append("\"offerCount\":").append(offerCount).append(",")
                            .append("\"availability\":\"").append(availability).append("\"}");
                } else {
                    prodLd.append("\"offers\":{\"@type\":\"Offer\",\"url\":\"").append(escapeJson(canonical)).append("\",")
                            .append("\"priceCurrency\":\"INR\",\"price\":\"").append(String.format(Locale.ROOT, "%.2f", lowPrice)).append("\",")
                            .append("\"availability\":\"").append(availability).append("\",\"areaServed\":\"IN\"}");
                }
                prodLd.append("}");

                String breadcrumbLd = "{\"@type\":\"BreadcrumbList\",\"itemListElement\":["
                        + "{\"@type\":\"ListItem\",\"position\":1,\"name\":\"Home\",\"item\":\"https://ebskrishidukaan.com/\"},"
                        + "{\"@type\":\"ListItem\",\"position\":2,\"name\":\"" + escapeJson(dto.title()) + "\",\"item\":\"" + escapeJson(canonical) + "\"}"
                        + "]}";
                jsonLd.append("{\"@context\":\"https://schema.org\",\"@graph\":[").append(prodLd).append(",").append(breadcrumbLd).append("]}");

                bodyHtml.append("<h1>").append(escapeXml(dto.title())).append("</h1>")
                        .append("<p><strong>Brand:</strong> ").append(escapeXml(brand)).append("</p>");
                if (dto.technicalName() != null && !dto.technicalName().isBlank()) {
                    bodyHtml.append("<p><strong>Technical Composition:</strong> ").append(escapeXml(dto.technicalName())).append("</p>");
                }
                if (dto.variants() != null && !dto.variants().isEmpty()) {
                    bodyHtml.append("<h2>Available Pack Sizes</h2><ul>");
                    for (PublicProductResponse.PublicVariant v : dto.variants()) {
                        String pack = (v.label() != null && !v.label().isBlank())
                                ? v.label()
                                : (v.packSize() != null ? v.packSize().toString() : "Pack");
                        double vPrice = v.displayRate() != null ? v.displayRate() : 0.0;
                        bodyHtml.append("<li>").append(escapeXml(pack)).append(" — ₹").append(Math.round(vPrice)).append("</li>");
                    }
                    bodyHtml.append("</ul>");
                }
                bodyHtml.append("<p>").append(escapeXml(rawDesc)).append("</p>");
            } catch (Exception ignored) {}
        } else if (cleanPath.startsWith("/blog/") && blogRepository != null) {
            final String blogCanonical = canonical;
            String slug = cleanPath.substring("/blog/".length()).split("/")[0].trim();
            blogRepository.findBySlugAndStatusAndDeletedAtIsNull(slug, BlogStatus.PUBLISHED).ifPresent(blog -> {
                String bTitle = blog.getTitle() != null ? blog.getTitle() : "Blog";
                String bDesc = blog.getExcerpt() != null && !blog.getExcerpt().isBlank() ? blog.getExcerpt() : bTitle;
                bodyHtml.append("<h1>").append(escapeXml(bTitle)).append("</h1><p>").append(escapeXml(bDesc)).append("</p>");
                jsonLd.append("{\"@context\":\"https://schema.org\",\"@type\":\"BlogPosting\",")
                        .append("\"headline\":\"").append(escapeJson(bTitle)).append("\",")
                        .append("\"description\":\"").append(escapeJson(bDesc)).append("\",")
                        .append("\"url\":\"").append(escapeJson(blogCanonical)).append("\"}");
            });
        } else if (cleanPath.startsWith("/category/")) {
            String[] segs = cleanPath.substring("/category/".length()).split("/");
            String catSlug = segs.length > 0 ? segs[0].trim() : "";
            String subSlug = segs.length > 1 ? segs[1].trim() : "";
            String catLabel = (subSlug.isBlank() ? catSlug : subSlug).replace('-', ' ');
            if (!catLabel.isBlank()) {
                String pretty = java.util.Arrays.stream(catLabel.split("\\s+"))
                        .filter(w -> !w.isBlank())
                        .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1))
                        .collect(java.util.stream.Collectors.joining(" "));
                title = pretty + " | Buy Online at EBS Krishi Dukaan";
                description = "Shop genuine " + pretty + " products online in India direct from Essential BioCrop Science with fast delivery.";
                bodyHtml.append("<h1>").append(escapeXml(pretty)).append("</h1><p>").append(escapeXml(description)).append("</p>");
                jsonLd.append("{\"@context\":\"https://schema.org\",\"@type\":\"CollectionPage\",")
                        .append("\"name\":\"").append(escapeJson(pretty)).append("\",")
                        .append("\"url\":\"").append(escapeJson(canonical)).append("\",")
                        .append("\"description\":\"").append(escapeJson(description)).append("\"}");
            }
        }

        StringBuilder html = new StringBuilder(2048);
        html.append("<!DOCTYPE html><html lang=\"en-IN\"><head><meta charset=\"UTF-8\">")
                .append("<title>").append(escapeXml(title)).append("</title>")
                .append("<meta name=\"description\" content=\"").append(escapeXml(description)).append("\">")
                .append("<meta name=\"geo.region\" content=\"IN\">")
                .append("<meta name=\"geo.placename\" content=\"India\">")
                .append("<link rel=\"canonical\" href=\"").append(escapeXml(canonical)).append("\">")
                .append("<link rel=\"alternate\" hreflang=\"en-IN\" href=\"").append(escapeXml(canonical)).append("\">")
                .append("<meta property=\"og:type\" content=\"").append(ogType).append("\">")
                .append("<meta property=\"og:locale\" content=\"en_IN\">")
                .append("<meta property=\"og:site_name\" content=\"EBS Krishi Dukaan\">")
                .append("<meta property=\"og:title\" content=\"").append(escapeXml(title)).append("\">")
                .append("<meta property=\"og:description\" content=\"").append(escapeXml(description)).append("\">")
                .append("<meta property=\"og:url\" content=\"").append(escapeXml(canonical)).append("\">")
                .append("<meta property=\"og:image\" content=\"").append(escapeXml(ogImage)).append("\">")
                .append("<meta name=\"twitter:card\" content=\"summary_large_image\">")
                .append("<meta name=\"twitter:title\" content=\"").append(escapeXml(title)).append("\">")
                .append("<meta name=\"twitter:description\" content=\"").append(escapeXml(description)).append("\">")
                .append("<meta name=\"twitter:image\" content=\"").append(escapeXml(ogImage)).append("\">");
        if (!jsonLd.isEmpty()) {
            html.append("<script type=\"application/ld+json\">").append(jsonLd).append("</script>");
        }
        html.append("</head><body>").append(bodyHtml)
                .append("<p><a href=\"https://ebskrishidukaan.com/\">Visit EBS Krishi Dukaan</a></p>")
                .append("</body></html>");

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/html; charset=UTF-8"))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .body(html.toString());
    }

    private static String productSeoPath(String title, String id) {
        if (id == null || id.isBlank()) return "/";
        if (title == null || title.isBlank()) return "/product/" + id;
        String slug = title.trim().toLowerCase(Locale.ROOT)
                .replace("&", "and")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) return "/product/" + id;
        if (slug.length() > 70) {
            slug = slug.substring(0, 70).replaceAll("-+$", "");
        }
        return "/product/" + slug + "-" + id;
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ");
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
