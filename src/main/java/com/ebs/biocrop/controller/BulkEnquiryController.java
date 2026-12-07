package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.BulkEnquiry;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.BulkEnquiryRepository;
import com.ebs.biocrop.service.RateLimitGuard;
import com.ebs.biocrop.websocket.WebSocketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/bulk-enquiries")
@Tag(name = "Bulk Enquiries", description = "Public Bulk Enquiry submission")
public class BulkEnquiryController {

    @Autowired(required = false)
    private com.ebs.biocrop.service.AttributionPersistenceService attributionPersistenceService;

    private final BulkEnquiryRepository repository;
    private final RateLimitGuard rateLimitGuard;

    @Autowired(required = false)
    private WebSocketService webSocketService;

    public BulkEnquiryController(BulkEnquiryRepository repository, RateLimitGuard rateLimitGuard) {
        this.repository = repository;
        this.rateLimitGuard = rateLimitGuard;
    }

    @PostMapping
    @Operation(summary = "Submit a bulk product enquiry")
    public ResponseEntity<ApiResponse<BulkEnquiry>> submit(
            @RequestBody Map<String, Object> body,
            HttpServletRequest httpRequest) {
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : "unknown";
        rateLimitGuard.enforce("bulk-enquiry-submit", ip, 15, Duration.ofMinutes(5));

        String productName = str(body.get("productName"));
        String packSize = str(body.get("packSize"));
        String quantity = str(body.get("quantity"));
        String customerName = str(body.get("customerName"));
        String customerPhone = str(body.get("customerPhone"));

        if (productName.isEmpty()) throw new AppException("Product name is required", HttpStatus.BAD_REQUEST);
        if (packSize.isEmpty()) throw new AppException("Pack size is required", HttpStatus.BAD_REQUEST);
        if (quantity.isEmpty()) throw new AppException("Quantity is required", HttpStatus.BAD_REQUEST);
        if (customerName.isEmpty()) throw new AppException("Customer name is required", HttpStatus.BAD_REQUEST);
        if (customerPhone.isEmpty()) throw new AppException("Phone number is required", HttpStatus.BAD_REQUEST);

        BulkEnquiry enquiry = new BulkEnquiry();
        enquiry.setProductName(productName);
        enquiry.setPackSize(packSize);
        enquiry.setQuantity(quantity);
        enquiry.setCustomerName(customerName);
        enquiry.setCustomerPhone(customerPhone);
        enquiry.setStatus("NEW");
        Instant now = Instant.now();
        enquiry.setCreatedAt(now);
        enquiry.setUpdatedAt(now);

        BulkEnquiry saved = repository.save(enquiry);
        if (attributionPersistenceService != null) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> attr = body.get("attribution") instanceof Map
                        ? (Map<String, Object>) body.get("attribution")
                        : null;
                var summary = attributionPersistenceService.bindLeadAttribution(
                        "BULK_ENQUIRY", saved.getId(), null, attr, httpRequest);
                if (summary != null) {
                    saved.setAttributionSummary(summary);
                    saved = repository.save(saved);
                }
            } catch (Exception ignored) {}
        }
        if (webSocketService != null) {
            try {
                webSocketService.sendToRole("ROLE_ADMIN", "bulk_enquiry:created", saved);
                webSocketService.sendToRole("ROLE_SALES_AGENT", "bulk_enquiry:created", saved);
                webSocketService.sendToRole("ROLE_MARKETING", "bulk_enquiry:created", saved);
            } catch (Exception ignored) {}
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Bulk enquiry submitted successfully", saved));
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }
}
