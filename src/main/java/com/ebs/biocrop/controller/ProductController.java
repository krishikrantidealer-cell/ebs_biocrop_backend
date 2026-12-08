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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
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
