package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.websocket.WebSocketService;
import java.util.Map;

import com.ebs.biocrop.dto.request.CollectionWriteRequest;
import com.ebs.biocrop.dto.request.CollectionPatchRequest;
import com.ebs.biocrop.dto.response.CollectionResponse;
import com.ebs.biocrop.common.pagination.PageRequestSupport;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.ProductCollection;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.exception.ResourceNotFoundException;
import com.ebs.biocrop.repository.ProductCollectionRepository;
import com.ebs.biocrop.service.CatalogWebhookService;
import com.ebs.biocrop.service.ProductCollectionService;
import com.ebs.biocrop.service.RedisJsonCache;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class ProductCollectionServiceImpl implements ProductCollectionService {
    private final ProductCollectionRepository collections;
    private final MongoTemplate mongoTemplate;
    private final RedisJsonCache redisCache;
    private final WebSocketService webSocketService;
    private final com.ebs.biocrop.service.GcsImageStorageService imageStorage;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CatalogWebhookService catalogWebhookService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ebs.biocrop.service.FastrrCatalogSyncService fastrrCatalogSyncService;

    public ProductCollectionServiceImpl(ProductCollectionRepository collections, MongoTemplate mongoTemplate,
                                        RedisJsonCache redisCache, WebSocketService webSocketService) {
        this(collections, mongoTemplate, redisCache, webSocketService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProductCollectionServiceImpl(ProductCollectionRepository collections, MongoTemplate mongoTemplate,
                                        RedisJsonCache redisCache, WebSocketService webSocketService,
                                        com.ebs.biocrop.service.GcsImageStorageService imageStorage) {
        this.collections = collections;
        this.mongoTemplate = mongoTemplate;
        this.redisCache = redisCache;
        this.webSocketService = webSocketService;
        this.imageStorage = imageStorage;
    }

    @Override
    public List<CollectionResponse> listPublic() {
        return collections.findByIsActiveTrueOrderByPriorityAscNameAsc().stream().map(item -> response(item, true)).toList();
    }

    @Override
    public CollectionResponse getPublicBySlug(String slug) {
        String normalized = slugify(slug);
        ProductCollection collection = collections.findBySlugIgnoreCaseAndIsActiveTrue(normalized)
                .orElseThrow(() -> new ResourceNotFoundException("Collection", "slug", slug));
        return response(collection, true);
    }

    @Override
    public Page<CollectionResponse> listAdmin(Boolean active, int page, int size) {
        Criteria criteria = active == null ? new Criteria()
                : active
                    ? new Criteria().orOperator(Criteria.where("isActive").is(true), Criteria.where("isActive").is(null))
                    : Criteria.where("isActive").is(false);
        var pageable = PageRequestSupport.create(page, size,
                Sort.by(Sort.Direction.ASC, "priority").and(Sort.by(Sort.Direction.ASC, "name")));
        Query query = Query.query(criteria).with(pageable);
        List<ProductCollection> content = mongoTemplate.find(query, ProductCollection.class);
        long total = mongoTemplate.count(Query.query(criteria), ProductCollection.class);
        return new PageImpl<>(content.stream().map(item -> response(item, false)).toList(), pageable, total);
    }

    @Override
    public CollectionResponse getAdminById(String id) {
        return response(find(id), false);
    }

    @Override
    public CollectionResponse create(CollectionWriteRequest request) {
        ProductCollection collection = new ProductCollection();
        apply(request, collection, null);
        Instant now = Instant.now();
        collection.setCreatedAt(now);
        collection.setUpdatedAt(now);
        return save(collection);
    }

    @Override
    @Transactional
    public CollectionResponse update(String id, CollectionPatchRequest request) {
        if (!request.hasChanges()) throw badRequest("At least one collection field must be provided");
        ProductCollection current = find(id);
        ProductCollection previous = new ProductCollection();
        previous.setSubCollections(current.getSubCollections() == null
                ? new ArrayList<>() : new ArrayList<>(current.getSubCollections()));

        if (request.getName() != null) current.setName(request.getName().trim());
        if (request.getSlug() != null) {
            String slug = slugify(request.getSlug());
            if (slug.isBlank()) throw badRequest("Collection slug cannot be blank");
            if (collections.existsBySlugIgnoreCaseAndIdNot(slug, current.getId())) {
                throw new AppException("A collection with this slug already exists", HttpStatus.CONFLICT);
            }
            current.setSlug(slug);
        }
        if (request.getDescription() != null) current.setDescription(trimToNull(request.getDescription()));
        if (request.getImage() != null) current.setImage(trimToNull(request.getImage()));
        if (request.getIsActive() != null) current.setIsActive(request.getIsActive());
        if (request.getPriority() != null) current.setPriority(request.getPriority());
        if (request.getBannerTitle() != null) current.setBannerTitle(trimToNull(request.getBannerTitle()));
        if (request.getSubCollections() != null) {
            current.setSubCollections(mapSubCollections(request.getSubCollections(), current));
        }
        current.setUpdatedAt(Instant.now());
        CollectionResponse response = save(current);
        removeAssignmentsForRemovedSubCollections(previous, current);
        return response;
    }

    /** PUT replacement: omitted optional values reset to their documented defaults. */
    @Override
    @Transactional
    public CollectionResponse replace(String id, CollectionWriteRequest request) {
        ProductCollection current = find(id);
        ProductCollection replacement = new ProductCollection();
        replacement.setId(current.getId());
        replacement.setCreatedAt(current.getCreatedAt());
        replacement.setUpdatedAt(Instant.now());
        replacement.setVersion(current.getVersion());
        replacement.setName(request.getName().trim());
        String slug = slugify(request.getSlug() == null || request.getSlug().isBlank()
                ? request.getName() : request.getSlug());
        if (slug.isBlank()) throw badRequest("Collection slug cannot be blank");
        if (collections.existsBySlugIgnoreCaseAndIdNot(slug, current.getId())) {
            throw new AppException("A collection with this slug already exists", HttpStatus.CONFLICT);
        }
        replacement.setSlug(slug);
        replacement.setDescription(trimToNull(request.getDescription()));
        replacement.setImage(trimToNull(request.getImage()));
        replacement.setIsActive(request.getIsActive() == null || request.getIsActive());
        replacement.setPriority(request.getPriority() == null ? 0 : request.getPriority());
        replacement.setBannerTitle(trimToNull(request.getBannerTitle()));
        replacement.setSubCollections(request.getSubCollections() == null
                ? new ArrayList<>() : mapSubCollections(request.getSubCollections(), current));
        CollectionResponse response = save(replacement);
        removeAssignmentsForRemovedSubCollections(current, replacement);
        return response;
    }

    @Override
    @Transactional
    public List<String> permanentlyDeleteMany(List<String> collectionIds) {
        if (collectionIds == null || collectionIds.isEmpty()) {
            throw badRequest("At least one collection ID is required");
        }
        if (collectionIds.size() > 100) {
            throw badRequest("At most 100 collections can be deleted at once");
        }

        List<String> distinctIds = collectionIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .distinct()
                .toList();

        if (distinctIds.isEmpty()) {
            throw badRequest("At least one valid collection ID is required");
        }

        List<ProductCollection> targetCollections = new ArrayList<>(distinctIds.size());
        for (String id : distinctIds) {
            targetCollections.add(find(id));
        }

        Set<String> allTokens = new LinkedHashSet<>();
        List<String> deletedIds = new ArrayList<>(targetCollections.size());

        for (ProductCollection collection : targetCollections) {
            allTokens.addAll(tokens(collection.getId(), collection.getName(), collection.getSlug(), collection.getSubCollections()));
            collections.delete(collection);
            String deletedId = collection.getId();
            runAfterCommit(() -> broadcastCollectionDelete(deletedId));
            deletedIds.add(deletedId);
        }

        if (!allTokens.isEmpty()) {
            mongoTemplate.updateMulti(
                    Query.query(Criteria.where("assignedCollections").in(allTokens)),
                    new Update().pullAll("assignedCollections", allTokens.toArray()),
                    Product.class);
        }

        invalidatePublicCollectionsCache();
        redisCache.invalidateRegion("public-products");

        return deletedIds;
    }
    @Override
    @Transactional
    public CollectionResponse addSubCollection(String collectionId, CollectionWriteRequest.SubCollectionInput input) {
        if (input == null) throw badRequest("Subcollection payload is required");
        ProductCollection collection = find(collectionId);
        List<ProductCollection.SubCollection> existing = collection.getSubCollections() == null
                ? new ArrayList<>() : new ArrayList<>(collection.getSubCollections());

        String name = input.getName() == null ? "" : input.getName().trim();
        if (name.isBlank()) throw badRequest("Subcollection name cannot be blank");

        String slug = slugify(input.getSlug() == null || input.getSlug().isBlank() ? name : input.getSlug());
        if (slug.isBlank()) throw badRequest("Subcollection slug cannot be blank");

        boolean slugExists = existing.stream()
                .anyMatch(sub -> sub.getSlug() != null && sub.getSlug().equalsIgnoreCase(slug));
        if (slugExists) {
            throw new AppException("Subcollection slug must be unique within a collection", HttpStatus.CONFLICT);
        }

        ProductCollection.SubCollection newSub = new ProductCollection.SubCollection();
        newSub.setId(new ObjectId());
        newSub.setName(name);
        newSub.setSlug(slug);
        newSub.setIsActive(input.getIsActive() == null || input.getIsActive());
        newSub.setImage(trimToNull(input.getImage()));

        existing.add(newSub);
        collection.setSubCollections(existing);
        collection.setUpdatedAt(Instant.now());
        return save(collection);
    }

    @Override
    @Transactional
    public List<String> deleteSubCollections(String collectionId, List<String> subCollectionIds) {
        if (subCollectionIds == null || subCollectionIds.isEmpty()) {
            throw badRequest("At least one subcollection ID is required");
        }
        if (subCollectionIds.size() > 100) {
            throw badRequest("At most 100 subcollections can be deleted at once");
        }
        ProductCollection collection = find(collectionId);
        Set<String> requested = new LinkedHashSet<>();
        for (String id : subCollectionIds) {
            if (!ObjectId.isValid(id)) throw badRequest("Subcollection IDs must be valid MongoDB ObjectIds");
            String normalized = new ObjectId(id).toHexString();
            if (!requested.add(normalized)) throw badRequest("Duplicate subcollection IDs are not allowed");
        }

        List<ProductCollection.SubCollection> existing = collection.getSubCollections() == null
                ? List.of() : collection.getSubCollections();
        Set<String> found = existing.stream().filter(sub -> sub.getId() != null)
                .map(sub -> sub.getId().toHexString()).collect(java.util.stream.Collectors.toSet());
        for (String id : requested) {
            if (!found.contains(id)) throw new ResourceNotFoundException("Subcollection", "id", id);
        }

        collection.setSubCollections(existing.stream()
                .filter(sub -> sub.getId() == null || !requested.contains(sub.getId().toHexString()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new)));
        collection.setUpdatedAt(Instant.now());
        collections.save(collection);
        removeProductAssignments(requested);
        invalidatePublicCollectionsCache();
        redisCache.invalidateRegion("public-products");
        CollectionResponse res = response(collection, false);
        CollectionResponse publicRes = !Boolean.FALSE.equals(collection.getIsActive()) ? response(collection, true) : null;
        runAfterCommit(() -> broadcastCollectionUpdate(collection, res, publicRes));
        return List.copyOf(requested);
    }

    private void removeAssignmentsForRemovedSubCollections(ProductCollection previous, ProductCollection updated) {
        Set<String> previousIds = previous.getSubCollections() == null ? new LinkedHashSet<>()
                : previous.getSubCollections().stream().filter(sub -> sub.getId() != null)
                    .map(sub -> sub.getId().toHexString()).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> updatedIds = updated.getSubCollections() == null ? Set.of()
                : updated.getSubCollections().stream().filter(sub -> sub.getId() != null)
                    .map(sub -> sub.getId().toHexString()).collect(java.util.stream.Collectors.toSet());
        previousIds.removeAll(updatedIds);
        if (!previousIds.isEmpty()) {
            removeProductAssignments(previousIds);
            redisCache.invalidateRegion("public-products");
        }
    }

    private void removeProductAssignments(Set<String> subCollectionIds) {
        mongoTemplate.updateMulti(Query.query(Criteria.where("assignedCollections").in(subCollectionIds)),
                new Update().pullAll("assignedCollections", subCollectionIds.toArray()), Product.class);
    }

    private void apply(CollectionWriteRequest request, ProductCollection target, ProductCollection current) {
        target.setName(request.getName().trim());
        String requestedSlug = request.getSlug();
        String slugSource = requestedSlug == null
                ? current == null ? target.getName() : current.getSlug()
                : requestedSlug;
        String slug = slugify(slugSource);
        if (slug.isBlank()) throw badRequest("Collection slug cannot be blank");
        boolean duplicate = current == null ? collections.existsBySlugIgnoreCase(slug)
                : collections.existsBySlugIgnoreCaseAndIdNot(slug, current.getId());
        if (duplicate) throw new AppException("A collection with this slug already exists", HttpStatus.CONFLICT);
        target.setSlug(slug);
        target.setDescription(request.getDescription() == null && current != null
                ? current.getDescription() : trimToNull(request.getDescription()));
        target.setImage(request.getImage() == null && current != null
                ? current.getImage() : trimToNull(request.getImage()));
        target.setIsActive(request.getIsActive() == null
                ? current == null || !Boolean.FALSE.equals(current.getIsActive()) : request.getIsActive());
        target.setPriority(request.getPriority() == null ? current == null ? 0 : current.getPriority() : request.getPriority());
        target.setBannerTitle(trimToNull(request.getBannerTitle() == null && current != null
                ? current.getBannerTitle() : request.getBannerTitle()));
        target.setSubCollections(request.getSubCollections() == null
                ? current == null ? new ArrayList<>() : new ArrayList<>(current.getSubCollections())
                : mapSubCollections(request.getSubCollections(), current));
    }

    private List<ProductCollection.SubCollection> mapSubCollections(
            List<CollectionWriteRequest.SubCollectionInput> inputs, ProductCollection current) {
        List<ProductCollection.SubCollection> result = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Set<String> slugs = new LinkedHashSet<>();
        for (CollectionWriteRequest.SubCollectionInput input : inputs) {
            ProductCollection.SubCollection old = null;
            String id = input.getId() == null || input.getId().isBlank() ? null : input.getId().trim();
            if (id != null && ObjectId.isValid(id)) {
                String requestedId = id;
                old = current == null || current.getSubCollections() == null ? null
                        : current.getSubCollections().stream()
                        .filter(value -> value.getId() != null && requestedId.equalsIgnoreCase(value.getId().toHexString()))
                        .findFirst().orElse(null);
                if (old != null) {
                    id = old.getId().toHexString();
                } else {
                    id = new ObjectId().toHexString();
                }
            } else {
                id = new ObjectId().toHexString();
            }
            String slug = slugify(input.getSlug() == null || input.getSlug().isBlank() ? input.getName() : input.getSlug());
            if (slug.isBlank()) throw badRequest("Subcollection slug cannot be blank");
            if (!ids.add(id.toLowerCase(Locale.ROOT))) throw badRequest("Duplicate subcollection IDs are not allowed");
            if (!slugs.add(slug)) throw new AppException("Subcollection slugs must be unique within a collection", HttpStatus.CONFLICT);
            ProductCollection.SubCollection sub = new ProductCollection.SubCollection();
            sub.setId(new ObjectId(id));
            sub.setName(input.getName().trim());
            sub.setSlug(slug);
            sub.setIsActive(input.getIsActive() == null ? old == null || !Boolean.FALSE.equals(old.getIsActive()) : input.getIsActive());
            sub.setImage(trimToNull(input.getImage()));
            result.add(sub);
        }
        return result;
    }

    private CollectionResponse save(ProductCollection collection) {
        try {
            final ProductCollection saved = persistCollection(collection);
            invalidatePublicCollectionsCache();
            CollectionResponse res = response(saved, false);
            CollectionResponse publicRes = !Boolean.FALSE.equals(saved.getIsActive()) ? response(saved, true) : null;
            runAfterCommit(() -> {
                broadcastCollectionUpdate(saved, res, publicRes);
                if (fastrrCatalogSyncService != null) {
                    fastrrCatalogSyncService.syncCollectionAsync(saved);
                }
            });
            return res;
        } catch (DuplicateKeyException duplicate) {
            throw new AppException("A collection with this slug already exists", HttpStatus.CONFLICT);
        }
    }

    private ProductCollection persistCollection(ProductCollection collection) {
        if (collection.getId() != null && collection.getVersion() == null) {
            // Legacy/seeded collections with __v == null would otherwise be treated as new inserts by @Version.
            collection.setVersion(0);
            Object idKey = ObjectId.isValid(collection.getId()) ? new ObjectId(collection.getId()) : collection.getId();
            ProductCollection replaced = mongoTemplate.findAndReplace(
                    Query.query(Criteria.where("_id").is(idKey)),
                    collection,
                    FindAndReplaceOptions.options().returnNew());
            if (replaced != null) return replaced;
        }
        return collections.save(collection);
    }

    private void invalidatePublicCollectionsCache() {
        redisCache.invalidateRegion("public-collections");
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            redisCache.invalidateRegionAfterCommit("public-collections");
        }
    }

    private void runAfterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private CollectionResponse response(ProductCollection collection, boolean publicView) {
        long count = countMatchingProducts(tokens(collection.getId(), collection.getName(), collection.getSlug(), collection.getSubCollections()));
        return CollectionResponse.from(collection, count, publicView, sub ->
                countMatchingProducts(tokens(sub.getId() == null ? null : sub.getId().toHexString(),
                        sub.getName(), sub.getSlug(), List.of())), imageStorage);
    }

    private List<String> tokens(String id, String name, String slug, List<ProductCollection.SubCollection> children) {
        Set<String> values = new LinkedHashSet<>();
        addToken(values, id); addToken(values, name); addToken(values, slug);
        if (children != null) children.stream().filter(child -> !Boolean.FALSE.equals(child.getIsActive()))
                .forEach(child -> {
                    if (child.getId() != null) addToken(values, child.getId().toHexString());
                    addToken(values, child.getName());
                    addToken(values, child.getSlug());
                });
        return List.copyOf(values);
    }

    private void addToken(Set<String> values, String value) {
        if (value != null && !value.isBlank()) values.add(value.trim());
    }

    private long countMatchingProducts(List<String> values) {
        if (values.isEmpty()) return 0;
        Criteria[] matches = values.stream().map(value -> Criteria.where("assignedCollections")
                .regex("^" + Pattern.quote(value) + "$", "i")).toArray(Criteria[]::new);
        Query query = Query.query(new Criteria().andOperator(
                Criteria.where("status").regex("^ACTIVE$", "i"),
                new Criteria().orOperator(
                        Criteria.where("isDeleted").is(false),
                        Criteria.where("isDeleted").exists(false),
                        Criteria.where("isDeleted").is(null)),
                new Criteria().orOperator(matches)));
        return mongoTemplate.count(query, Product.class);
    }

    private ProductCollection find(String id) {
        if (!ObjectId.isValid(id)) throw new ResourceNotFoundException("Collection", "id", id);
        return collections.findById(id).orElseThrow(() -> new ResourceNotFoundException("Collection", "id", id));
    }

    @Override
    @Transactional
    public CollectionResponse uploadImage(String collectionId, org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) throw badRequest("An image file is required");
        ProductCollection collection = find(collectionId);
        byte[] bytes;
        String contentType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image.jpg";
        String ext = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".") + 1) : "jpg";
        try {
            bytes = file.getBytes();
        } catch (java.io.IOException e) {
            throw badRequest("Could not read image file");
        }
        String oldImage = collection.getImage();
        String newImage = imageStorage.uploadCollectionImage(collection.getId(), bytes, ext, contentType);
        collection.setImage(newImage);
        collection.setUpdatedAt(Instant.now());
        CollectionResponse res = save(collection);
        imageStorage.deleteCollectionImage(oldImage);
        return res;
    }

    @Override
    @Transactional
    public CollectionResponse deleteImage(String collectionId) {
        ProductCollection collection = find(collectionId);
        String oldImage = collection.getImage();
        collection.setImage(null);
        collection.setUpdatedAt(Instant.now());
        CollectionResponse res = save(collection);
        imageStorage.deleteCollectionImage(oldImage);
        return res;
    }

    @Override
    @Transactional
    public CollectionResponse uploadSubCollectionImage(String collectionId, String subCollectionId, org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) throw badRequest("An image file is required");
        ProductCollection collection = find(collectionId);
        List<ProductCollection.SubCollection> subs = collection.getSubCollections();
        if (subs == null || subs.isEmpty()) throw new ResourceNotFoundException("Subcollection", "id", subCollectionId);

        ProductCollection.SubCollection target = subs.stream()
                .filter(s -> s.getId() != null && s.getId().toHexString().equalsIgnoreCase(subCollectionId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Subcollection", "id", subCollectionId));

        byte[] bytes;
        String contentType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image.jpg";
        String ext = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".") + 1) : "jpg";
        try {
            bytes = file.getBytes();
        } catch (java.io.IOException e) {
            throw badRequest("Could not read image file");
        }
        String oldImage = target.getImage();
        String newImage = imageStorage.uploadSubCollectionImage(collection.getId(), subCollectionId, bytes, ext, contentType);
        target.setImage(newImage);
        collection.setUpdatedAt(Instant.now());
        CollectionResponse res = save(collection);
        imageStorage.deleteCollectionImage(oldImage);
        return res;
    }

    @Override
    @Transactional
    public CollectionResponse deleteSubCollectionImage(String collectionId, String subCollectionId) {
        ProductCollection collection = find(collectionId);
        List<ProductCollection.SubCollection> subs = collection.getSubCollections();
        if (subs == null || subs.isEmpty()) throw new ResourceNotFoundException("Subcollection", "id", subCollectionId);

        ProductCollection.SubCollection target = subs.stream()
                .filter(s -> s.getId() != null && s.getId().toHexString().equalsIgnoreCase(subCollectionId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Subcollection", "id", subCollectionId));

        String oldImage = target.getImage();
        target.setImage(null);
        collection.setUpdatedAt(Instant.now());
        CollectionResponse res = save(collection);
        imageStorage.deleteCollectionImage(oldImage);
        return res;
    }

    @Override
    public String uploadGeneralImage(org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) throw badRequest("An image file is required");
        byte[] bytes;
        String contentType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image.jpg";
        String ext = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".") + 1) : "jpg";
        try {
            bytes = file.getBytes();
        } catch (java.io.IOException e) {
            throw badRequest("Could not read image file");
        }
        return imageStorage.uploadGeneralCollectionImage(bytes, ext, contentType);
    }

    private String slugify(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private AppException badRequest(String message) { return new AppException(message, HttpStatus.BAD_REQUEST); }

    private void broadcastCollectionUpdate(ProductCollection collection, CollectionResponse res, CollectionResponse publicRes) {
        if (collection == null || collection.getId() == null) return;
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("collectionId", collection.getId());
        payload.put("title", collection.getName() != null ? collection.getName() : "");
        payload.put("slug", collection.getSlug() != null ? collection.getSlug() : "");
        payload.put("isActive", !Boolean.FALSE.equals(collection.getIsActive()));
        payload.put("productCount", res != null && res.productCount() != null ? res.productCount() : 0);
        payload.put("subCollectionCount", publicRes != null && publicRes.subCollections() != null ? publicRes.subCollections().size() : 0);
        payload.put("updatedAt", collection.getUpdatedAt() != null ? collection.getUpdatedAt().toString() : Instant.now().toString());
        if (publicRes != null) {
            payload.put("collection", publicRes);
        }
        webSocketService.broadcast("collections:update", payload);
        if (catalogWebhookService != null) {
            catalogWebhookService.publishCollectionEvent("collections:update", payload);
        }
    }

    private void broadcastCollectionDelete(String collectionId) {
        if (collectionId == null || collectionId.isBlank()) return;
        Map<String, Object> payload = Map.of("collectionId", collectionId);
        webSocketService.broadcast("collections:delete", payload);
        if (catalogWebhookService != null) {
            catalogWebhookService.publishCollectionEvent("collections:delete", payload);
        }
    }
}
