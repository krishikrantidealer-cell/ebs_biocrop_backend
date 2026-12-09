package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.BulkEnquiry;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.BulkEnquiryRepository;
import com.ebs.biocrop.repository.LeadAttributionRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/admin/bulk-enquiries")
@Tag(name = "Admin Bulk Enquiries", description = "Manage Bulk Enquiries in Seller Hub")
public class AdminBulkEnquiryController {

    private static final Set<String> VALID_STATUSES = Set.of("NEW", "CONTACTED", "QUOTED", "CLOSED");
    private final BulkEnquiryRepository repository;
    private final LeadAttributionRepository leadAttributionRepository;

    public AdminBulkEnquiryController(
            BulkEnquiryRepository repository,
            LeadAttributionRepository leadAttributionRepository) {
        this.repository = repository;
        this.leadAttributionRepository = leadAttributionRepository;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "List all bulk enquiries newest first")
    public ResponseEntity<ApiResponse<List<BulkEnquiry>>> list() {
        return ResponseEntity.ok(ApiResponse.ok("Bulk enquiries retrieved", repository.findAllByOrderByCreatedAtDesc()));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "Update bulk enquiry status or notes")
    public ResponseEntity<ApiResponse<BulkEnquiry>> update(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        BulkEnquiry enquiry = repository.findById(id)
                .orElseThrow(() -> new AppException("Bulk enquiry not found", HttpStatus.NOT_FOUND));
        if (body.containsKey("status") && body.get("status") != null) {
            String nextStatus = String.valueOf(body.get("status")).trim().toUpperCase();
            if (!VALID_STATUSES.contains(nextStatus)) {
                throw new AppException("Invalid status: " + nextStatus, HttpStatus.BAD_REQUEST);
            }
            enquiry.setStatus(nextStatus);
        }
        if (body.containsKey("notes")) {
            enquiry.setNotes(body.get("notes") == null ? "" : String.valueOf(body.get("notes")).trim());
        }
        enquiry.setUpdatedAt(Instant.now());
        return ResponseEntity.ok(ApiResponse.ok("Bulk enquiry updated", repository.save(enquiry)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "Delete a bulk enquiry")
    public ResponseEntity<ApiResponse<Map<String, Object>>> delete(@PathVariable String id) {
        if (!repository.existsById(id)) {
            throw new AppException("Bulk enquiry not found", HttpStatus.NOT_FOUND);
        }
        repository.deleteById(id);
        leadAttributionRepository.findByLeadTypeAndLeadId("BULK_ENQUIRY", id)
                .ifPresent(leadAttributionRepository::delete);
        return ResponseEntity.ok(ApiResponse.ok("Bulk enquiry deleted", Map.of("id", id)));
    }
}
