package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.websocket.WebSocketService;

import com.ebs.biocrop.common.pagination.PageRequestSupport;
import com.ebs.biocrop.entity.Category;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.User;
import com.ebs.biocrop.entity.ProductCollection;
import com.ebs.biocrop.dto.request.ProductCollectionAssignmentRequest;
import com.ebs.biocrop.entity.ProductDimensions;
import com.ebs.biocrop.entity.ProductVariant;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.exception.ResourceNotFoundException;
import com.ebs.biocrop.repository.CategoryRepository;
import com.ebs.biocrop.repository.ProductRepository;
import com.ebs.biocrop.repository.ProductCollectionRepository;
import com.ebs.biocrop.service.AdminProductService;
import com.ebs.biocrop.service.SellerProductService;
import com.ebs.biocrop.service.CartService;
import com.ebs.biocrop.dto.request.AdminProductWriteRequest;
import com.ebs.biocrop.dto.request.AdminProductPatchRequest;
import com.ebs.biocrop.dto.request.AdminProductUpdateRequest;
import com.ebs.biocrop.dto.request.SellerProductWriteRequest;
import com.ebs.biocrop.dto.request.AdminProductVariantPatchRequest;
import com.ebs.biocrop.dto.request.AdminProductVariantWriteRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.web.multipart.MultipartFile;
import com.ebs.biocrop.service.GcsImageStorageService;
import com.ebs.biocrop.service.ProductImageVariantService;
import com.ebs.biocrop.service.RedisJsonCache;
import org.bson.types.ObjectId;
import com.ebs.biocrop.entity.ProductImage;


@Service
public class AdminProductServiceImpl implements AdminProductService {
    private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "INACTIVE");
    private static final int MAX_PRODUCT_IMAGES = 6;
    private final ProductRepository products;
    private final ProductCollectionRepository collections;
    private final CategoryRepository categories;
    private final GcsImageStorageService imageStorage;
    private final ProductImageVariantService imageVariants;
    private final RedisJsonCache redisCache;
    private final SellerProductService sellerProducts;
    private final MongoTemplate mongoTemplate;
    private final CartService cartService;
    private final WebSocketService webSocketService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ebs.biocrop.service.FastrrCatalogSyncService fastrrCatalogSyncService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private GoogleMerchantSyncService googleMerchantSyncService;

    public AdminProductServiceImpl(
            ProductRepository products,
            ProductCollectionRepository collections,
            CategoryRepository categories,
            GcsImageStorageService imageStorage,
            ProductImageVariantService imageVariants,
            RedisJsonCache redisCache, SellerProductService sellerProducts, MongoTemplate mongoTemplate, CartService cartService,
            WebSocketService webSocketService) {
        this.products = products;
        this.collections = collections;
        this.categories = categories;
        this.imageStorage = imageStorage;
        this.imageVariants = imageVariants;
        this.redisCache = redisCache;
        this.sellerProducts = sellerProducts;
        this.mongoTemplate = mongoTemplate;
        this.cartService = cartService;
        this.webSocketService = webSocketService;
    }

    @Override
    public Page<Product> list(String status, String sellerId, String categoryId, String query, Boolean deleted, int page, int size) {
        return list(status, sellerId, categoryId, query, deleted, null, page, size);
    }

    @Override
    public Page<Product> list(String status, String sellerId, String categoryId, String query, Boolean deleted, Boolean available, int page, int size) {
        String normalized = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status) ? null : status.trim().toUpperCase(Locale.ROOT);
        if (normalized != null && !ALLOWED_STATUSES.contains(normalized)) {
            throw new AppException("Unsupported product status filter", HttpStatus.BAD_REQUEST);
        }
        Pageable pageable = PageRequestSupport.create(page, size,
                Sort.by(Sort.Direction.ASC, "displayOrder").and(Sort.by(Sort.Direction.DESC, "updatedAt")));
        List<Criteria> filters = new ArrayList<>();
        if (deleted != null) filters.add(Criteria.where("isDeleted").is(deleted));
        else filters.add(new Criteria().orOperator(Criteria.where("isDeleted").is(false), Criteria.where("isDeleted").exists(false), Criteria.where("isDeleted").is(null)));
        if (normalized != null) filters.add(Criteria.where("status").regex("^" + normalized + "$", "i"));
        if (available != null) filters.add(Criteria.where("isAvailable").is(available));
        if (sellerId != null && !sellerId.isBlank()) filters.add(Criteria.where("sellerId").is(sellerId.trim()));
        if (categoryId != null && !categoryId.isBlank()) filters.add(Criteria.where("categoryId").is(categoryId.trim()));
        if (query != null && !query.isBlank()) {
            if (query.trim().length() > 100) throw new AppException("Search query must be at most 100 characters", HttpStatus.BAD_REQUEST);
            String escaped = java.util.regex.Pattern.quote(query.trim());
            filters.add(new Criteria().orOperator(
                    Criteria.where("title").regex(escaped, "i"),
                    Criteria.where("brandName").regex(escaped, "i"),
                    Criteria.where("sku").regex(escaped, "i"),
                    Criteria.where("productCode").regex(escaped, "i"),
                    Criteria.where("technicalName").regex(escaped, "i")
            ));
        }
        Query querySpec = new Query(filters.isEmpty() ? new Criteria() : new Criteria().andOperator(filters.toArray(Criteria[]::new)))
                .with(pageable);
        List<Product> content = mongoTemplate.find(querySpec, Product.class);
        long total = mongoTemplate.count(Query.of(querySpec).limit(-1).skip(-1), Product.class);
        return new org.springframework.data.domain.PageImpl<>(content, pageable, total);
    }

    @Override public Product getById(String id) { return findProduct(id); }

    @Override
    public Product create(String adminId, AdminProductWriteRequest request) {
        return create(adminId, request, null);
    }

    @Override
    public Product create(String adminId, AdminProductWriteRequest request, List<MultipartFile> files) {
        String safeSellerId = (request != null && request.getSellerId() != null && !request.getSellerId().isBlank())
                ? request.getSellerId().trim()
                : null;
        if (safeSellerId != null) {
            User seller = mongoTemplate.findById(safeSellerId, User.class);
            if (seller == null || seller.getRole() != com.ebs.biocrop.entity.enums.UserRole.ROLE_SELLER
                    || Boolean.TRUE.equals(seller.getIsDeleted())) throw new ResourceNotFoundException("Seller", "id", safeSellerId);
            if (Boolean.TRUE.equals(seller.getIsBlocked())) throw new AppException("A blocked seller cannot receive new product listings", HttpStatus.CONFLICT);
        }

        List<MultipartFile> activeFiles = files == null ? List.of()
                : files.stream().filter(java.util.Objects::nonNull).toList();

        if (!activeFiles.isEmpty()) {
            if (activeFiles.size() > MAX_PRODUCT_IMAGES) {
                throw new AppException(
                        "Upload between 1 and " + MAX_PRODUCT_IMAGES + " product images per request",
                        HttpStatus.BAD_REQUEST);
            }
            for (MultipartFile file : activeFiles) {
                imageVariants.validateImage(file);
            }
        }

        Product created = sellerProducts.create(safeSellerId, request);
        if (request != null && request.getAverageRating() != null) {
            created.setAverageRating(normalizeAverageRating(request.getAverageRating()));
            created = saveAndInvalidatePublicCatalog(created);
        }

        if (!activeFiles.isEmpty()) {
            try {
                return addImages(created.getId(), activeFiles);
            } catch (RuntimeException uploadFailure) {
                try {
                    permanentlyDelete(created.getId());
                } catch (RuntimeException cleanupFailure) {
                    uploadFailure.addSuppressed(cleanupFailure);
                }
                throw uploadFailure;
            }
        }

        return created;
    }

    @Override
    public Product update(String id, AdminProductUpdateRequest request) {
        if (request == null || !request.hasChanges()) {
            throw new AppException("At least one product field must be provided", HttpStatus.BAD_REQUEST);
        }
        Product current = findProduct(id);
        if (Boolean.TRUE.equals(current.getIsDeleted())) {
            throw new AppException("Deleted products must be restored before editing", HttpStatus.CONFLICT);
        }

        // Ownership validation & assignment for unassigned (platform) products
        boolean assignedToDealerSeller = false;
        double assignedDealerCommission = 0.0;
        if (request.getSellerId() != null && !request.getSellerId().isBlank()) {
            String requestedSellerId = request.getSellerId().trim();
            if (current.getSellerId() != null && !current.getSellerId().isBlank()
                    && !current.getSellerId().equals(requestedSellerId)) {
                throw new AppException("Product ownership cannot be changed", HttpStatus.CONFLICT);
            }
            if (current.getSellerId() == null || current.getSellerId().isBlank()) {
                User seller = mongoTemplate.findById(requestedSellerId, User.class);
                if (seller == null) {
                    throw new ResourceNotFoundException("Seller", "id", requestedSellerId);
                }
                current.setSellerId(seller.getId());
                if ("DEALER_COMMISSION".equalsIgnoreCase(seller.getPricingModel())) {
                    assignedToDealerSeller = true;
                    assignedDealerCommission = seller.getCommissionPercentage() != null
                            ? seller.getCommissionPercentage() : 0.0;
                    current.setIsMarketplace(false);
                } else {
                    current.setIsMarketplace(true);
                }
            }
        }

        // SKU uniqueness validation
        if (request.getSku() != null && !request.getSku().isBlank()) {
            String requestedSku = request.getSku().trim();
            if (!requestedSku.equalsIgnoreCase(current.getSku())) {
                throw new AppException("Product SKU is system-managed and cannot be changed", HttpStatus.CONFLICT);
            }
        }

        // Apply provided non-null fields
        if (request.getHsnCode() != null) current.setHsnCode(request.getHsnCode().trim());
        if (request.getGst() != null) current.setGst(request.getGst());
        if (request.getTitle() != null) {
            if (request.getTitle().isBlank()) throw new AppException("Product title cannot be blank", HttpStatus.BAD_REQUEST);
            current.setTitle(request.getTitle().trim());
        }
        if (request.getBrandName() != null) current.setBrandName(request.getBrandName().trim());
        if (request.getTechnicalName() != null) current.setTechnicalName(request.getTechnicalName().trim());
        if (request.getDescription() != null) current.setDescription(request.getDescription());
        if (request.getCategoryId() != null) {
            if (request.getCategoryId().isBlank()) throw new AppException("Category ID cannot be blank", HttpStatus.BAD_REQUEST);
            current.setCategoryId(request.getCategoryId().trim());
        }
        if (request.getSubCategoryIds() != null) {
            List<String> cleanedSubs = request.getSubCategoryIds().stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .distinct()
                    .toList();
            current.setSubCategoryIds(new ArrayList<>(cleanedSubs));
            if ((current.getCategoryId() == null || current.getCategoryId().isBlank()) && !cleanedSubs.isEmpty()) {
                current.setCategoryId(cleanedSubs.get(0));
            }
        }
        if (request.getRefundPolicy() != null) current.setRefundPolicy(request.getRefundPolicy().trim());
        if (request.getProductWeight() != null) current.setProductWeight(request.getProductWeight());
        if (request.getProductWeightUnit() != null) {
            current.setProductWeightUnit(request.getProductWeightUnit().trim().toLowerCase(Locale.ROOT));
        }
        if (request.getAverageRating() != null) {
            current.setAverageRating(normalizeAverageRating(request.getAverageRating()));
        }
        if (request.getIsMarketplace() != null) {
            current.setIsMarketplace(request.getIsMarketplace());
        } else if (current.getIsMarketplace() == null) {
            current.setIsMarketplace(Boolean.TRUE);
        }

        // Variants update (if provided)
        if (request.getVariants() != null) {
            if (request.getVariants().isEmpty()) {
                throw new AppException("At least one product variant is required", HttpStatus.BAD_REQUEST);
            }
            Set<String> existingVariantIds = current.getVariants() == null ? Set.of() : current.getVariants().stream()
                    .map(ProductVariant::getId).filter(java.util.Objects::nonNull).map(v -> v.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
            List<ProductVariant> submittedVariants = request.getVariants().stream()
                    .map(SellerProductWriteRequest.VariantWriteRequest::toVariant)
                    .toList();
            List<ProductVariant> sanitized = sanitizeVariants(submittedVariants, current.getVariants(), current.getSku());
            normalizeDefaultVariants(sanitized);
            current.setVariants(new ArrayList<>(sanitized));

            Set<String> retainedVariantIds = sanitized.stream()
                    .map(ProductVariant::getId).filter(java.util.Objects::nonNull).map(v -> v.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
            List<String> removedVariantIds = existingVariantIds.stream().filter(v -> !retainedVariantIds.contains(v)).toList();
            for (String variantId : removedVariantIds) cartService.removeVariantFromAllCarts(variantId);
            removeWishlistReferences(removedVariantIds);
        }
        if (assignedToDealerSeller && current.getVariants() != null) {
            for (ProductVariant variant : current.getVariants()) {
                variant.setSwg(0.0);
                variant.setDisplayRate(0.0);
                variant.setPrintedMrp(0.0);
                variant.setCourierCharges(0.0);
                variant.setCodCharge(0.0);
                variant.setDiscountOnMrpRs(0.0);
                variant.setDiscountPercentage(0.0);
                variant.setStock(0);
                variant.setCommissionPercentage(assignedDealerCommission);
            }
            current.setIsAvailable(false);
        }


        sellerProducts.validateProduct(current);
        if (current.getStatus() == null || current.getStatus().isBlank()) {
            current.setStatus("ACTIVE");
        }
        if (current.getIsAvailable() == null) {
            current.setIsAvailable(true);
        }
        boolean hasSellableVariant = current.getVariants() != null
                && current.getVariants().stream().anyMatch(v ->
                        v.getStock() != null && v.getStock() > 0
                                && v.getDisplayRate() != null && v.getDisplayRate() > 0);
        if (!hasSellableVariant) {
            current.setIsAvailable(false);
        }
        if (current.getIsFeatured() == null) {
            current.setIsFeatured(false);
        }
        current.setUpdatedAt(LocalDateTime.now());
        return saveAndInvalidatePublicCatalog(current);
    }

    @Override
    public Product update(String id, AdminProductWriteRequest request) {
        AdminProductUpdateRequest updateRequest = new AdminProductUpdateRequest();
        updateRequest.setSellerId(request.getSellerId());
        updateRequest.setSku(request.getSku());
        updateRequest.setHsnCode(request.getHsnCode());
        updateRequest.setGst(request.getGst());
        updateRequest.setTitle(request.getTitle());
        updateRequest.setBrandName(request.getBrandName());
        updateRequest.setTechnicalName(request.getTechnicalName());
        updateRequest.setDescription(request.getDescription());
        updateRequest.setCategoryId(request.getCategoryId());
        updateRequest.setSubCategoryIds(request.getSubCategoryIds());
        updateRequest.setRefundPolicy(request.getRefundPolicy());
        updateRequest.setProductWeight(request.getProductWeight());
        updateRequest.setProductWeightUnit(request.getProductWeightUnit());
        updateRequest.setAverageRating(request.getAverageRating());
        updateRequest.setIsMarketplace(request.getIsMarketplace());
        updateRequest.setVariants(request.getVariants());
        return update(id, updateRequest);
    }

    @Override
    public Product patch(String id, AdminProductPatchRequest request) {
        AdminProductUpdateRequest updateRequest = new AdminProductUpdateRequest();
        updateRequest.setSku(request.getSku());
        updateRequest.setHsnCode(request.getHsnCode());
        updateRequest.setGst(request.getGst());
        updateRequest.setTitle(request.getTitle());
        updateRequest.setBrandName(request.getBrandName());
        updateRequest.setTechnicalName(request.getTechnicalName());
        updateRequest.setDescription(request.getDescription());
        updateRequest.setCategoryId(request.getCategoryId());
        updateRequest.setSubCategoryIds(request.getSubCategoryIds());
        updateRequest.setRefundPolicy(request.getRefundPolicy());
        updateRequest.setProductWeight(request.getProductWeight());     
        updateRequest.setProductWeightUnit(request.getProductWeightUnit());
        updateRequest.setAverageRating(request.getAverageRating());
        updateRequest.setIsMarketplace(request.getIsMarketplace());
        updateRequest.setVariants(request.getVariants());
        return update(id, updateRequest);
    }

    private Double normalizeAverageRating(Double value) {
        if (value == null || !Double.isFinite(value) || value < 0.0 || value > 5.0) {
            throw new AppException("Average rating must be between 0.0 and 5.0", HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    private List<ProductDimensions> normalizeDimensions(List<ProductDimensions> values) {
        if (values == null) return List.of();
        return values.stream().filter(java.util.Objects::nonNull)
                .map(value -> new ProductDimensions(value.getLength(), value.getWidth(), value.getHeight(), "cm"))
                .toList();
    }

    private List<ProductVariant> sanitizeVariants(List<ProductVariant> submitted, List<ProductVariant> current) {
        return sanitizeVariants(submitted, current, null);
    }

    private List<ProductVariant> sanitizeVariants(List<ProductVariant> submitted, List<ProductVariant> current, String productSku) {
        List<ProductVariant> currentList = current != null ? current : List.of();
        boolean hasExplicitDefault = submitted.stream().anyMatch(v -> Boolean.TRUE.equals(v.getIsDefault()));
        Set<String> retainedIds = new HashSet<>();
        List<ProductVariant> result = new ArrayList<>();
        for (ProductVariant input : submitted) {
            ProductVariant prior = null;
            if (input.getId() != null && !input.getId().isBlank()) {
                prior = currentList.stream()
                        .filter(v -> v.getId() != null && v.getId().equalsIgnoreCase(input.getId().trim()))
                        .findFirst().orElse(null);
            }
            if (prior == null && input.getSku() != null && !input.getSku().isBlank()) {
                prior = currentList.stream()
                        .filter(v -> v.getSku() != null && v.getSku().equalsIgnoreCase(input.getSku().trim())
                                && (v.getId() == null || !retainedIds.contains(v.getId().toLowerCase(Locale.ROOT))))
                        .findFirst().orElse(null);
            }

            boolean retain = prior != null && retainedIds.add(prior.getId().toLowerCase(Locale.ROOT));
            ProductVariant clean = new ProductVariant();
            clean.setId(retain ? prior.getId() : (input.getId() != null && ObjectId.isValid(input.getId()) ? input.getId() : new ObjectId().toHexString()));
            clean.setSku(prior != null ? prior.getSku() : null);
            if (clean.getSku() == null || clean.getSku().isBlank()) {
                clean.setSku(SellerCodeService.variantSku(productSku, nextVariantNumber(currentList, result)));
            }
            clean.setLabel(input.getLabel() != null && !input.getLabel().isBlank() ? input.getLabel() : "Variant " + (result.size() + 1));
            String unit = input.getUnit() == null ? "ml" : input.getUnit().trim().toLowerCase(Locale.ROOT);
            clean.setUnit(unit.isBlank() ? "ml" : unit);
            clean.setPackSize(input.getPackSize() != null && input.getPackSize() > 0 ? input.getPackSize() : 1);
            clean.setPackQuantity(input.getPackQuantity() != null && input.getPackQuantity() > 0 ? input.getPackQuantity() : 1);
            clean.setShippedBy(input.getShippedBy() == null || input.getShippedBy().isBlank() ? "essentialbiocropscience" : input.getShippedBy().trim());
            clean.setShippingThrough(input.getShippingThrough() == null ? "" : input.getShippingThrough().trim());
            clean.setSwg(input.getSwg());
            clean.setProductWeight(input.getProductWeight());
            clean.setProductWeightUnit(input.getProductWeightUnit() == null || input.getProductWeightUnit().isBlank() ? "g" : input.getProductWeightUnit().trim().toLowerCase(Locale.ROOT));
            clean.setDimensions(input.getDimensions() == null || input.getDimensions().isEmpty()
                    ? List.of(new ProductDimensions(20.0, 10.0, 10.0, "cm"))
                    : normalizeDimensions(input.getDimensions()));

            clean.setDisplayRate(input.getDisplayRate());
            clean.setPrintedMrp(input.getPrintedMrp());
            clean.setCommissionPercentage(input.getCommissionPercentage());
            clean.setCourierCharges(input.getCourierCharges());
            clean.setGstPercentage(input.getGstPercentage());
            clean.setDiscountOnMrpRs(input.getDiscountOnMrpRs());
            clean.setDiscountPercentage(input.getDiscountPercentage());
            clean.setPaymentMethod(input.getPaymentMethod());
            if (input.getPaymentMethod() == com.ebs.biocrop.entity.enums.PaymentMethod.PREPAID) {
                clean.setIsPrepaidAllowed(true);
                clean.setIsPartialPaymentAllowed(false);
            } else if (input.getPaymentMethod() == com.ebs.biocrop.entity.enums.PaymentMethod.PARTIAL
                    || input.getPaymentMethod() == com.ebs.biocrop.entity.enums.PaymentMethod.BOTH) {
                clean.setIsPrepaidAllowed(true);
                clean.setIsPartialPaymentAllowed(true);
            } else {
                clean.setIsPrepaidAllowed(input.getIsPrepaidAllowed());
                clean.setIsPartialPaymentAllowed(input.getIsPartialPaymentAllowed());
            }
            clean.setMinimumPartialPaymentPercentage(input.getMinimumPartialPaymentPercentage());
            clean.setCodCharge(input.getCodCharge());
            clean.setStock(input.getStock() != null && input.getStock() >= 0 ? input.getStock() : 0);
            clean.setDisplayOrder(input.getDisplayOrder() != null ? input.getDisplayOrder() : (result.size() + 1));
            clean.setIsDefault(hasExplicitDefault
                    ? Boolean.TRUE.equals(input.getIsDefault())
                    : (prior != null && Boolean.TRUE.equals(prior.getIsDefault())));
            result.add(clean);
        }
        return List.copyOf(result);
    }

    @Override public Product addVariant(String productId, AdminProductVariantWriteRequest request) {
        Product product = getEditableProduct(productId);
        if (product.getVariants() == null) product.setVariants(new ArrayList<>());
        ProductVariant added = request.toProductVariant();
        added.setId(new ObjectId().toHexString());
        added.setSku(SellerCodeService.variantSku(product.getSku(), nextVariantNumber(product.getVariants(), List.of())));
        if (Boolean.TRUE.equals(request.getIsDefault())) {
            for (ProductVariant v : product.getVariants()) {
                v.setIsDefault(false);
            }
            added.setIsDefault(true);
        } else if (product.getVariants().isEmpty()) {
            added.setIsDefault(true);
        } else {
            added.setIsDefault(false);
        }
        product.getVariants().add(added);
        return validateAndSaveVariantChange(product);
    }

    @Override public Product updateVariant(String productId, String variantId, AdminProductVariantWriteRequest request) {
        Product product = getEditableProduct(productId);
        ProductVariant existing = findVariant(product, variantId);
        ProductVariant replacement = request.toProductVariant();
        if (request.getSku() != null && !request.getSku().isBlank()
                && !request.getSku().trim().equalsIgnoreCase(existing.getSku())) {
            throw new AppException("Variant SKU is system-managed and cannot be changed", HttpStatus.CONFLICT);
        }
        replacement.setId(existing.getId());
        replacement.setDisplayOrder(existing.getDisplayOrder());
        replacement.setSku(existing.getSku());
        Boolean targetDefault = request.getIsDefault() != null ? request.getIsDefault() : existing.getIsDefault();
        if (Boolean.TRUE.equals(targetDefault)) {
            for (ProductVariant v : product.getVariants()) {
                v.setIsDefault(false);
            }
            replacement.setIsDefault(true);
        } else {
            replacement.setIsDefault(false);
        }
        replaceVariant(product, existing, replacement);
        Product saved = validateAndSaveVariantChange(product);
        if (replacement.getStock() != null) {
            webSocketService.broadcast("inventory:stock_update", Map.of(
                    "productId", productId,
                    "variantId", variantId,
                    "stock", replacement.getStock()
            ));
        }
        return saved;
    }

    @Override public Product patchVariant(String productId, String variantId, AdminProductVariantPatchRequest patch) {
        if (!patch.hasChanges()) throw new AppException("At least one variant field must be provided", HttpStatus.BAD_REQUEST);
        Product product = getEditableProduct(productId);
        ProductVariant current = findVariant(product, variantId);
        if (patch.getSku() != null && !patch.getSku().isBlank()
                && !patch.getSku().trim().equalsIgnoreCase(current.getSku())) {
            throw new AppException("Variant SKU is system-managed and cannot be changed", HttpStatus.CONFLICT);
        }
        ProductVariant updated = copyVariant(current);
        if (patch.getLabel()!=null) updated.setLabel(patch.getLabel());
        if (patch.getUnit()!=null) updated.setUnit(patch.getUnit());
        if (patch.getPackSize()!=null) updated.setPackSize(patch.getPackSize());
        if (patch.getPackQuantity()!=null) updated.setPackQuantity(patch.getPackQuantity());
        if (patch.getShippedBy()!=null) updated.setShippedBy(patch.getShippedBy());
        if (patch.getShippingThrough()!=null) updated.setShippingThrough(patch.getShippingThrough());
        if (patch.getSwg()!=null) updated.setSwg(patch.getSwg());
        if (patch.getProductWeight()!=null) updated.setProductWeight(patch.getProductWeight());
        if (patch.getProductWeightUnit()!=null) updated.setProductWeightUnit(patch.getProductWeightUnit().trim().toLowerCase(Locale.ROOT));
        if (patch.getDimensions()!=null) updated.setDimensions(normalizeDimensions(patch.getDimensions()));
        if (patch.getDisplayRate()!=null) updated.setDisplayRate(patch.getDisplayRate());
        if (patch.getPrintedMrp()!=null) updated.setPrintedMrp(patch.getPrintedMrp());
        if (patch.getCommissionPercentage()!=null) updated.setCommissionPercentage(patch.getCommissionPercentage());
        if (patch.getCourierCharges()!=null) updated.setCourierCharges(patch.getCourierCharges());
        if (patch.getGstPercentage()!=null) updated.setGstPercentage(patch.getGstPercentage());
        if (patch.getDiscountOnMrpRs()!=null) updated.setDiscountOnMrpRs(patch.getDiscountOnMrpRs());
        if (patch.getDiscountPercentage()!=null) updated.setDiscountPercentage(patch.getDiscountPercentage());
        if (patch.getPaymentMethod()!=null) updated.setPaymentMethod(patch.getPaymentMethod());
        if (patch.getIsPrepaidAllowed()!=null) updated.setIsPrepaidAllowed(patch.getIsPrepaidAllowed());
        if (patch.getIsPartialPaymentAllowed()!=null) updated.setIsPartialPaymentAllowed(patch.getIsPartialPaymentAllowed());
        if (patch.getMinimumPartialPaymentPercentage()!=null) updated.setMinimumPartialPaymentPercentage(patch.getMinimumPartialPaymentPercentage());
        if (patch.getCodCharge()!=null) updated.setCodCharge(patch.getCodCharge());
        if (patch.getStock()!=null) updated.setStock(patch.getStock());
        if (patch.getIsDefault() != null) {
            if (Boolean.TRUE.equals(patch.getIsDefault())) {
                for (ProductVariant v : product.getVariants()) {
                    v.setIsDefault(false);
                }
                updated.setIsDefault(true);
            } else {
                updated.setIsDefault(false);
            }
        }
        replaceVariant(product, current, updated);
        boolean hasAnyStock = product.getVariants() != null
                && product.getVariants().stream().anyMatch(v -> v.getStock() != null && v.getStock() > 0);
        if (!hasAnyStock) {
            product.setIsAvailable(false);
        }
        Product saved = validateAndSaveVariantChange(product);
        if (patch.getStock() != null) {
            webSocketService.broadcast("inventory:stock_update", Map.of(
                    "productId", productId,
                    "variantId", variantId,
                    "stock", updated.getStock() != null ? updated.getStock() : 0
            ));
        }
        return saved;
    }

    private int nextVariantNumber(List<ProductVariant> existing, List<ProductVariant> assigned) {
        int max = 0;
        if (existing != null) for (ProductVariant variant : existing) max = Math.max(max, variantNumber(variant.getSku()));
        if (assigned != null) for (ProductVariant variant : assigned) max = Math.max(max, variantNumber(variant.getSku()));
        return max + 1;
    }

    private int variantNumber(String sku) {
        if (sku == null) return 0;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("-V(\\d+)$").matcher(sku);
        if (!matcher.find()) return 0;
        try { return Integer.parseInt(matcher.group(1)); } catch (NumberFormatException ignored) { return 0; }
    }

    @Override public Product setDefaultVariant(String productId, String variantId, boolean isDefault) {
        Product product = getEditableProduct(productId);
        ProductVariant target = findVariant(product, variantId);
        if (isDefault) {
            for (ProductVariant v : product.getVariants()) {
                boolean match = v.getId() != null && v.getId().equalsIgnoreCase(target.getId());
                v.setIsDefault(match);
            }
        } else {
            target.setIsDefault(false);
        }
        return validateAndSaveVariantChange(product);
    }

    @Override public Product deleteVariant(String productId, String variantId) {
        Product product = getEditableProduct(productId);
        ProductVariant variant = findVariant(product, variantId);
        if (product.getVariants().size() <= 1)
            throw new AppException("A product must retain at least one variant; delete the product instead", HttpStatus.CONFLICT);
        boolean wasDefault = Boolean.TRUE.equals(variant.getIsDefault());
        product.getVariants().remove(variant);
        if (wasDefault) {
            for (int i = 0; i < product.getVariants().size(); i++) {
                product.getVariants().get(i).setIsDefault(i == 0);
            }
        } else {
            normalizeDefaultVariants(product.getVariants());
        }
        Product saved = validateAndSaveVariantChange(product);
        cartService.removeVariantFromAllCarts(variant.getId());
        removeWishlistReferences(List.of(variant.getId()));
        return saved;
    }

    private void normalizeDefaultVariants(List<ProductVariant> variants) {
        if (variants == null || variants.isEmpty()) return;
        boolean foundDefault = false;
        for (ProductVariant v : variants) {
            if (Boolean.TRUE.equals(v.getIsDefault())) {
                if (!foundDefault) {
                    foundDefault = true;
                } else {
                    v.setIsDefault(false);
                }
            }
        }
        if (!foundDefault) {
            variants.get(0).setIsDefault(true);
        }
    }

    private Product getEditableProduct(String id) {
        Product product = findProduct(id);
        if (Boolean.TRUE.equals(product.getIsDeleted()))
            throw new AppException("Deleted products must be restored before editing", HttpStatus.CONFLICT);
        return product;
    }

    private ProductVariant findVariant(Product product, String variantId) {
        if (variantId == null || !ObjectId.isValid(variantId.trim()))
            throw new AppException("Variant ID must be a valid ID", HttpStatus.BAD_REQUEST);
        return product.getVariants() == null ? missingVariant(variantId) : product.getVariants().stream()
                .filter(v -> v.getId() != null && v.getId().equalsIgnoreCase(variantId.trim())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Product variant", "id", variantId));
    }

    private ProductVariant missingVariant(String variantId) {
        throw new ResourceNotFoundException("Product variant", "id", variantId);
    }

    private void replaceVariant(Product product, ProductVariant oldValue, ProductVariant newValue) {
        int index = product.getVariants().indexOf(oldValue);
        product.getVariants().set(index, newValue);
    }

    private Product validateAndSaveVariantChange(Product product) {
        sellerProducts.validateProduct(product);
        // Status and visibility preserved for admin variant operations
        product.setUpdatedAt(LocalDateTime.now());
        return saveAndInvalidatePublicCatalog(product);
    }

    private ProductVariant copyVariant(ProductVariant source) {
        ProductVariant copy = new ProductVariant();
        copy.setId(source.getId()); copy.setSku(source.getSku()); copy.setDisplayOrder(source.getDisplayOrder()); copy.setIsDefault(source.getIsDefault());
        copy.setLabel(source.getLabel()); copy.setUnit(source.getUnit()); copy.setPackSize(source.getPackSize());
        copy.setPackQuantity(source.getPackQuantity());
        copy.setShippedBy(source.getShippedBy()); copy.setSwg(source.getSwg());
        copy.setProductWeight(source.getProductWeight()); copy.setProductWeightUnit(source.getProductWeightUnit());
        copy.setDimensions(normalizeDimensions(source.getDimensions()));
        copy.setDisplayRate(source.getDisplayRate()); copy.setPrintedMrp(source.getPrintedMrp());
        copy.setDiscountOnMrpRs(source.getDiscountOnMrpRs()); copy.setGstPercentage(source.getGstPercentage());
        copy.setDiscountPercentage(source.getDiscountPercentage()); copy.setStock(source.getStock());
        copyVariantPricingSettings(source, copy);
        return copy;
    }

    private void copyVariantPricingSettings(ProductVariant source, ProductVariant target) {
        target.setCommissionPercentage(source.getCommissionPercentage());
        target.setCourierCharges(source.getCourierCharges());
        target.setPaymentMethod(source.getPaymentMethod());
        target.setIsPrepaidAllowed(source.getIsPrepaidAllowed());
        target.setIsPartialPaymentAllowed(source.getIsPartialPaymentAllowed());
        target.setMinimumPartialPaymentPercentage(source.getMinimumPartialPaymentPercentage());
        target.setShippingThrough(source.getShippingThrough());
        target.setCodCharge(source.getCodCharge());
    }

    @Override public Product softDelete(String id) {
        Product p=findProduct(id);
        if (Boolean.TRUE.equals(p.getIsDeleted())) { invalidatePublicCatalog(); return p; }
        p.setStatus("INACTIVE"); p.setIsAvailable(false); p.setIsFeatured(false); p.setIsDeleted(true);
        p.setDeletedAt(LocalDateTime.now()); p.setUpdatedAt(LocalDateTime.now());
        Product saved = saveAndInvalidatePublicCatalog(p);
        webSocketService.broadcast("products:delete", Map.of(
                "productId", id,
                "isPermanent", false
        ));
        return saved;
    }

    @Override public Product restore(String id) {
        Product p=findProduct(id);
        if (!Boolean.TRUE.equals(p.getIsDeleted())) { invalidatePublicCatalog(); return p; }
        p.setIsDeleted(false); p.setDeletedAt(null); p.setStatus("INACTIVE"); p.setIsAvailable(false); p.setIsFeatured(false);
        p.setUpdatedAt(LocalDateTime.now()); return saveAndInvalidatePublicCatalog(p);
    }

    @Override public void permanentlyDelete(String id) {
        permanentlyDeleteMany(List.of(id));
    }

    @Override
    public List<String> permanentlyDeleteMany(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> deletedIds = new ArrayList<>();
        List<String> allVariantIds = new ArrayList<>();

        for (String id : ids) {
            Product product = products.findById(id).orElse(null);
            if (product == null) {
                product = products.findByProductCode(id).orElse(null);
            }
            if (product == null) {
                product = products.findBySku(id).orElse(null);
            }
            if (product != null) {
                String actualId = product.getId();
                if (product.getProductImages() != null && product.getSellerId() != null) {
                    for (ProductImage image : product.getProductImages()) {
                        try {
                            imageStorage.deleteImageVariants(sellerFolder(product), actualId, image);
                        } catch (Exception ignored) {}
                    }
                }
                if (product.getVariants() != null) {
                    product.getVariants().stream()
                            .map(ProductVariant::getId)
                            .filter(java.util.Objects::nonNull)
                            .forEach(allVariantIds::add);
                }
                try {
                    cartService.removeProductFromAllCarts(actualId);
                } catch (Exception ignored) {}

                products.delete(product);
                deletedIds.add(actualId);
                webSocketService.broadcast("products:delete", Map.of(
                        "productId", actualId,
                        "isPermanent", true
                ));
            }
        }

        if (!deletedIds.isEmpty()) {
            removeWishlistReferences(allVariantIds);
            invalidatePublicCatalog();
            webSocketService.broadcast("products:refresh", Map.of(
                    "message", "Catalog invalidated",
                    "deletedCount", deletedIds.size(),
                    "timestamp", java.time.Instant.now().toString()
            ));
        }

        return deletedIds;
    }

    private void removeWishlistReferences(List<String> variantIds) {
        if (variantIds.isEmpty()) return;
        String lastId = null;
        while (true) {
            Query pageQuery = Query.query(Criteria.where("variantIds").in(variantIds))
                    .with(Sort.by(Sort.Direction.ASC, "_id")).limit(500);
            if (lastId != null) pageQuery.addCriteria(Criteria.where("_id").gt(lastId));
            List<com.ebs.biocrop.entity.Wishlist> batch = mongoTemplate.find(pageQuery, com.ebs.biocrop.entity.Wishlist.class);
            if (batch.isEmpty()) break;
            for (com.ebs.biocrop.entity.Wishlist wishlist : batch) {
                org.springframework.data.mongodb.core.query.Update update = new org.springframework.data.mongodb.core.query.Update()
                        .pullAll("variantIds", variantIds.toArray()).set("updatedAt", LocalDateTime.now());
                for (String variantId : variantIds) update.unset("variantProductIds." + variantId);
                mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(wishlist.getId())), update, com.ebs.biocrop.entity.Wishlist.class);
                lastId = wishlist.getId();
            }
        }
    }

    @Override
    public Product review(String id, boolean approved) {
        Product product = findProduct(id);
        ensureNotDeleted(product);
        if (approved) {
            if (product.getProductImages() == null || product.getProductImages().isEmpty()) {
                throw new AppException(
                        "At least one product image is required before approval",
                        HttpStatus.CONFLICT);
            }
            if (product.getSellerId() == null || product.getSellerId().isBlank()) {
                throw new AppException("Only seller-owned listings can be approved", HttpStatus.CONFLICT);
            }
            Category category = product.getCategoryId() == null ? null : categories.findById(product.getCategoryId())
                    .filter(item -> !Boolean.FALSE.equals(item.getIsActive()))
                    .filter(item -> item.getLevel() != null && item.getLevel() >= 0 && item.getLevel() <= 2)
                    .orElse(null);
            if (category == null) {
                throw new AppException("Product category is missing, inactive, or outside the supported depth", HttpStatus.CONFLICT);
            }
            validatePublishReady(product);
        }
        product.setStatus(approved ? "ACTIVE" : "INACTIVE");
        product.setIsAvailable(approved);
        if (!approved) product.setIsFeatured(false);
        product.setUpdatedAt(LocalDateTime.now());
        Product saved = saveAndInvalidatePublicCatalog(product);
        if (saved.getSellerId() != null && !saved.getSellerId().isBlank()) {
            webSocketService.sendToUser(saved.getSellerId(), "products:review_status", Map.of(
                    "productId", saved.getId(),
                    "title", saved.getTitle() != null ? saved.getTitle() : "",
                    "status", approved ? "APPROVED" : "REJECTED"
            ));
        }
        return saved;
    }

    private void validatePublishReady(Product product) {
        if (product.getVariants() == null || product.getVariants().isEmpty()) {
            throw new AppException("At least one complete sellable variant is required before approval", HttpStatus.CONFLICT);
        }
        for (ProductVariant variant : product.getVariants()) {
            if (variant == null || variant.getLabel() == null || variant.getLabel().isBlank()
                    || "default title".equalsIgnoreCase(variant.getLabel().trim())) {
                throw new AppException("Every variant needs a specific package label before approval", HttpStatus.CONFLICT);
            }
            if (variant.getPackSize() == null || variant.getPackSize() <= 0
                    || variant.getUnit() == null || variant.getUnit().isBlank()
                    || variant.getPackQuantity() == null || variant.getPackQuantity() <= 0) {
                throw new AppException("Every variant needs a complete package size and quantity before approval", HttpStatus.CONFLICT);
            }
            if (variant.getDisplayRate() == null || !Double.isFinite(variant.getDisplayRate()) || variant.getDisplayRate() <= 0) {
                throw new AppException("Every variant needs a positive selling price before approval", HttpStatus.CONFLICT);
            }
            if (variant.getStock() == null || variant.getStock() < 0) {
                throw new AppException("Every variant needs a confirmed stock quantity before approval", HttpStatus.CONFLICT);
            }
            List<ProductDimensions> dimensions = variant.getDimensions();
            if (dimensions == null || dimensions.isEmpty() || dimensions.stream().anyMatch(d -> d == null
                    || !"cm".equalsIgnoreCase(d.getUnit()) || !positive(d.getLength())
                    || !positive(d.getWidth()) || !positive(d.getHeight()))) {
                throw new AppException("Every variant needs positive package dimensions in centimeters before approval", HttpStatus.CONFLICT);
            }
        }
    }

    private boolean positive(Double value) {
        return value != null && Double.isFinite(value) && value > 0;
    }

    @Override
    public Product setAvailability(String id, boolean available) {
        Product product = findProduct(id);
        ensureNotDeleted(product);
        if (available && !"ACTIVE".equalsIgnoreCase(product.getStatus())) {
            throw new AppException("Only an approved product can be made available", HttpStatus.CONFLICT);
        }
        product.setIsAvailable(available);
        product.setUpdatedAt(LocalDateTime.now());
        return saveAndInvalidatePublicCatalog(product);
    }

    @Override
    public Product setFeatured(String id, boolean featured) {
        Product product = findProduct(id);
        ensureNotDeleted(product);
        if (featured && (!"ACTIVE".equalsIgnoreCase(product.getStatus())
                || !Boolean.TRUE.equals(product.getIsAvailable()))) {
            throw new AppException("Only an active, available product can be featured", HttpStatus.CONFLICT);
        }
        product.setIsFeatured(featured);
        product.setUpdatedAt(LocalDateTime.now());
        return saveAndInvalidatePublicCatalog(product);
    }

    @Override
    public Product assignCollections(String productId, ProductCollectionAssignmentRequest request) {
        Product product = findProduct(productId);
        ensureNotDeleted(product);
        Set<String> collectionIds = normalizeObjectIds(request.collectionIds(), "collection");
        Set<String> subCollectionIds = normalizeObjectIds(request.subCollectionIds(), "subcollection");
        List<String> assigned = new ArrayList<>();
        List<String> assignedSubcollections = new ArrayList<>();
        for (String collectionId : collectionIds) {
            ProductCollection collection = collections.findById(collectionId)
                    .filter(value -> Boolean.TRUE.equals(value.getIsActive()))
                    .orElseThrow(() -> new AppException(
                            "Every selected collection must exist and be active", HttpStatus.BAD_REQUEST));
            assigned.add(collectionId);
            if (collection.getSubCollections() == null) continue;
            for (String subCollectionId : subCollectionIds) {
                ProductCollection.SubCollection sub = collection.getSubCollections().stream()
                        .filter(value -> value.getId() != null
                                && subCollectionId.equals(value.getId().toHexString())
                                && Boolean.TRUE.equals(value.getIsActive()))
                        .findFirst().orElse(null);
                if (sub != null) assignedSubcollections.add(subCollectionId);
            }
        }
        if (assignedSubcollections.size() != subCollectionIds.size()) {
            throw new AppException(
                    "Every selected subcollection must belong to one of the selected active collections",
                    HttpStatus.BAD_REQUEST);
        }
        assigned.addAll(assignedSubcollections);
        product.setAssignedCollections(assigned.stream().distinct().toList());
        product.setUpdatedAt(LocalDateTime.now());
        return saveAndInvalidatePublicCatalog(product);
    }

    @Override
    public int bulkAssignCollections(List<BulkProductCollectionUpdate> updates) {
        if (updates == null || updates.isEmpty()) return 0;

        Map<String, ProductCollection> activeCollections = collections.findAll().stream()
                .filter(c -> Boolean.TRUE.equals(c.getIsActive()) && c.getId() != null)
                .collect(Collectors.toMap(ProductCollection::getId, Function.identity(), (a, b) -> a));

        List<String> productIds = updates.stream()
                .map(BulkProductCollectionUpdate::productId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();

        Map<String, Product> productById = new java.util.HashMap<>();
        products.findAllById(productIds).forEach(p -> {
            if (!Boolean.TRUE.equals(p.getIsDeleted())) {
                productById.put(p.getId(), p);
            }
        });

        LocalDateTime now = LocalDateTime.now();
        List<Product> toSave = new ArrayList<>();
        for (BulkProductCollectionUpdate item : updates) {
            if (item.productId() == null) continue;
            Product product = productById.get(item.productId());
            if (product == null) continue;

            Set<String> collectionIds = normalizeObjectIds(
                    item.collectionIds() != null ? item.collectionIds() : List.of(), "collection");
            Set<String> subCollectionIds = normalizeObjectIds(
                    item.subCollectionIds() != null ? item.subCollectionIds() : List.of(), "subcollection");

            List<String> assigned = new ArrayList<>();
            List<String> assignedSubs = new ArrayList<>();
            for (String collectionId : collectionIds) {
                ProductCollection collection = activeCollections.get(collectionId);
                if (collection == null) {
                    throw new AppException("Every selected collection must exist and be active", HttpStatus.BAD_REQUEST);
                }
                assigned.add(collectionId);
                if (collection.getSubCollections() == null) continue;
                for (String subId : subCollectionIds) {
                    boolean found = collection.getSubCollections().stream()
                            .anyMatch(s -> s.getId() != null
                                    && subId.equals(s.getId().toHexString())
                                    && Boolean.TRUE.equals(s.getIsActive()));
                    if (found) assignedSubs.add(subId);
                }
            }
            if (assignedSubs.size() != subCollectionIds.size()) {
                throw new AppException(
                        "Every selected subcollection must belong to one of the selected active collections",
                        HttpStatus.BAD_REQUEST);
            }
            assigned.addAll(assignedSubs);
            product.setAssignedCollections(assigned.stream().distinct().toList());
            product.setUpdatedAt(now);
            toSave.add(product);
        }

        if (toSave.isEmpty()) return 0;
        products.saveAll(toSave);
        invalidatePublicCatalog();
        int updatedCount = toSave.size();
        runAfterCommit(() -> webSocketService.broadcast("products:update",
                Map.of("action", "BULK_COLLECTION_UPDATE", "count", updatedCount)));
        return updatedCount;
    }

    private Set<String> normalizeObjectIds(List<String> ids, String label) {
        Set<String> normalized = new java.util.LinkedHashSet<>();
        for (String id : ids) {
            if (!ObjectId.isValid(id)) {
                throw new AppException("Each " + label + " ID must be a valid MongoDB ObjectId", HttpStatus.BAD_REQUEST);
            }
            if (!normalized.add(new ObjectId(id).toHexString())) {
                throw new AppException("Duplicate " + label + " IDs are not allowed", HttpStatus.BAD_REQUEST);
            }
        }
        return normalized;
    }

    @Override
    public Product addImages(String productId, List<MultipartFile> files) {
        if (files == null || files.isEmpty() || files.size() > MAX_PRODUCT_IMAGES) {
            throw new AppException(
                    "Upload between 1 and 6 product images per request",
                    HttpStatus.BAD_REQUEST);
        }

        Product product = findProduct(productId);
        ensureNotDeleted(product);

        int currentImageCount = product.getProductImages() == null
                ? 0
                : product.getProductImages().size();
        int remainingSlots = Math.max(0, MAX_PRODUCT_IMAGES - currentImageCount);
        if (files.size() > remainingSlots && remainingSlots > 0) {
            throw new AppException(
                    "This product has only " + remainingSlots + " image slot(s) remaining",
                    HttpStatus.CONFLICT);
        } else if (remainingSlots <= 0) {
            throw new AppException(
                    "This product already has the maximum number of images (" + MAX_PRODUCT_IMAGES + ")",
                    HttpStatus.CONFLICT);
        }


        String sellerFolder = sellerFolder(product);

        if (files.stream().anyMatch(file -> file == null || file.isEmpty())) {
            throw new AppException("Uploaded image files must not be empty", HttpStatus.BAD_REQUEST);
        }

        // Validate the whole batch and reject oversized files before reading them into memory or writing to GCS.
        for (MultipartFile file : files) {
            imageVariants.validateImage(file);
        }

        List<ProductImage> uploadedImages = new ArrayList<>();

        try {
            for (MultipartFile file : files) {
                ProductImageVariantService.Variants variants =
                        imageVariants.createVariants(file.getBytes());
                ProductImage image = imageStorage.uploadImage(
                        sellerFolder,
                        product.getId(),
                        variants,
                        currentImageCount + uploadedImages.size());
                uploadedImages.add(image);
            }

            if (product.getProductImages() == null) {
                product.setProductImages(new ArrayList<>());
            }
            product.getProductImages().addAll(uploadedImages);
            product.setUpdatedAt(LocalDateTime.now());
            return saveAndInvalidatePublicCatalog(product);
        } catch (IOException readFailure) {
            AppException uploadFailure = new AppException(
                    "Could not read one of the uploaded image files",
                    HttpStatus.BAD_REQUEST);
            cleanupUploadedImages(product, uploadedImages, uploadFailure);
            throw uploadFailure;
        } catch (RuntimeException saveFailure) {
            cleanupUploadedImages(product, uploadedImages, saveFailure);
            throw saveFailure;
        }
    }

    private void cleanupUploadedImages(
            Product product,
            List<ProductImage> uploadedImages,
            RuntimeException failure) {
        String folder = sellerFolder(product);
        for (ProductImage image : uploadedImages) {
            try {
                imageStorage.deleteImageVariants(
                        folder,
                        product.getId(),
                        image);
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
        }
    }

    @Override
    public Product deleteImages(String productId, List<String> imageIds) {
        Product product = findProduct(productId);
        ensureNotDeleted(product);

        if (product.getProductImages() == null || product.getProductImages().isEmpty()) {
            throw new ResourceNotFoundException("Product image", "id", imageIds);
        }

        if (imageIds == null || imageIds.isEmpty()) {
            throw new AppException("At least one image ID is required", HttpStatus.BAD_REQUEST);
        }
        if (imageIds.size() > MAX_PRODUCT_IMAGES) {
            throw new AppException("At most 6 image IDs can be deleted at once", HttpStatus.BAD_REQUEST);
        }

        Set<String> requestedIds = new HashSet<>(imageIds);
        if (requestedIds.size() != imageIds.size()) {
            throw new AppException("Duplicate image IDs are not allowed", HttpStatus.BAD_REQUEST);
        }

        Map<String, ProductImage> imagesById = product.getProductImages().stream()
                .collect(Collectors.toMap(ProductImage::getId, Function.identity()));
        List<ProductImage> imagesToDelete = new ArrayList<>();
        for (String requestedId : imageIds) {
            ProductImage image = imagesById.get(requestedId);
            if (image == null) {
                throw new ResourceNotFoundException("Product image", "id", requestedId);
            }
            imagesToDelete.add(image);
        }

        product.getProductImages().removeAll(imagesToDelete);
        if (product.getProductImages().isEmpty()) {
            product.setStatus("INACTIVE");
            product.setIsAvailable(false);
            product.setIsFeatured(false);
        }
        for (int index = 0; index < product.getProductImages().size(); index++) {
            product.getProductImages().get(index).setDisplayOrder(index);
        }
        product.setUpdatedAt(LocalDateTime.now());

        Product saved = saveAndInvalidatePublicCatalog(product);

        // Delete from GCS only after MongoDB no longer references these images.
        String folder = sellerFolder(product);
        for (ProductImage image : imagesToDelete) {
            imageStorage.deleteImageVariants(
                    folder,
                    product.getId(),
                    image);
        }

        return saved;
    }

    private String sellerFolder(Product product) {
        return (product.getSellerId() != null && !product.getSellerId().isBlank())
                ? product.getSellerId().trim()
                : "platform";
    }

    private Product saveAndInvalidatePublicCatalog(Product product) {
        Product saved;
        try { saved = products.save(product); }
        catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new AppException("SKU is already in use", HttpStatus.CONFLICT);
        }
        invalidatePublicCatalog();
        runAfterCommit(() -> webSocketService.broadcast("products:update", saved));
        if (fastrrCatalogSyncService != null) {
            fastrrCatalogSyncService.syncProductAsync(saved);
        }
        if (googleMerchantSyncService != null) {
            googleMerchantSyncService.syncProductAsync(saved);
        }
        return saved;
    }

    private void invalidatePublicCatalog() {
        redisCache.invalidateRegionAfterCommit("public-products");
        redisCache.invalidateRegionAfterCommit("public-collections");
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

    private Product findProduct(String id) {
        return products.findById(id).orElseThrow(() -> new ResourceNotFoundException("Product", "id", id));
    }

    private void ensureNotDeleted(Product product) {
        if (Boolean.TRUE.equals(product.getIsDeleted())) throw new AppException("Deleted products must be restored before modification", HttpStatus.CONFLICT);
    }
}
