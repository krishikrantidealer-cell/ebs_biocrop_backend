package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Independent merchandising placement surface controlling product order,
 * pinning, visibility, and scheduling for a single storefront location
 * (Homepage section, Category, Subcategory, Collection, Subcollection, Brand, Search Boost).
 * Operates completely independently of Product master data and Order lifecycle.
 */
@Document(collection = "merchandising_surfaces")
public class MerchandisingSurface {

    public static final String TYPE_HOME_SECTION = "HOME_SECTION";
    public static final String TYPE_CATEGORY = "CATEGORY";
    public static final String TYPE_SUBCATEGORY = "SUBCATEGORY";
    public static final String TYPE_COLLECTION = "COLLECTION";
    public static final String TYPE_SUBCOLLECTION = "SUBCOLLECTION";
    public static final String TYPE_BRAND = "BRAND";
    public static final String TYPE_SEARCH_BOOST = "SEARCH_BOOST";
    public static final String TYPE_GLOBAL_DEFAULT = "GLOBAL_DEFAULT";

    @Id
    private String id;

    @Indexed(unique = true, name = "uniq_merch_surface_key")
    private String surfaceKey;

    private String surfaceType;
    private String refId;
    private String parentRefId;
    private String title;

    private Boolean sectionEnabled = Boolean.TRUE;
    private Integer sectionOrder = 0;

    private Long publishedVersion = 0L;
    private Long draftVersion = 0L;
    private Boolean hasUnpublishedDraft = Boolean.FALSE;

    private List<PlacementEntry> publishedPlacements = new ArrayList<>();
    private List<PlacementEntry> draftPlacements;

    private String publishedBy;
    private Instant publishedAt;
    private String updatedBy;
    private Instant updatedAt;

    @Version
    private Long version;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSurfaceKey() { return surfaceKey; }
    public void setSurfaceKey(String surfaceKey) { this.surfaceKey = surfaceKey; }

    public String getSurfaceType() { return surfaceType; }
    public void setSurfaceType(String surfaceType) { this.surfaceType = surfaceType; }

    public String getRefId() { return refId; }
    public void setRefId(String refId) { this.refId = refId; }

    public String getParentRefId() { return parentRefId; }
    public void setParentRefId(String parentRefId) { this.parentRefId = parentRefId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public Boolean getSectionEnabled() { return sectionEnabled == null ? Boolean.TRUE : sectionEnabled; }
    public void setSectionEnabled(Boolean sectionEnabled) { this.sectionEnabled = sectionEnabled == null ? Boolean.TRUE : sectionEnabled; }

    public Integer getSectionOrder() { return sectionOrder == null ? 0 : sectionOrder; }
    public void setSectionOrder(Integer sectionOrder) { this.sectionOrder = sectionOrder == null ? 0 : sectionOrder; }

    public Long getPublishedVersion() { return publishedVersion == null ? 0L : publishedVersion; }
    public void setPublishedVersion(Long publishedVersion) { this.publishedVersion = publishedVersion == null ? 0L : publishedVersion; }

    public Long getDraftVersion() { return draftVersion == null ? 0L : draftVersion; }
    public void setDraftVersion(Long draftVersion) { this.draftVersion = draftVersion == null ? 0L : draftVersion; }

    public Boolean getHasUnpublishedDraft() { return hasUnpublishedDraft != null && hasUnpublishedDraft; }
    public void setHasUnpublishedDraft(Boolean hasUnpublishedDraft) { this.hasUnpublishedDraft = Boolean.TRUE.equals(hasUnpublishedDraft); }

    public List<PlacementEntry> getPublishedPlacements() {
        if (publishedPlacements == null) {
            publishedPlacements = new ArrayList<>();
        }
        return publishedPlacements;
    }

    public void setPublishedPlacements(List<PlacementEntry> publishedPlacements) {
        this.publishedPlacements = publishedPlacements == null ? new ArrayList<>() : new ArrayList<>(publishedPlacements);
    }

    public List<PlacementEntry> getDraftPlacements() { return draftPlacements; }
    public void setDraftPlacements(List<PlacementEntry> draftPlacements) {
        this.draftPlacements = draftPlacements == null ? null : new ArrayList<>(draftPlacements);
    }

    public String getPublishedBy() { return publishedBy; }
    public void setPublishedBy(String publishedBy) { this.publishedBy = publishedBy; }

    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant publishedAt) { this.publishedAt = publishedAt; }

    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public static class PlacementEntry {
        private String productId;
        private Integer position;
        private Boolean pinned = Boolean.FALSE;
        private Boolean visible = Boolean.TRUE;
        private Instant startAt;
        private Instant endAt;

        public PlacementEntry() {}

        public PlacementEntry(String productId, int position, boolean pinned, boolean visible, Instant startAt, Instant endAt) {
            this.productId = productId;
            this.position = position;
            this.pinned = pinned;
            this.visible = visible;
            this.startAt = startAt;
            this.endAt = endAt;
        }

        public String getProductId() { return productId; }
        public void setProductId(String productId) { this.productId = productId; }

        public Integer getPosition() { return position == null ? 0 : position; }
        public void setPosition(Integer position) { this.position = position; }

        public Boolean getPinned() { return Boolean.TRUE.equals(pinned); }
        public void setPinned(Boolean pinned) { this.pinned = Boolean.TRUE.equals(pinned); }

        public Boolean getVisible() { return visible == null ? Boolean.TRUE : visible; }
        public void setVisible(Boolean visible) { this.visible = visible == null ? Boolean.TRUE : visible; }

        public Instant getStartAt() { return startAt; }
        public void setStartAt(Instant startAt) { this.startAt = startAt; }

        public Instant getEndAt() { return endAt; }
        public void setEndAt(Instant endAt) { this.endAt = endAt; }

        public PlacementEntry copy() {
            return new PlacementEntry(productId, getPosition(), getPinned(), getVisible(), startAt, endAt);
        }
    }
}
