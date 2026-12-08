package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.entity.Category;
import com.ebs.biocrop.entity.MerchandisingSnapshot;
import com.ebs.biocrop.entity.MerchandisingSurface;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.ProductCollection;
import com.ebs.biocrop.entity.ProductImage;
import com.ebs.biocrop.entity.ProductVariant;
import com.ebs.biocrop.entity.User;
import com.ebs.biocrop.entity.enums.UserRole;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.CategoryRepository;
import com.ebs.biocrop.repository.MerchandisingSnapshotRepository;
import com.ebs.biocrop.repository.MerchandisingSurfaceRepository;
import com.ebs.biocrop.repository.ProductCollectionRepository;
import com.ebs.biocrop.repository.UserRepository;
import com.ebs.biocrop.service.GcsImageStorageService;
import com.ebs.biocrop.service.MerchandisingService;
import com.ebs.biocrop.service.RedisJsonCache;
import com.ebs.biocrop.websocket.WebSocketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MerchandisingServiceImpl implements MerchandisingService {
    private static final Logger log = LoggerFactory.getLogger(MerchandisingServiceImpl.class);
    public static final String CACHE_REGION = "public-merchandising";
    public static final String SURFACE_HOME_BRANDS = "home:brands";
    private static final int MAX_SNAPSHOTS_PER_SURFACE = 20;

    private final MerchandisingSurfaceRepository surfaceRepository;
    private final MerchandisingSnapshotRepository snapshotRepository;
    private final CategoryRepository categoryRepository;
    private final ProductCollectionRepository collectionRepository;
    private final MongoTemplate mongoTemplate;

    @Autowired(required = false)
    private RedisJsonCache redisCache;

    @Autowired(required = false)
    private WebSocketService webSocketService;

    @Autowired(required = false)
    private GcsImageStorageService imageStorage;

    @Autowired(required = false)
    private UserRepository userRepository;

    public MerchandisingServiceImpl(
            MerchandisingSurfaceRepository surfaceRepository,
            MerchandisingSnapshotRepository snapshotRepository,
            CategoryRepository categoryRepository,
            ProductCollectionRepository collectionRepository,
            MongoTemplate mongoTemplate) {
        this.surfaceRepository = surfaceRepository;
        this.snapshotRepository = snapshotRepository;
        this.categoryRepository = categoryRepository;
        this.collectionRepository = collectionRepository;
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public Map<String, Object> getPublicManifest() {
        Instant now = Instant.now();
        List<MerchandisingSurface> all = surfaceRepository.findAll();
        Map<String, Object> surfacesMap = new LinkedHashMap<>();
        long maxVersion = 0L;

        for (MerchandisingSurface s : all) {
            if (s.getSurfaceKey() == null || s.getSurfaceKey().isBlank()) continue;
            long ver = s.getPublishedVersion();
            if (ver > maxVersion) maxVersion = ver;

            List<Map<String, Object>> activeItems = new ArrayList<>();
            int pos = 1;
            for (MerchandisingSurface.PlacementEntry entry : s.getPublishedPlacements()) {
                if (entry == null || entry.getProductId() == null || entry.getProductId().isBlank()) continue;
                if (!Boolean.TRUE.equals(entry.getVisible())) continue;
                if (entry.getStartAt() != null && now.isBefore(entry.getStartAt())) continue;
                if (entry.getEndAt() != null && now.isAfter(entry.getEndAt())) continue;

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("productId", entry.getProductId());
                item.put("position", pos++);
                if (Boolean.TRUE.equals(entry.getPinned())) {
                    item.put("pinned", true);
                }
                activeItems.add(item);
            }

            Map<String, Object> entryMap = new LinkedHashMap<>();
            entryMap.put("sectionEnabled", s.getSectionEnabled());
            entryMap.put("sectionOrder", s.getSectionOrder());
            entryMap.put("publishedVersion", ver);
            entryMap.put("items", activeItems);
            surfacesMap.put(s.getSurfaceKey(), entryMap);
        }

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("version", maxVersion);
        manifest.put("generatedAt", now.toString());
        manifest.put("surfaces", surfacesMap);
        return manifest;
    }

    @Override
    public List<Map<String, Object>> listSurfaces() {
        Map<String, MerchandisingSurface> persistedByKey = new HashMap<>();
        for (MerchandisingSurface s : surfaceRepository.findAll()) {
            if (s.getSurfaceKey() != null) {
                persistedByKey.put(s.getSurfaceKey(), s);
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();

        // 1. Built-in Homepage & Global slots
        addDiscoveredSurface(result, seenKeys, persistedByKey,
                "global:default", MerchandisingSurface.TYPE_GLOBAL_DEFAULT, null, null,
                "All Products (Global Default)", "Global & Search", 1, "");
        addDiscoveredSurface(result, seenKeys, persistedByKey,
                "search:boost", MerchandisingSurface.TYPE_SEARCH_BOOST, null, null,
                "Search Results (Boosted / Pinned)", "Global & Search", 2, "");
        addDiscoveredSurface(result, seenKeys, persistedByKey,
                "pdp:recommended", MerchandisingSurface.TYPE_HOME_SECTION, null, null,
                "Product Detail → Recommended", "Global & Search", 3, "");
        addDiscoveredSurface(result, seenKeys, persistedByKey,
                SURFACE_HOME_BRANDS, MerchandisingSurface.TYPE_HOME_SECTION, "brands", null,
                "Shop by Brands (Brand Order)", "Homepage Sections", 5, "");

        // 2. Collections & Sub-Collections (includes Best Sellers, New Arrivals, B1G1, Bulk, Crop, Disease, Pest)
        List<ProductCollection> collections = collectionRepository.findAll();
        collections.sort(Comparator
                .comparing((ProductCollection c) -> c.getPriority() == null ? 0 : c.getPriority())
                .thenComparing(c -> c.getName() == null ? "" : c.getName(), String.CASE_INSENSITIVE_ORDER));
        int colOrder = 10;
        for (ProductCollection col : collections) {
            if (col.getId() == null) continue;
            String slug = col.getSlug() == null ? "" : col.getSlug().toLowerCase(Locale.ROOT);
            boolean isHomeCol = slug.contains("best") || slug.contains("fav")
                    || slug.contains("new-arrival") || slug.contains("buy-1") || slug.contains("b1g1")
                    || slug.contains("bulk") || slug.contains("seasonal");
            String group = isHomeCol ? "Homepage Sections" : "Collections";
            addDiscoveredSurface(result, seenKeys, persistedByKey,
                    "collection:" + col.getId(), MerchandisingSurface.TYPE_COLLECTION, col.getId(), null,
                    col.getName(), group, colOrder++, col.getImage());

            if (col.getSubCollections() != null) {
                int subOrder = 1;
                for (ProductCollection.SubCollection sub : col.getSubCollections()) {
                    if (sub == null || sub.getId() == null) continue;
                    String subId = sub.getId().toHexString();
                    addDiscoveredSurface(result, seenKeys, persistedByKey,
                            "subcollection:" + col.getId() + ":" + subId,
                            MerchandisingSurface.TYPE_SUBCOLLECTION, subId, col.getId(),
                            col.getName() + " → " + sub.getName(), "Sub-Collections", subOrder++, sub.getImage());
                }
            }
        }

        // 3. Categories & Subcategories (active only, matching CategoryServiceImpl)
        List<Category> categories = new ArrayList<>(categoryRepository.findAll().stream()
                .filter(c -> c != null && !Boolean.FALSE.equals(c.getIsActive()))
                .toList());
        Map<String, Category> catById = new HashMap<>();
        for (Category c : categories) {
            if (c.getId() != null) catById.put(c.getId(), c);
        }
        categories.sort(Comparator
                .comparing((Category c) -> c.getLevel() == null ? 0 : c.getLevel())
                .thenComparing(c -> c.getSortOrder() == null ? 0 : c.getSortOrder())
                .thenComparing(c -> c.getName() == null ? "" : c.getName(), String.CASE_INSENSITIVE_ORDER));
        int catOrder = 1;
        for (Category cat : categories) {
            if (cat.getId() == null) continue;
            int level = cat.getLevel() == null ? 0 : cat.getLevel();
            if (level == 0) {
                addDiscoveredSurface(result, seenKeys, persistedByKey,
                        "category:" + cat.getId(), MerchandisingSurface.TYPE_CATEGORY, cat.getId(), null,
                        cat.getName(), "Categories", catOrder++, cat.getIconUrl());
            } else {
                Category parent = cat.getParentId() != null ? catById.get(cat.getParentId()) : null;
                String title = parent != null ? (parent.getName() + " → " + cat.getName()) : cat.getName();
                addDiscoveredSurface(result, seenKeys, persistedByKey,
                        "subcategory:" + cat.getId(), MerchandisingSurface.TYPE_SUBCATEGORY, cat.getId(), cat.getParentId(),
                        title, "Sub-Categories", catOrder++, cat.getIconUrl());
            }
        }

        // 4. Brands (canonical partner brands matching Shop by Brands)
        Map<String, Map<String, Object>> partnerBrands = loadActivePartnerBrands();
        List<Map<String, Object>> sortedBrands = new ArrayList<>(partnerBrands.values());
        sortedBrands.sort(Comparator.comparing(
                r -> String.valueOf(r.get("title")), String.CASE_INSENSITIVE_ORDER));
        int brandOrder = 1;
        for (Map<String, Object> b : sortedBrands) {
            String slug = String.valueOf(b.get("slug"));
            String title = String.valueOf(b.get("title"));
            String img = b.get("imageUrl") != null ? String.valueOf(b.get("imageUrl")) : "";
            addDiscoveredSurface(result, seenKeys, persistedByKey,
                    "brand:" + slug, MerchandisingSurface.TYPE_BRAND, slug, null,
                    title, "Brands", brandOrder++, img);
        }

        // 5. Any custom persisted surfaces not covered above
        for (MerchandisingSurface s : persistedByKey.values()) {
            if (!seenKeys.contains(s.getSurfaceKey())) {
                addDiscoveredSurface(result, seenKeys, persistedByKey,
                        s.getSurfaceKey(), s.getSurfaceType(), s.getRefId(), s.getParentRefId(),
                        s.getTitle() != null ? s.getTitle() : s.getSurfaceKey(), "Custom Sections", s.getSectionOrder(), "");
            }
        }

        return result;
    }

    @Override
    public Map<String, Object> getSurfaceDetail(String surfaceKey, String mode) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSurface persisted = surfaceRepository.findBySurfaceKey(key).orElse(null);

        boolean useDraft = !"published".equalsIgnoreCase(mode);
        if (SURFACE_HOME_BRANDS.equals(key)) {
            return buildBrandSurfaceDetail(key, persisted, useDraft);
        }

        List<MerchandisingSurface.PlacementEntry> activeList;
        boolean isSeededFromCatalog = false;

        if (persisted != null) {
            if (useDraft && persisted.getHasUnpublishedDraft() && persisted.getDraftPlacements() != null) {
                activeList = persisted.getDraftPlacements();
            } else {
                activeList = persisted.getPublishedPlacements();
            }
        } else {
            // Seed initial preview from existing catalog matching this surface so admin doesn't start blank
            activeList = seedPlacementsFromCatalog(key);
            isSeededFromCatalog = true;
        }

        // Batch-load all referenced products in ONE MongoDB query (zero N+1)
        List<String> productIds = activeList.stream()
                .map(MerchandisingSurface.PlacementEntry::getProductId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<String, Product> productMap = new HashMap<>();
        if (!productIds.isEmpty()) {
            List<Product> found = mongoTemplate.find(
                    Query.query(Criteria.where("_id").in(productIds)),
                    Product.class);
            for (Product p : found) {
                if (p.getId() != null) productMap.put(p.getId(), p);
            }
        }

        List<Map<String, Object>> hydratedItems = new ArrayList<>();
        int pos = 1;
        for (MerchandisingSurface.PlacementEntry entry : activeList) {
            Product p = productMap.get(entry.getProductId());
            if (p == null || Boolean.TRUE.equals(p.getIsDeleted())) continue;
            hydratedItems.add(toHydratedPlacement(entry, p, pos++));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("surfaceKey", key);
        out.put("surfaceType", persisted != null ? persisted.getSurfaceType() : inferType(key));
        out.put("title", persisted != null && persisted.getTitle() != null ? persisted.getTitle() : key);
        out.put("sectionEnabled", persisted == null || Boolean.TRUE.equals(persisted.getSectionEnabled()));
        out.put("sectionOrder", persisted == null ? 0 : persisted.getSectionOrder());
        out.put("version", persisted == null ? 0L : (persisted.getVersion() == null ? 0L : persisted.getVersion()));
        out.put("publishedVersion", persisted == null ? 0L : persisted.getPublishedVersion());
        out.put("draftVersion", persisted == null ? 0L : persisted.getDraftVersion());
        out.put("hasUnpublishedDraft", persisted != null && Boolean.TRUE.equals(persisted.getHasUnpublishedDraft()));
        out.put("isSeededFromCatalog", isSeededFromCatalog);
        out.put("publishedAt", persisted != null && persisted.getPublishedAt() != null ? persisted.getPublishedAt().toString() : null);
        out.put("updatedAt", persisted != null && persisted.getUpdatedAt() != null ? persisted.getUpdatedAt().toString() : null);
        out.put("placements", hydratedItems);
        out.put("count", hydratedItems.size());
        return out;
    }

    @Override
    public Map<String, Object> saveDraft(String surfaceKey, Map<String, Object> request, String actorId, String actorName) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSurface surface = getOrCreateSurface(key, request);
        checkOptimisticVersion(surface, request);

        List<MerchandisingSurface.PlacementEntry> normalized = parseAndValidatePlacements(request);
        surface.setDraftPlacements(normalized);
        surface.setDraftVersion(surface.getDraftVersion() + 1);
        surface.setHasUnpublishedDraft(true);
        surface.setUpdatedBy(actorId);
        surface.setUpdatedAt(Instant.now());

        MerchandisingSurface saved = saveWithConflictCheck(surface);
        broadcastAdminDraftEvent(saved, actorId, actorName);
        return getSurfaceDetail(key, "draft");
    }

    @Override
    public Map<String, Object> publish(String surfaceKey, Map<String, Object> request, String actorId, String actorName) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSurface surface = getOrCreateSurface(key, request);
        checkOptimisticVersion(surface, request);

        List<MerchandisingSurface.PlacementEntry> toPublish;
        if (request != null && request.containsKey("placements")) {
            toPublish = parseAndValidatePlacements(request);
        } else if (surface.getHasUnpublishedDraft() && surface.getDraftPlacements() != null) {
            toPublish = surface.getDraftPlacements().stream()
                    .map(MerchandisingSurface.PlacementEntry::copy)
                    .toList();
        } else {
            toPublish = surface.getPublishedPlacements();
        }

        // Normalize contiguous 1-based positions
        List<MerchandisingSurface.PlacementEntry> normalized = normalizePositions(toPublish);
        long nextPubVersion = surface.getPublishedVersion() + 1;
        Instant now = Instant.now();

        surface.setPublishedPlacements(normalized);
        surface.setDraftPlacements(null);
        surface.setHasUnpublishedDraft(false);
        surface.setPublishedVersion(nextPubVersion);
        surface.setDraftVersion(nextPubVersion);
        surface.setPublishedBy(actorId);
        surface.setPublishedAt(now);
        surface.setUpdatedBy(actorId);
        surface.setUpdatedAt(now);

        MerchandisingSurface saved = saveWithConflictCheck(surface);

        // Save immutable snapshot & prune > 20
        MerchandisingSnapshot snap = new MerchandisingSnapshot();
        snap.setSurfaceKey(key);
        snap.setPublishedVersion(nextPubVersion);
        snap.setPlacements(normalized);
        snap.setPublishedBy(actorId);
        snap.setPublishedByName(actorName != null ? actorName : "Admin");
        snap.setNote(request != null && request.get("note") != null ? String.valueOf(request.get("note")) : null);
        snap.setCreatedAt(now);
        snapshotRepository.save(snap);
        pruneSnapshots(key);

        invalidateAndBroadcastPublish(saved);
        return getSurfaceDetail(key, "published");
    }

    @Override
    public Map<String, Object> discardDraft(String surfaceKey, String actorId) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSurface surface = surfaceRepository.findBySurfaceKey(key).orElse(null);
        if (surface != null) {
            surface.setDraftPlacements(null);
            surface.setHasUnpublishedDraft(false);
            surface.setUpdatedBy(actorId);
            surface.setUpdatedAt(Instant.now());
            saveWithConflictCheck(surface);
        }
        return getSurfaceDetail(key, "published");
    }

    @Override
    public Map<String, Object> updateVisibility(String surfaceKey, Boolean sectionEnabled, Integer sectionOrder, String actorId) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSurface surface = getOrCreateSurface(key, null);
        if (sectionEnabled != null) {
            surface.setSectionEnabled(sectionEnabled);
        }
        if (sectionOrder != null) {
            surface.setSectionOrder(sectionOrder);
        }
        surface.setUpdatedBy(actorId);
        surface.setUpdatedAt(Instant.now());
        MerchandisingSurface saved = saveWithConflictCheck(surface);
        invalidateAndBroadcastPublish(saved);
        return getSurfaceDetail(key, "draft");
    }

    @Override
    public List<Map<String, Object>> listSnapshots(String surfaceKey) {
        String key = normalizeSurfaceKey(surfaceKey);
        return snapshotRepository.findBySurfaceKeyOrderByPublishedVersionDesc(key).stream()
                .map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", s.getId());
                    m.put("surfaceKey", s.getSurfaceKey());
                    m.put("publishedVersion", s.getPublishedVersion());
                    m.put("itemCount", s.getPlacements().size());
                    m.put("publishedBy", s.getPublishedBy());
                    m.put("publishedByName", s.getPublishedByName());
                    m.put("note", s.getNote());
                    m.put("createdAt", s.getCreatedAt() != null ? s.getCreatedAt().toString() : null);
                    return m;
                })
                .toList();
    }

    @Override
    public Map<String, Object> revertToSnapshot(String surfaceKey, long targetVersion, boolean publishNow, String actorId, String actorName) {
        String key = normalizeSurfaceKey(surfaceKey);
        MerchandisingSnapshot snap = snapshotRepository.findBySurfaceKeyAndPublishedVersion(key, targetVersion)
                .orElseThrow(() -> new AppException("Snapshot version v" + targetVersion + " not found", HttpStatus.NOT_FOUND));

        MerchandisingSurface surface = getOrCreateSurface(key, null);
        List<MerchandisingSurface.PlacementEntry> restored = snap.getPlacements().stream()
                .map(MerchandisingSurface.PlacementEntry::copy)
                .toList();

        if (publishNow) {
            long nextPubVersion = surface.getPublishedVersion() + 1;
            Instant now = Instant.now();
            surface.setPublishedPlacements(restored);
            surface.setDraftPlacements(null);
            surface.setHasUnpublishedDraft(false);
            surface.setPublishedVersion(nextPubVersion);
            surface.setDraftVersion(nextPubVersion);
            surface.setPublishedBy(actorId);
            surface.setPublishedAt(now);
            surface.setUpdatedBy(actorId);
            surface.setUpdatedAt(now);
            MerchandisingSurface saved = saveWithConflictCheck(surface);

            MerchandisingSnapshot newSnap = new MerchandisingSnapshot();
            newSnap.setSurfaceKey(key);
            newSnap.setPublishedVersion(nextPubVersion);
            newSnap.setPlacements(restored);
            newSnap.setPublishedBy(actorId);
            newSnap.setPublishedByName(actorName != null ? actorName : "Admin");
            newSnap.setNote("Reverted to v" + targetVersion);
            newSnap.setCreatedAt(now);
            snapshotRepository.save(newSnap);
            pruneSnapshots(key);

            invalidateAndBroadcastPublish(saved);
            return getSurfaceDetail(key, "published");
        } else {
            surface.setDraftPlacements(restored);
            surface.setDraftVersion(surface.getDraftVersion() + 1);
            surface.setHasUnpublishedDraft(true);
            surface.setUpdatedBy(actorId);
            surface.setUpdatedAt(Instant.now());
            MerchandisingSurface saved = saveWithConflictCheck(surface);
            broadcastAdminDraftEvent(saved, actorId, actorName);
            return getSurfaceDetail(key, "draft");
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> bulkPlace(Map<String, Object> request, String actorId, String actorName) {
        if (request == null) {
            throw new AppException("Request body is required", HttpStatus.BAD_REQUEST);
        }
        List<String> productIds = toStringList(request.get("productIds"));
        List<String> surfaceKeys = toStringList(request.get("surfaceKeys"));
        String action = request.get("action") == null ? "ADD" : String.valueOf(request.get("action")).trim().toUpperCase(Locale.ROOT);
        boolean pinToTop = Boolean.TRUE.equals(request.get("pinToTop"));
        boolean publishImmediately = Boolean.TRUE.equals(request.get("publishImmediately"));

        if (productIds.isEmpty() || surfaceKeys.isEmpty()) {
            throw new AppException("productIds and surfaceKeys must not be empty", HttpStatus.BAD_REQUEST);
        }

        List<String> updatedKeys = new ArrayList<>();
        for (String rawKey : surfaceKeys) {
            String key = normalizeSurfaceKey(rawKey);
            MerchandisingSurface surface = getOrCreateSurface(key, null);
            List<MerchandisingSurface.PlacementEntry> current = new ArrayList<>(
                    surface.getHasUnpublishedDraft() && surface.getDraftPlacements() != null
                            ? surface.getDraftPlacements()
                            : (surface.getPublishedPlacements().isEmpty() ? seedPlacementsFromCatalog(key) : surface.getPublishedPlacements()));

            if ("REMOVE".equals(action)) {
                Set<String> removeSet = new LinkedHashSet<>(productIds);
                current.removeIf(e -> removeSet.contains(e.getProductId()));
            } else {
                Set<String> existing = current.stream().map(MerchandisingSurface.PlacementEntry::getProductId).collect(Collectors.toSet());
                List<MerchandisingSurface.PlacementEntry> additions = new ArrayList<>();
                for (String pid : productIds) {
                    if (!existing.contains(pid)) {
                        additions.add(new MerchandisingSurface.PlacementEntry(pid, 0, pinToTop, true, null, null));
                        existing.add(pid);
                    }
                }
                if (pinToTop) {
                    current.addAll(0, additions);
                } else {
                    current.addAll(additions);
                }
            }

            List<MerchandisingSurface.PlacementEntry> normalized = normalizePositions(current);
            Instant now = Instant.now();
            if (publishImmediately) {
                long nextVer = surface.getPublishedVersion() + 1;
                surface.setPublishedPlacements(normalized);
                surface.setDraftPlacements(null);
                surface.setHasUnpublishedDraft(false);
                surface.setPublishedVersion(nextVer);
                surface.setDraftVersion(nextVer);
                surface.setPublishedBy(actorId);
                surface.setPublishedAt(now);
                surface.setUpdatedBy(actorId);
                surface.setUpdatedAt(now);
                MerchandisingSurface saved = saveWithConflictCheck(surface);
                invalidateAndBroadcastPublish(saved);
            } else {
                surface.setDraftPlacements(normalized);
                surface.setDraftVersion(surface.getDraftVersion() + 1);
                surface.setHasUnpublishedDraft(true);
                surface.setUpdatedBy(actorId);
                surface.setUpdatedAt(now);
                MerchandisingSurface saved = saveWithConflictCheck(surface);
                broadcastAdminDraftEvent(saved, actorId, actorName);
            }
            updatedKeys.add(key);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("updatedSurfaces", updatedKeys);
        res.put("count", updatedKeys.size());
        res.put("published", publishImmediately);
        return res;
    }

    @Override
    public List<Map<String, Object>> getProductPlacements(String productId) {
        if (productId == null || productId.isBlank()) {
            return List.of();
        }
        List<MerchandisingSurface> surfaces = surfaceRepository.findByPublishedPlacementsProductId(productId.trim());
        List<Map<String, Object>> result = new ArrayList<>();
        for (MerchandisingSurface s : surfaces) {
            for (int i = 0; i < s.getPublishedPlacements().size(); i++) {
                MerchandisingSurface.PlacementEntry e = s.getPublishedPlacements().get(i);
                if (productId.trim().equals(e.getProductId())) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("surfaceKey", s.getSurfaceKey());
                    m.put("surfaceType", s.getSurfaceType());
                    m.put("title", s.getTitle() != null ? s.getTitle() : s.getSurfaceKey());
                    m.put("position", i + 1);
                    m.put("pinned", e.getPinned());
                    m.put("visible", e.getVisible());
                    m.put("sectionEnabled", s.getSectionEnabled());
                    result.add(m);
                    break;
                }
            }
        }
        return result;
    }

    // ---- Internal Helpers ----

    private void addDiscoveredSurface(
            List<Map<String, Object>> result,
            Set<String> seenKeys,
            Map<String, MerchandisingSurface> persistedByKey,
            String key,
            String type,
            String refId,
            String parentRefId,
            String title,
            String groupLabel,
            int defaultOrder,
            String imageUrl) {
        if (!seenKeys.add(key)) return;
        MerchandisingSurface p = persistedByKey.get(key);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("surfaceKey", key);
        item.put("surfaceType", p != null && p.getSurfaceType() != null ? p.getSurfaceType() : type);
        item.put("refId", refId);
        item.put("parentRefId", parentRefId);
        String resolvedTitle = (MerchandisingSurface.TYPE_BRAND.equals(type) && title != null && !title.isBlank())
                ? title
                : (p != null && p.getTitle() != null ? p.getTitle() : title);
        item.put("title", resolvedTitle);
        item.put("groupLabel", groupLabel);
        item.put("imageUrl", imageUrl != null ? imageUrl.trim() : "");
        item.put("sectionEnabled", p == null || Boolean.TRUE.equals(p.getSectionEnabled()));
        item.put("sectionOrder", p != null ? p.getSectionOrder() : defaultOrder);
        item.put("publishedVersion", p == null ? 0L : p.getPublishedVersion());
        item.put("hasUnpublishedDraft", p != null && Boolean.TRUE.equals(p.getHasUnpublishedDraft()));
        item.put("publishedCount", p == null ? 0 : p.getPublishedPlacements().size());
        item.put("draftCount", p != null && p.getDraftPlacements() != null ? p.getDraftPlacements().size() : (p == null ? 0 : p.getPublishedPlacements().size()));
        item.put("isCustomized", p != null && (!p.getPublishedPlacements().isEmpty() || p.getHasUnpublishedDraft()));
        item.put("publishedAt", p != null && p.getPublishedAt() != null ? p.getPublishedAt().toString() : null);
        item.put("updatedAt", p != null && p.getUpdatedAt() != null ? p.getUpdatedAt().toString() : null);
        result.add(item);
    }

    private MerchandisingSurface getOrCreateSurface(String key, Map<String, Object> request) {
        return surfaceRepository.findBySurfaceKey(key).orElseGet(() -> {
            MerchandisingSurface s = new MerchandisingSurface();
            s.setSurfaceKey(key);
            s.setSurfaceType(request != null && request.get("surfaceType") != null
                    ? String.valueOf(request.get("surfaceType"))
                    : inferType(key));
            s.setTitle(request != null && request.get("title") != null
                    ? String.valueOf(request.get("title"))
                    : key);
            s.setRefId(extractRefId(key));
            s.setSectionEnabled(Boolean.TRUE);
            return s;
        });
    }

    private void checkOptimisticVersion(MerchandisingSurface surface, Map<String, Object> request) {
        if (request == null || request.get("expectedVersion") == null || surface.getId() == null) return;
        long expected = ((Number) request.get("expectedVersion")).longValue();
        long current = surface.getVersion() == null ? 0L : surface.getVersion();
        if (expected != current) {
            throw new AppException(
                    "This location was updated by another admin (expected v" + expected + ", current v" + current + "). Please reload.",
                    HttpStatus.CONFLICT);
        }
    }

    private MerchandisingSurface saveWithConflictCheck(MerchandisingSurface surface) {
        try {
            return surfaceRepository.save(surface);
        } catch (OptimisticLockingFailureException ex) {
            throw new AppException(
                    "Concurrent edit detected — another admin just saved changes to this location. Please reload.",
                    HttpStatus.CONFLICT);
        }
    }

    @SuppressWarnings("unchecked")
    private List<MerchandisingSurface.PlacementEntry> parseAndValidatePlacements(Map<String, Object> request) {
        if (request == null || !(request.get("placements") instanceof List<?> rawList)) {
            throw new AppException("placements array is required", HttpStatus.BAD_REQUEST);
        }
        Set<String> seenIds = new LinkedHashSet<>();
        List<MerchandisingSurface.PlacementEntry> parsed = new ArrayList<>();

        for (Object obj : rawList) {
            if (!(obj instanceof Map<?, ?> map)) continue;
            String productId = map.get("productId") == null ? "" : String.valueOf(map.get("productId")).trim();
            if (productId.isEmpty() || !seenIds.add(productId)) continue;

            boolean pinned = Boolean.TRUE.equals(map.get("pinned"));
            boolean visible = map.get("visible") == null || Boolean.TRUE.equals(map.get("visible"));
            Instant startAt = parseInstant(map.get("startAt"));
            Instant endAt = parseInstant(map.get("endAt"));
            if (startAt != null && endAt != null && !endAt.isAfter(startAt)) {
                throw new AppException("endAt must be after startAt for product " + productId, HttpStatus.BAD_REQUEST);
            }
            parsed.add(new MerchandisingSurface.PlacementEntry(productId, parsed.size() + 1, pinned, visible, startAt, endAt));
        }

        return normalizePositions(parsed);
    }

    private List<MerchandisingSurface.PlacementEntry> normalizePositions(List<MerchandisingSurface.PlacementEntry> entries) {
        List<MerchandisingSurface.PlacementEntry> pinned = new ArrayList<>();
        List<MerchandisingSurface.PlacementEntry> regular = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (MerchandisingSurface.PlacementEntry e : entries) {
            if (e == null || e.getProductId() == null || !seen.add(e.getProductId())) continue;
            if (Boolean.TRUE.equals(e.getPinned())) {
                pinned.add(e.copy());
            } else {
                regular.add(e.copy());
            }
        }
        List<MerchandisingSurface.PlacementEntry> merged = new ArrayList<>(pinned.size() + regular.size());
        merged.addAll(pinned);
        merged.addAll(regular);
        for (int i = 0; i < merged.size(); i++) {
            merged.get(i).setPosition(i + 1);
        }
        return merged;
    }

    private List<MerchandisingSurface.PlacementEntry> seedPlacementsFromCatalog(String key) {
        List<Product> active = mongoTemplate.find(
                Query.query(Criteria.where("isDeleted").ne(true).and("status").regex("^ACTIVE$", "i")),
                Product.class);

        List<Product> matched = new ArrayList<>();
        if (key.startsWith("collection:")) {
            String colId = key.substring("collection:".length());
            for (Product p : active) {
                if (p.getAssignedCollections() != null && p.getAssignedCollections().contains(colId)) {
                    matched.add(p);
                }
            }
            matched.sort(Comparator
                    .comparingInt((Product p) -> p.getCollectionSortOrders().getOrDefault(colId, p.getDisplayOrder()))
                    .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER));
        } else if (key.startsWith("subcollection:")) {
            String[] parts = key.split(":");
            String subId = parts.length >= 3 ? parts[2] : "";
            for (Product p : active) {
                if (p.getAssignedCollections() != null && p.getAssignedCollections().contains(subId)) {
                    matched.add(p);
                }
            }
            matched.sort(Comparator
                    .comparingInt((Product p) -> p.getCollectionSortOrders().getOrDefault(subId, p.getDisplayOrder()))
                    .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER));
        } else if (key.startsWith("category:") || key.startsWith("subcategory:")) {
            String catId = key.substring(key.indexOf(':') + 1);
            Set<String> descendantIds = new LinkedHashSet<>();
            descendantIds.add(catId);
            for (Category c : categoryRepository.findAll()) {
                if (catId.equals(c.getParentId()) && c.getId() != null) {
                    descendantIds.add(c.getId());
                }
            }
            for (Product p : active) {
                boolean match = (p.getCategoryId() != null && descendantIds.contains(p.getCategoryId()))
                        || (p.getSubCategoryIds() != null && p.getSubCategoryIds().stream().anyMatch(descendantIds::contains));
                if (match) matched.add(p);
            }
            matched.sort(Comparator
                    .comparingInt((Product p) -> p.getCategorySortOrders().getOrDefault(catId, p.getDisplayOrder()))
                    .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER));
        } else if (key.startsWith("brand:")) {
            String brandSlug = key.substring("brand:".length());
            for (Product p : active) {
                String b = (p.getBrandName() != null && !p.getBrandName().isBlank()) ? p.getBrandName() : p.getSellerName();
                if (b != null && (canonicalBrandSlug(b).equals(brandSlug) || normalizeSlug(b).equals(brandSlug))) {
                    matched.add(p);
                }
            }
            matched.sort(Comparator
                    .comparingInt(Product::getDisplayOrder)
                    .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER));
        } else if ("global:default".equals(key)) {
            matched.addAll(active);
            matched.sort(Comparator
                    .comparingInt(Product::getDisplayOrder)
                    .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER));
        }

        List<MerchandisingSurface.PlacementEntry> seeded = new ArrayList<>(matched.size());
        for (int i = 0; i < matched.size(); i++) {
            seeded.add(new MerchandisingSurface.PlacementEntry(matched.get(i).getId(), i + 1, false, true, null, null));
        }
        return seeded;
    }

    private Map<String, Object> toHydratedPlacement(MerchandisingSurface.PlacementEntry entry, Product p, int pos) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("productId", p.getId());
        m.put("position", pos);
        m.put("pinned", entry.getPinned());
        m.put("visible", entry.getVisible());
        m.put("startAt", entry.getStartAt() != null ? entry.getStartAt().toString() : null);
        m.put("endAt", entry.getEndAt() != null ? entry.getEndAt().toString() : null);

        m.put("title", p.getTitle());
        m.put("sku", p.getSku());
        m.put("brandName", p.getBrandName());
        m.put("sellerName", p.getSellerName());
        m.put("status", p.getStatus());
        m.put("isAvailable", p.getIsAvailable() == null || Boolean.TRUE.equals(p.getIsAvailable()));

        String imageUrl = "";
        if (p.getProductImages() != null && !p.getProductImages().isEmpty()) {
            ProductImage img = p.getProductImages().get(0);
            if (img != null) {
                String obj = img.getLowObjectName() != null && !img.getLowObjectName().isBlank()
                        ? img.getLowObjectName()
                        : (img.getMidObjectName() != null && !img.getMidObjectName().isBlank()
                            ? img.getMidObjectName()
                            : img.getOriginalObjectName());
                if (obj != null && !obj.isBlank()) {
                    if (obj.startsWith("http://") || obj.startsWith("https://")) {
                        imageUrl = obj;
                    } else if (imageStorage != null) {
                        try {
                            imageUrl = imageStorage.createReadUrl(p.getSellerId(), p.getId(), obj);
                        } catch (Exception ignored) {
                            imageUrl = obj;
                        }
                    } else {
                        imageUrl = obj;
                    }
                }
            }
        }
        m.put("imageUrl", imageUrl);

        double price = 0.0;
        double mrp = 0.0;
        int totalStock = 0;
        boolean inStock = true;
        if (p.getVariants() != null && !p.getVariants().isEmpty()) {
            ProductVariant def = p.getVariants().stream()
                    .filter(v -> Boolean.TRUE.equals(v.getIsDefault()))
                    .findFirst()
                    .orElse(p.getVariants().get(0));
            if (def.getDisplayRate() != null) price = def.getDisplayRate();
            if (def.getPrintedMrp() != null) mrp = def.getPrintedMrp();
            inStock = false;
            for (ProductVariant v : p.getVariants()) {
                int st = v.getStock() == null ? 0 : v.getStock();
                totalStock += st;
                if (st > 0) inStock = true;
            }
        }
        if (Boolean.FALSE.equals(p.getIsAvailable())) inStock = false;
        m.put("price", price);
        m.put("mrp", mrp);
        m.put("stock", totalStock);
        m.put("inStock", inStock);
        return m;
    }

    private void pruneSnapshots(String surfaceKey) {
        List<MerchandisingSnapshot> snaps = snapshotRepository.findBySurfaceKeyOrderByPublishedVersionDesc(surfaceKey);
        if (snaps.size() > MAX_SNAPSHOTS_PER_SURFACE) {
            List<MerchandisingSnapshot> toDelete = snaps.subList(MAX_SNAPSHOTS_PER_SURFACE, snaps.size());
            snapshotRepository.deleteAll(toDelete);
        }
    }

    private void invalidateAndBroadcastPublish(MerchandisingSurface saved) {
        if (redisCache != null) {
            try {
                redisCache.invalidateRegion(CACHE_REGION);
            } catch (Exception ex) {
                log.warn("[MERCH] Failed to invalidate Redis cache: {}", ex.getMessage());
            }
        }
        if (webSocketService != null) {
            try {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("surfaceKey", saved.getSurfaceKey());
                payload.put("publishedVersion", saved.getPublishedVersion());
                payload.put("sectionEnabled", saved.getSectionEnabled());
                webSocketService.broadcast("merchandising:published", payload);
            } catch (Exception ex) {
                log.warn("[MERCH] Failed to broadcast publish WS event: {}", ex.getMessage());
            }
        }
    }

    private void broadcastAdminDraftEvent(MerchandisingSurface saved, String actorId, String actorName) {
        if (webSocketService == null) return;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("surfaceKey", saved.getSurfaceKey());
            payload.put("draftVersion", saved.getDraftVersion());
            payload.put("version", saved.getVersion());
            payload.put("updatedBy", actorId);
            payload.put("updatedByName", actorName != null ? actorName : "Admin");
            webSocketService.sendToRole("ROLE_ADMIN", "merchandising:draft_updated", payload);
            webSocketService.sendToRole("ROLE_SALES_AGENT", "merchandising:draft_updated", payload);
        } catch (Exception ex) {
            log.warn("[MERCH] Failed to broadcast draft WS event: {}", ex.getMessage());
        }
    }

    private static String normalizeSurfaceKey(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new AppException("surfaceKey is required", HttpStatus.BAD_REQUEST);
        }
        return raw.trim();
    }

    private static String inferType(String key) {
        if (key.startsWith("collection:")) return MerchandisingSurface.TYPE_COLLECTION;
        if (key.startsWith("subcollection:")) return MerchandisingSurface.TYPE_SUBCOLLECTION;
        if (key.startsWith("category:")) return MerchandisingSurface.TYPE_CATEGORY;
        if (key.startsWith("subcategory:")) return MerchandisingSurface.TYPE_SUBCATEGORY;
        if (key.startsWith("brand:")) return MerchandisingSurface.TYPE_BRAND;
        if (key.startsWith("search:")) return MerchandisingSurface.TYPE_SEARCH_BOOST;
        if (key.startsWith("global:")) return MerchandisingSurface.TYPE_GLOBAL_DEFAULT;
        return MerchandisingSurface.TYPE_HOME_SECTION;
    }

    private static String extractRefId(String key) {
        int idx = key.indexOf(':');
        return idx >= 0 && idx + 1 < key.length() ? key.substring(idx + 1) : null;
    }

    private Map<String, Object> buildBrandSurfaceDetail(String key, MerchandisingSurface persisted, boolean useDraft) {
        Map<String, Map<String, Object>> brandCatalog = loadActivePartnerBrands();
        List<MerchandisingSurface.PlacementEntry> activeList;
        boolean isSeededFromCatalog = false;

        if (persisted != null) {
            List<MerchandisingSurface.PlacementEntry> saved =
                    (useDraft && persisted.getHasUnpublishedDraft() && persisted.getDraftPlacements() != null)
                            ? persisted.getDraftPlacements()
                            : persisted.getPublishedPlacements();
            activeList = new ArrayList<>(saved != null ? saved : List.of());
            Set<String> existingSlugs = activeList.stream()
                    .map(MerchandisingSurface.PlacementEntry::getProductId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            for (String slug : brandCatalog.keySet()) {
                if (!existingSlugs.contains(slug)) {
                    activeList.add(new MerchandisingSurface.PlacementEntry(
                            slug, activeList.size() + 1, false, true, null, null));
                }
            }
        } else {
            isSeededFromCatalog = true;
            activeList = new ArrayList<>();
            int idx = 1;
            for (String slug : brandCatalog.keySet()) {
                activeList.add(new MerchandisingSurface.PlacementEntry(slug, idx++, false, true, null, null));
            }
        }

        List<Map<String, Object>> hydratedItems = new ArrayList<>();
        int pos = 1;
        for (MerchandisingSurface.PlacementEntry entry : activeList) {
            if (entry == null || entry.getProductId() == null) continue;
            Map<String, Object> info = brandCatalog.get(entry.getProductId());
            if (info == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("productId", entry.getProductId());
            m.put("position", pos++);
            m.put("pinned", Boolean.TRUE.equals(entry.getPinned()));
            m.put("visible", entry.getVisible() == null || Boolean.TRUE.equals(entry.getVisible()));
            m.put("startAt", entry.getStartAt() != null ? entry.getStartAt().toString() : null);
            m.put("endAt", entry.getEndAt() != null ? entry.getEndAt().toString() : null);
            m.put("title", info.get("title"));
            m.put("sku", info.get("sku"));
            m.put("brandName", info.get("title"));
            m.put("sellerName", info.get("title"));
            m.put("status", "ACTIVE");
            m.put("isAvailable", true);
            m.put("imageUrl", info.get("imageUrl"));
            m.put("price", 0.0);
            m.put("mrp", 0.0);
            m.put("stock", info.get("productCount"));
            m.put("inStock", true);
            hydratedItems.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("surfaceKey", key);
        out.put("surfaceType", persisted != null ? persisted.getSurfaceType() : MerchandisingSurface.TYPE_HOME_SECTION);
        out.put("title", persisted != null && persisted.getTitle() != null ? persisted.getTitle() : "Shop by Brands (Brand Order)");
        out.put("sectionEnabled", persisted == null || Boolean.TRUE.equals(persisted.getSectionEnabled()));
        out.put("sectionOrder", persisted == null ? 5 : persisted.getSectionOrder());
        out.put("version", persisted == null ? 0L : (persisted.getVersion() == null ? 0L : persisted.getVersion()));
        out.put("publishedVersion", persisted == null ? 0L : persisted.getPublishedVersion());
        out.put("draftVersion", persisted == null ? 0L : persisted.getDraftVersion());
        out.put("hasUnpublishedDraft", persisted != null && Boolean.TRUE.equals(persisted.getHasUnpublishedDraft()));
        out.put("isSeededFromCatalog", isSeededFromCatalog);
        out.put("publishedAt", persisted != null && persisted.getPublishedAt() != null ? persisted.getPublishedAt().toString() : null);
        out.put("updatedAt", persisted != null && persisted.getUpdatedAt() != null ? persisted.getUpdatedAt().toString() : null);
        out.put("placements", hydratedItems);
        out.put("count", hydratedItems.size());
        return out;
    }

    private Map<String, Map<String, Object>> loadActivePartnerBrands() {
        List<Product> activeProducts = mongoTemplate.find(
                Query.query(Criteria.where("isDeleted").ne(true).and("status").regex("^ACTIVE$", "i")),
                Product.class);
        Map<String, Integer> productCounts = new HashMap<>();
        Map<String, String> fallbackNames = new LinkedHashMap<>();
        for (Product p : activeProducts) {
            String rawBrand = (p.getBrandName() != null && !p.getBrandName().isBlank())
                    ? p.getBrandName().trim()
                    : (p.getSellerName() != null ? p.getSellerName().trim() : "");
            if (rawBrand.isEmpty()) continue;
            String slug = canonicalBrandSlug(rawBrand);
            productCounts.merge(slug, 1, Integer::sum);
            fallbackNames.putIfAbsent(slug, rawBrand);
        }

        List<Map<String, Object>> records = new ArrayList<>();
        Set<String> seenSlugs = new LinkedHashSet<>();

        if (userRepository != null) {
            List<User> sellers = userRepository.findActiveByRole(UserRole.ROLE_SELLER);
            for (User u : sellers) {
                String rawName = (u.getBrandName() != null && !u.getBrandName().isBlank())
                        ? u.getBrandName().trim()
                        : (u.getShopName() != null ? u.getShopName().trim() : "");
                if (rawName.isEmpty()) continue;
                String logo = u.getShopImage() != null ? u.getShopImage().trim() : "";
                if (logo.isEmpty()) continue;
                String slug = canonicalBrandSlug(rawName);
                if (!seenSlugs.add(slug)) continue;
                Map<String, Object> rec = new LinkedHashMap<>();
                rec.put("slug", slug);
                rec.put("title", preferredBrandLabel(rawName, slug));
                rec.put("sku", u.getSellerCode() != null && !u.getSellerCode().isBlank() ? u.getSellerCode().trim() : "Partner Brand");
                rec.put("imageUrl", logo);
                rec.put("productCount", productCounts.getOrDefault(slug, 0));
                records.add(rec);
            }
        }

        if (records.isEmpty()) {
            for (Map.Entry<String, String> e : fallbackNames.entrySet()) {
                Map<String, Object> rec = new LinkedHashMap<>();
                rec.put("slug", e.getKey());
                rec.put("title", preferredBrandLabel(e.getValue(), e.getKey()));
                rec.put("sku", "Partner Brand");
                rec.put("imageUrl", "");
                rec.put("productCount", productCounts.getOrDefault(e.getKey(), 0));
                records.add(rec);
            }
        }

        records.sort(Comparator
                .comparingInt((Map<String, Object> r) -> (Integer) r.get("productCount")).reversed()
                .thenComparing(r -> String.valueOf(r.get("title")), String.CASE_INSENSITIVE_ORDER));

        Map<String, Map<String, Object>> ordered = new LinkedHashMap<>();
        for (Map<String, Object> r : records) {
            ordered.put(String.valueOf(r.get("slug")), r);
        }
        return ordered;
    }

    private static String canonicalBrandSlug(String raw) {
        String compact = raw == null ? "" : raw.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        if (compact.contains("ebs") || compact.contains("essential bio")) {
            return "ebs-essential-bio-crop-science";
        }
        if (compact.equals("bayer") || compact.equals("bayer cropscience ltd") || compact.equals("bayer crop science ltd")) {
            return "bayer";
        }
        if (compact.equals("syngenta") || compact.equals("syngenta india ltd")) {
            return "syngenta";
        }
        return normalizeSlug(compact);
    }

    private static String preferredBrandLabel(String raw, String slug) {
        return raw == null ? "" : raw.replaceAll("\\s+", " ").trim();
    }

    private static String normalizeSlug(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
    }

    private static Instant parseInstant(Object raw) {
        if (raw == null) return null;
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try {
            return Instant.parse(s);
        } catch (Exception ex) {
            throw new AppException("Invalid ISO-8601 timestamp: " + s, HttpStatus.BAD_REQUEST);
        }
    }

    private static List<String> toStringList(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            if (o != null && !String.valueOf(o).trim().isEmpty()) {
                out.add(String.valueOf(o).trim());
            }
        }
        return out;
    }
}
