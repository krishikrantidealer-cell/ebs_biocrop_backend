package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.PartnerLead;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.LeadAttributionRepository;
import com.ebs.biocrop.repository.PartnerLeadRepository;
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
@RequestMapping("/api/v1/admin/partner-leads")
@Tag(name = "Admin Partner Leads", description = "Manage Be a Partner inquiries in Seller Hub")
public class AdminPartnerLeadController {

    private static final Set<String> VALID_STATUSES = Set.of("NEW", "CONTACTED", "APPROVED", "REJECTED");
    private final PartnerLeadRepository repository;
    private final LeadAttributionRepository leadAttributionRepository;

    public AdminPartnerLeadController(
            PartnerLeadRepository repository,
            LeadAttributionRepository leadAttributionRepository) {
        this.repository = repository;
        this.leadAttributionRepository = leadAttributionRepository;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "List all partner leads newest first")
    public ResponseEntity<ApiResponse<List<PartnerLead>>> list() {
        return ResponseEntity.ok(ApiResponse.ok("Partner leads retrieved", repository.findAllByOrderByCreatedAtDesc()));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "Update partner lead status or notes")
    public ResponseEntity<ApiResponse<PartnerLead>> update(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        PartnerLead lead = repository.findById(id)
                .orElseThrow(() -> new AppException("Partner lead not found", HttpStatus.NOT_FOUND));
        if (body.containsKey("status") && body.get("status") != null) {
            String nextStatus = String.valueOf(body.get("status")).trim().toUpperCase();
            if (!VALID_STATUSES.contains(nextStatus)) {
                throw new AppException("Invalid status: " + nextStatus, HttpStatus.BAD_REQUEST);
            }
            lead.setStatus(nextStatus);
        }
        if (body.containsKey("notes")) {
            lead.setNotes(body.get("notes") == null ? "" : String.valueOf(body.get("notes")).trim());
        }
        lead.setUpdatedAt(Instant.now());
        return ResponseEntity.ok(ApiResponse.ok("Partner lead updated", repository.save(lead)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @permissionGuard.hasAny(authentication, 'USERS_SELLERS_VIEW', 'LEADS_VIEW', 'LEADS_MANAGE')")
    @Operation(summary = "Delete a partner lead")
    public ResponseEntity<ApiResponse<Map<String, Object>>> delete(@PathVariable String id) {
        if (!repository.existsById(id)) {
            throw new AppException("Partner lead not found", HttpStatus.NOT_FOUND);
        }
        repository.deleteById(id);
        leadAttributionRepository.findByLeadTypeAndLeadId("PARTNER_LEAD", id)
                .ifPresent(leadAttributionRepository::delete);
        return ResponseEntity.ok(ApiResponse.ok("Partner lead deleted", Map.of("id", id)));
    }
}
