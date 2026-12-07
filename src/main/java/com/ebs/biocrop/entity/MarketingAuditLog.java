package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;

@Document(collection = "marketing_audit_logs")
public class MarketingAuditLog {
    @Id
    private String id;
    private String actorUserId;
    private String actorRole;
    private String action; // EXPORT_CSV, VIEW_IP, UPDATE_RULES, CREATE_MARKETING_USER
    private String details;
    private Instant createdAt = Instant.now();

    public MarketingAuditLog() {}

    public MarketingAuditLog(String actorUserId, String actorRole, String action, String details) {
        this.actorUserId = actorUserId;
        this.actorRole = actorRole;
        this.action = action;
        this.details = details;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getActorUserId() { return actorUserId; }
    public void setActorUserId(String actorUserId) { this.actorUserId = actorUserId; }

    public String getActorRole() { return actorRole; }
    public void setActorRole(String actorRole) { this.actorRole = actorRole; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
