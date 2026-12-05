package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable historical snapshot created whenever a MerchandisingSurface is published,
 * allowing one-click rollback / restore in the Admin Panel.
 */
@Document(collection = "merchandising_snapshots")
public class MerchandisingSnapshot {

    @Id
    private String id;

    private String surfaceKey;
    private Long publishedVersion;
    private List<MerchandisingSurface.PlacementEntry> placements = new ArrayList<>();
    private String publishedBy;
    private String publishedByName;
    private String note;
    private Instant createdAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSurfaceKey() { return surfaceKey; }
    public void setSurfaceKey(String surfaceKey) { this.surfaceKey = surfaceKey; }

    public Long getPublishedVersion() { return publishedVersion == null ? 0L : publishedVersion; }
    public void setPublishedVersion(Long publishedVersion) { this.publishedVersion = publishedVersion; }

    public List<MerchandisingSurface.PlacementEntry> getPlacements() {
        if (placements == null) {
            placements = new ArrayList<>();
        }
        return placements;
    }

    public void setPlacements(List<MerchandisingSurface.PlacementEntry> placements) {
        this.placements = placements == null ? new ArrayList<>() : new ArrayList<>(placements);
    }

    public String getPublishedBy() { return publishedBy; }
    public void setPublishedBy(String publishedBy) { this.publishedBy = publishedBy; }

    public String getPublishedByName() { return publishedByName; }
    public void setPublishedByName(String publishedByName) { this.publishedByName = publishedByName; }

    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
