package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.entity.PartnerLead;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.PartnerLeadRepository;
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
@RequestMapping("/api/v1/partner-leads")
@Tag(name = "Partner Leads", description = "Public Be a Partner inquiry submission")
public class PartnerLeadController {

    @Autowired(required = false)
    private com.ebs.biocrop.service.AttributionPersistenceService attributionPersistenceService;

    private final PartnerLeadRepository repository;
    private final RateLimitGuard rateLimitGuard;

    @Autowired(required = false)
    private WebSocketService webSocketService;

    public PartnerLeadController(PartnerLeadRepository repository, RateLimitGuard rateLimitGuard) {
        this.repository = repository;
        this.rateLimitGuard = rateLimitGuard;
    }

    @PostMapping
    @Operation(summary = "Submit a Be a Partner inquiry")
    public ResponseEntity<ApiResponse<PartnerLead>> submit(
            @RequestBody Map<String, Object> body,
            HttpServletRequest httpRequest) {
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : "unknown";
        rateLimitGuard.enforce("partner-lead-submit", ip, 10, Duration.ofMinutes(5));

        String name = str(body.get("name"));
        String phone = str(body.get("phone"));
        String email = str(body.get("email"));
        String city = str(body.get("city"));
        String state = str(body.get("state"));
        String pincode = str(body.get("pincode"));
        String country = str(body.get("country"));
        String companyName = str(body.get("companyName"));
        String webAddress = str(body.get("webAddress"));
        String activities = str(body.get("companyActivities"));

        if (name.isEmpty()) throw new AppException("Name is required", HttpStatus.BAD_REQUEST);
        if (phone.isEmpty()) throw new AppException("Phone number is required", HttpStatus.BAD_REQUEST);
        if (email.isEmpty()) throw new AppException("Email is required", HttpStatus.BAD_REQUEST);
        if (state.isEmpty()) throw new AppException("State is required", HttpStatus.BAD_REQUEST);
        if (city.isEmpty()) throw new AppException("City is required", HttpStatus.BAD_REQUEST);
        if (pincode.isEmpty()) throw new AppException("Pin code is required", HttpStatus.BAD_REQUEST);
        if (companyName.isEmpty()) throw new AppException("Company name is required", HttpStatus.BAD_REQUEST);

        PartnerLead lead = new PartnerLead();
        lead.setName(name);
        lead.setPhone(phone);
        lead.setEmail(email);
        lead.setCity(city);
        lead.setState(state);
        lead.setPincode(pincode);
        lead.setCountry(country.isEmpty() ? "India" : country);
        lead.setCompanyName(companyName);
        lead.setWebAddress(webAddress);
        lead.setCompanyActivities(activities);
        lead.setSellerType(str(body.get("sellerType")));
        lead.setProductCategories(str(body.get("productCategories")));
        lead.setApproxSkuCount(str(body.get("approxSkuCount")));
        lead.setGstNumber(str(body.get("gstNumber")).toUpperCase());
        lead.setLicenseType(str(body.get("licenseType")));
        lead.setStatus("NEW");
        Instant now = Instant.now();
        lead.setCreatedAt(now);
        lead.setUpdatedAt(now);

        PartnerLead saved = repository.save(lead);
        if (attributionPersistenceService != null) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> attr = body.get("attribution") instanceof Map
                        ? (Map<String, Object>) body.get("attribution")
                        : null;
                var summary = attributionPersistenceService.bindLeadAttribution(
                        "PARTNER_LEAD", saved.getId(), null, attr, httpRequest);
                if (summary != null) {
                    saved.setAttributionSummary(summary);
                    saved = repository.save(saved);
                }
            } catch (Exception ignored) {}
        }
        if (webSocketService != null) {
            try {
                webSocketService.sendToRole("ROLE_ADMIN", "partner_lead:created", saved);
                webSocketService.sendToRole("ROLE_SALES_AGENT", "partner_lead:created", saved);
                webSocketService.sendToRole("ROLE_MARKETING", "partner_lead:created", saved);
            } catch (Exception ignored) {}
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Partner inquiry submitted successfully", saved));
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }
}
