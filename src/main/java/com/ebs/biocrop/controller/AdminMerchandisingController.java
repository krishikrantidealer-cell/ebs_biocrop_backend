package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.security.user.CustomUserDetails;
import com.ebs.biocrop.service.MerchandisingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/merchandising")
@PreAuthorize("@permissionGuard.hasAny(authentication, 'CATALOG_VIEW', 'CATALOG_MANAGE')")
@Tag(name = "Admin Merchandising", description = "Centralized product placement, ordering, draft/publish, and rollback management.")
@SecurityRequirement(name = "bearerAuth")
public class AdminMerchandisingController {
    private final MerchandisingService merchandisingService;

    public AdminMerchandisingController(MerchandisingService merchandisingService) {
        this.merchandisingService = merchandisingService;
    }

    @GetMapping("/surfaces")
    @Operation(summary = "List all auto-discovered and custom storefront display surfaces")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listSurfaces() {
        return ResponseEntity.ok(ApiResponse.ok("Surfaces retrieved", merchandisingService.listSurfaces()));
    }

    @GetMapping("/surfaces/detail")
    @Operation(summary = "Get surface placements hydrated with product previews (query param surfaceKey avoids slash/colon encoding issues)")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSurfaceDetail(
            @RequestParam String surfaceKey,
            @RequestParam(defaultValue = "draft") String mode) {
        return ResponseEntity.ok(ApiResponse.ok("Surface retrieved", merchandisingService.getSurfaceDetail(surfaceKey, mode)));
    }

    @PutMapping("/surfaces/draft")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Save draft product placements for a surface with optimistic locking")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveDraft(
            @RequestParam String surfaceKey,
            @RequestBody Map<String, Object> request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        String actorName = user != null ? user.getUsername() : "Admin";
        return ResponseEntity.ok(ApiResponse.ok("Draft saved", merchandisingService.saveDraft(surfaceKey, request, actorId, actorName)));
    }

    @PostMapping("/surfaces/publish")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Publish surface placements live, create snapshot, invalidate Redis, and broadcast WS")
    public ResponseEntity<ApiResponse<Map<String, Object>>> publish(
            @RequestParam String surfaceKey,
            @RequestBody(required = false) Map<String, Object> request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        String actorName = user != null ? user.getUsername() : "Admin";
        return ResponseEntity.ok(ApiResponse.ok("Merchandising published live", merchandisingService.publish(surfaceKey, request, actorId, actorName)));
    }

    @DeleteMapping("/surfaces/draft")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Discard unpublished draft for a surface")
    public ResponseEntity<ApiResponse<Map<String, Object>>> discardDraft(
            @RequestParam String surfaceKey,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        return ResponseEntity.ok(ApiResponse.ok("Draft discarded", merchandisingService.discardDraft(surfaceKey, actorId)));
    }

    @PatchMapping("/surfaces/visibility")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Enable/disable a surface section or update its sectionOrder")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateVisibility(
            @RequestParam String surfaceKey,
            @RequestBody Map<String, Object> request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        Boolean enabled = request.get("sectionEnabled") instanceof Boolean b ? b : null;
        Integer order = request.get("sectionOrder") instanceof Number n ? n.intValue() : null;
        return ResponseEntity.ok(ApiResponse.ok("Surface visibility updated",
                merchandisingService.updateVisibility(surfaceKey, enabled, order, actorId)));
    }

    @GetMapping("/surfaces/snapshots")
    @Operation(summary = "List last 20 published snapshots for a surface")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listSnapshots(@RequestParam String surfaceKey) {
        return ResponseEntity.ok(ApiResponse.ok("Snapshots retrieved", merchandisingService.listSnapshots(surfaceKey)));
    }

    @PostMapping("/surfaces/revert/{version}")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Restore a historical snapshot to draft or publish immediately")
    public ResponseEntity<ApiResponse<Map<String, Object>>> revertSnapshot(
            @RequestParam String surfaceKey,
            @PathVariable long version,
            @RequestParam(defaultValue = "false") boolean publishNow,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        String actorName = user != null ? user.getUsername() : "Admin";
        return ResponseEntity.ok(ApiResponse.ok("Snapshot restored",
                merchandisingService.revertToSnapshot(surfaceKey, version, publishNow, actorId, actorName)));
    }

    @PostMapping("/bulk-place")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Add or remove products across multiple website surfaces simultaneously")
    public ResponseEntity<ApiResponse<Map<String, Object>>> bulkPlace(
            @RequestBody Map<String, Object> request,
            @AuthenticationPrincipal CustomUserDetails user) {
        String actorId = user != null ? user.getId() : "system";
        String actorName = user != null ? user.getUsername() : "Admin";
        return ResponseEntity.ok(ApiResponse.ok("Bulk placement updated", merchandisingService.bulkPlace(request, actorId, actorName)));
    }

    @GetMapping("/products/{productId}/placements")
    @Operation(summary = "List every surface where a product is currently published and its position")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getProductPlacements(@PathVariable String productId) {
        return ResponseEntity.ok(ApiResponse.ok("Product placements retrieved", merchandisingService.getProductPlacements(productId)));
    }
}
