package com.ebs.biocrop.controller;

import com.ebs.biocrop.common.pagination.PageRequestSupport;
import com.ebs.biocrop.dto.request.CollectionWriteRequest;
import com.ebs.biocrop.dto.request.CollectionPatchRequest;
import com.ebs.biocrop.dto.request.DeleteCollectionsRequest;
import com.ebs.biocrop.dto.request.DeleteSubCollectionsRequest;
import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.dto.response.CollectionResponse;
import com.ebs.biocrop.dto.response.CountedListResponse;
import com.ebs.biocrop.dto.response.PagedResponse;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.security.user.CustomUserDetails;
import com.ebs.biocrop.service.ProductCollectionService;
import com.ebs.biocrop.service.RateLimitGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/admin/collections")
@PreAuthorize("@permissionGuard.hasAny(authentication, 'CATALOG_VIEW', 'CATALOG_MANAGE')")
@Tag(name = "Admin collections", description = "Admin-only merchandising collection management.")
@SecurityRequirement(name = "bearerAuth")
public class AdminProductCollectionController {
    private final ProductCollectionService collections;
    private final RateLimitGuard rateLimitGuard;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ebs.biocrop.repository.ProductCollectionRepository collectionRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ebs.biocrop.service.RedisJsonCache redisCache;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ebs.biocrop.websocket.WebSocketService webSocketService;

    public AdminProductCollectionController(ProductCollectionService collections, RateLimitGuard rateLimitGuard) {
        this.collections = collections;
        this.rateLimitGuard = rateLimitGuard;
    }

    // List all collections
    @GetMapping
    @Operation(summary = "List all merchandising collections")
    public ResponseEntity<ApiResponse<PagedResponse<CollectionResponse>>> listCollections(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        int resolvedPage = PageRequestSupport.resolvePageNumber(page);
        int resolvedSize = PageRequestSupport.resolvePageSize(page, size);
        Page<CollectionResponse> result = collections.listAdmin(active, resolvedPage, resolvedSize);
        return ResponseEntity.ok(ApiResponse.ok("Collections retrieved",
                new PagedResponse<>(result.getContent(), result.getNumber(), result.getSize(),
                        result.getTotalElements(), result.getTotalPages(), result.isFirst(), result.isLast())));
    }

    // Get a collection by ID
    @GetMapping("/{collectionId}")
    @Operation(summary = "Get a collection by ID")
    public ResponseEntity<ApiResponse<CollectionResponse>> getCollectionById(@PathVariable String collectionId) {
        return ResponseEntity.ok(ApiResponse.ok("Collection retrieved", collections.getAdminById(collectionId)));
    }

    // Create a new collection
    @PostMapping
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Create a merchandising collection")
    public ResponseEntity<ApiResponse<CollectionResponse>> createCollection(
            @AuthenticationPrincipal CustomUserDetails admin,
            @Valid @RequestBody CollectionWriteRequest request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 60, Duration.ofMinutes(1));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Collection created", collections.create(request)));
    }

    // Replace an existing collection
    @PutMapping("/{collectionId}")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Replace a collection", description = "Omitted optional fields reset to defaults; omitted subCollections clears the subcollection list.")
    public ResponseEntity<ApiResponse<CollectionResponse>> updateCollection(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @Valid @RequestBody CollectionWriteRequest request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 60, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Collection replaced", collections.replace(collectionId, request)));
    }

    // Partially update an existing collection
    @PatchMapping("/{collectionId}")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Partially update a collection", description = "Only supplied fields change; an empty subCollections list removes all subcollections.")
    public ResponseEntity<ApiResponse<CollectionResponse>> patchCollection(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @Valid @RequestBody CollectionPatchRequest request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 60, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Collection updated", collections.update(collectionId, request)));
    }

    // Add a subcollection to an existing collection
    @PostMapping("/{collectionId}/subcollections")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Add a subcollection to an existing collection")
    public ResponseEntity<ApiResponse<CollectionResponse>> addSubCollection(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @Valid @RequestBody CollectionWriteRequest.SubCollectionInput request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Subcollection added", collections.addSubCollection(collectionId, request)));
    }

    // Upload an image for a collection
    @PostMapping(value = "/{collectionId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Upload or replace a collection image")
    public ResponseEntity<ApiResponse<CollectionResponse>> uploadCollectionImage(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @RequestPart("file") MultipartFile file) {
        rateLimitGuard.enforce("admin-collection-image", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Collection image uploaded", collections.uploadImage(collectionId, file)));
    }

    // Delete a collection image
    @DeleteMapping("/{collectionId}/image")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Delete a collection image")
    public ResponseEntity<ApiResponse<CollectionResponse>> deleteCollectionImage(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId) {
        rateLimitGuard.enforce("admin-collection-image", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Collection image deleted", collections.deleteImage(collectionId)));
    }

    // Upload an image for a subcollection
    @PostMapping(value = "/{collectionId}/subcollections/{subCollectionId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Upload or replace a subcollection image")
    public ResponseEntity<ApiResponse<CollectionResponse>> uploadSubCollectionImage(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @PathVariable String subCollectionId,
            @RequestPart("file") MultipartFile file) {
        rateLimitGuard.enforce("admin-collection-image", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Subcollection image uploaded", collections.uploadSubCollectionImage(collectionId, subCollectionId, file)));
    }

    // Delete a subcollection image
    @DeleteMapping("/{collectionId}/subcollections/{subCollectionId}/image")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Delete a subcollection image")
    public ResponseEntity<ApiResponse<CollectionResponse>> deleteSubCollectionImage(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @PathVariable String subCollectionId) {
        rateLimitGuard.enforce("admin-collection-image", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Subcollection image deleted", collections.deleteSubCollectionImage(collectionId, subCollectionId)));
    }

    public record SubCollectionReorderRequest(List<String> orderedIds) {}

    @PutMapping("/{collectionId}/subcollections/reorder")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Reorder sub-collections within a collection and broadcast live update")
    public ResponseEntity<ApiResponse<CollectionResponse>> reorderSubCollections(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @RequestBody SubCollectionReorderRequest req) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 30, Duration.ofMinutes(1));
        if (req == null || req.orderedIds() == null || req.orderedIds().isEmpty()) {
            throw new AppException("orderedIds is required", HttpStatus.BAD_REQUEST);
        }
        if (collectionRepository == null) {
            throw new AppException("Collection repository unavailable", HttpStatus.SERVICE_UNAVAILABLE);
        }
        com.ebs.biocrop.entity.ProductCollection col = collectionRepository.findById(collectionId)
                .orElseThrow(() -> new com.ebs.biocrop.exception.ResourceNotFoundException("Collection", "id", collectionId));

        List<com.ebs.biocrop.entity.ProductCollection.SubCollection> existing = col.getSubCollections();
        java.util.Map<String, com.ebs.biocrop.entity.ProductCollection.SubCollection> byId = new java.util.LinkedHashMap<>();
        for (var sub : existing) {
            if (sub.getId() != null) byId.put(sub.getId().toHexString(), sub);
        }
        List<com.ebs.biocrop.entity.ProductCollection.SubCollection> reordered = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String id : req.orderedIds()) {
            if (id == null || !seen.add(id.trim())) continue;
            var sub = byId.get(id.trim());
            if (sub != null) reordered.add(sub);
        }
        for (var sub : existing) {
            String sid = sub.getId() != null ? sub.getId().toHexString() : null;
            if (sid == null || !seen.contains(sid)) reordered.add(sub);
        }
        col.setSubCollections(reordered);
        col.setUpdatedAt(java.time.Instant.now());
        collectionRepository.save(col);

        if (redisCache != null) {
            redisCache.invalidateRegionAfterCommit("public-collections");
        }
        if (webSocketService != null) {
            webSocketService.broadcast("collections:updated", java.util.Map.of(
                    "collectionId", collectionId,
                    "action", "SUBCOLLECTIONS_REORDERED",
                    "timestamp", java.time.Instant.now().toString()));
        }
        return ResponseEntity.ok(ApiResponse.ok("Sub-collections reordered", collections.getAdminById(collectionId)));
    }

    // Upload a general image for collections (e.g. while creating)
    @PostMapping(value = "/upload-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Upload general collection/subcollection image returning URL")
    public ResponseEntity<ApiResponse<java.util.Map<String, String>>> uploadGeneralCollectionImage(
            @AuthenticationPrincipal CustomUserDetails admin,
            @RequestPart("file") MultipartFile file) {
        rateLimitGuard.enforce("admin-collection-image", admin.getId(), 30, Duration.ofMinutes(1));
        String url = collections.uploadGeneralImage(file);
        return ResponseEntity.ok(ApiResponse.ok("Image uploaded successfully", java.util.Map.of("url", url, "imageUrl", url)));
    }

    // Permanently delete a single collection or multiple collections (unified single & bulk endpoint)
    @DeleteMapping({"", "/permanent", "/{collectionId}", "/{collectionId}/permanent"})
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Permanently delete one or more collections",
               description = "Delete a single collection via path or body, or delete multiple collections via body with collectionIds.")
    public ResponseEntity<ApiResponse<CountedListResponse<String>>> permanentlyDeleteCollections(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable(required = false) String collectionId,
            @Valid @RequestBody(required = false) DeleteCollectionsRequest request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 30, Duration.ofMinutes(1));
        List<String> targetIds = resolveCollectionIds(collectionId, request != null ? request.collectionIds() : null);
        if (targetIds.isEmpty()) {
            throw new AppException("At least one collection ID is required for permanent deletion", HttpStatus.BAD_REQUEST);
        }
        List<String> deleted = collections.permanentlyDeleteMany(targetIds);
        String message = deleted.size() == 1 ? "Collection permanently deleted" : "Collections permanently deleted";
        return ResponseEntity.ok(ApiResponse.ok(message, CountedListResponse.from(deleted)));
    }

    // Permanently delete a subcollection
    @DeleteMapping("/{collectionId}/subcollections/{subCollectionId}")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Delete one subcollection and remove its product assignments")
    public ResponseEntity<ApiResponse<CountedListResponse<String>>> deleteSubCollection(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @PathVariable String subCollectionId) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Subcollection deleted",
                CountedListResponse.from(collections.deleteSubCollections(collectionId, java.util.List.of(subCollectionId)))));
    }

    // Permanently delete multiple subcollections
    @DeleteMapping("/{collectionId}/subcollections")
    @PreAuthorize("@permissionGuard.has(authentication, 'CATALOG_MANAGE')")
    @Operation(summary = "Delete one or more subcollections and remove their product assignments")
    public ResponseEntity<ApiResponse<CountedListResponse<String>>> deleteSubCollections(
            @AuthenticationPrincipal CustomUserDetails admin,
            @PathVariable String collectionId,
            @Valid @RequestBody DeleteSubCollectionsRequest request) {
        rateLimitGuard.enforce("admin-collection-write", admin.getId(), 30, Duration.ofMinutes(1));
        return ResponseEntity.ok(ApiResponse.ok("Subcollections deleted",
                CountedListResponse.from(collections.deleteSubCollections(collectionId, request.subCollectionIds()))));
    }

    private List<String> resolveCollectionIds(String pathCollectionId, List<String> bodyCollectionIds) {
        Set<String> ids = new LinkedHashSet<>();
        if (pathCollectionId != null && !pathCollectionId.isBlank()) {
            ids.add(pathCollectionId.trim());
        }
        if (bodyCollectionIds != null) {
            for (String id : bodyCollectionIds) {
                if (id != null && !id.isBlank()) {
                    ids.add(id.trim());
                }
            }
        }
        return new ArrayList<>(ids);
    }
}
