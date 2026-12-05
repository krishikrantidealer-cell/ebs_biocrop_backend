package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.service.MerchandisingService;
import com.ebs.biocrop.service.RedisJsonCache;
import com.ebs.biocrop.service.impl.MerchandisingServiceImpl;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/merchandising")
@Tag(name = "Merchandising", description = "Public storefront merchandising manifest (published arrangements only).")
public class MerchandisingController {
    private final MerchandisingService merchandisingService;
    private final RedisJsonCache redisCache;
    private final JavaType mapType;

    public MerchandisingController(
            MerchandisingService merchandisingService,
            RedisJsonCache redisCache,
            ObjectMapper objectMapper) {
        this.merchandisingService = merchandisingService;
        this.redisCache = redisCache;
        this.mapType = objectMapper.getTypeFactory()
                .constructMapType(Map.class, String.class, Object.class);
    }

    @GetMapping("/manifest")
    @Operation(summary = "Get published merchandising manifest for all storefront surfaces")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getManifest() {
        Map<String, Object> manifest = redisCache != null
                ? redisCache.getOrLoad(
                        MerchandisingServiceImpl.CACHE_REGION,
                        "manifest:v1",
                        mapType,
                        Duration.ofMinutes(5),
                        merchandisingService::getPublicManifest)
                : merchandisingService.getPublicManifest();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().mustRevalidate())
                .header("Pragma", "no-cache")
                .body(ApiResponse.ok("Merchandising manifest retrieved", manifest));
    }
}
