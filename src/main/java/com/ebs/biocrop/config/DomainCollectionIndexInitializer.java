package com.ebs.biocrop.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Ensures indexes on existing collections and creates the explicitly provisioned orders collection. */
@Component
public class DomainCollectionIndexInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DomainCollectionIndexInitializer.class);
    private final MongoTemplate mongoTemplate;
    @Value("${app.database.maintenance-mode.enabled:false}")
    private boolean maintenanceMode;

    public DomainCollectionIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (maintenanceMode) {
            log.info("Skipping domain collection index initialization in database maintenance mode.");
            return;
        }
        ensure("users", "uniq_user_phone", Map.of("phoneNumber", 1), new Index().on("phoneNumber", Sort.Direction.ASC)
                .unique().named("uniq_user_phone"));
        ensure("users", "uniq_user_email", Map.of("email", 1), new Index().on("email", Sort.Direction.ASC)
                .unique().partial(PartialIndexFilter.of(Criteria.where("email").type(2))).named("uniq_user_email"));
        ensure("users", "uniq_seller_code", Map.of("sellerCode", 1), new Index().on("sellerCode", Sort.Direction.ASC)
                .unique().partial(PartialIndexFilter.of(Criteria.where("sellerCode").type(2))).named("uniq_seller_code"));
        ensure("users", "user_password_reset_token_hash_idx", Map.of("passwordResetTokenHash", 1),
                new Index().on("passwordResetTokenHash", Sort.Direction.ASC).named("user_password_reset_token_hash_idx"));
        ensure("users", "user_role_created_idx", Map.of("role", 1, "createdAt", -1),
                new Index().on("role", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC).named("user_role_created_idx"));
        ensure("users", "user_blocked_created_idx", Map.of("isBlocked", 1, "createdAt", -1),
                new Index().on("isBlocked", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC).named("user_blocked_created_idx"));
        ensure("carts", "uniq_cart_user", Map.of("user", 1), new Index().on("user", Sort.Direction.ASC)
                .unique().named("uniq_cart_user"));
        ensure("carts", "cart_item_product_idx", Map.of("items.productId", 1),
                new Index().on("items.productId", Sort.Direction.ASC).named("cart_item_product_idx"));
        ensure("carts", "cart_item_variant_idx", Map.of("items.variantId", 1),
                new Index().on("items.variantId", Sort.Direction.ASC).named("cart_item_variant_idx"));
        ensure("wishlists", "uniq_wishlist_user", Map.of("user", 1), new Index().on("user", Sort.Direction.ASC)
                .unique().named("uniq_wishlist_user"));
        ensure("wishlists", "wishlist_variant_ids_idx", Map.of("variantIds", 1), new Index().on("variantIds", Sort.Direction.ASC).named("wishlist_variant_ids_idx"));

        ensure("categories", "category_parent_sort_idx", Map.of("parentId", 1, "displayOrder", 1), new Index().on("parentId", Sort.Direction.ASC)
                .on("displayOrder", Sort.Direction.ASC).named("category_parent_sort_idx"));
        ensure("categories", "category_parent_slug_unique_idx", Map.of("parentId", 1, "slug", 1), new Index().on("parentId", Sort.Direction.ASC)
                .on("slug", Sort.Direction.ASC).unique().named("category_parent_slug_unique_idx"));
        ensure("categories", "category_level_idx", Map.of("level", 1), new Index().on("level", Sort.Direction.ASC).named("category_level_idx"));

        if (!mongoTemplate.collectionExists("collections")) {
            try {
                mongoTemplate.createCollection("collections");
            } catch (Exception e) {
                log.warn("Could not create collections collection: {}", e.getMessage());
            }
        }
        ensure("collections", "uniq_collection_slug", Map.of("slug", 1), new Index().on("slug", Sort.Direction.ASC)
                .unique().named("uniq_collection_slug"));
        ensure("collections", "collection_active_priority_idx", Map.of("isActive", 1, "priority", 1, "name", 1),
                new Index().on("isActive", Sort.Direction.ASC).on("priority", Sort.Direction.ASC)
                        .on("name", Sort.Direction.ASC).named("collection_active_priority_idx"));

        ensure("merchandising_surfaces", "uniq_merch_surface_key", Map.of("surfaceKey", 1),
                new Index().on("surfaceKey", Sort.Direction.ASC).unique().named("uniq_merch_surface_key"));
        ensure("merchandising_surfaces", "idx_merch_type_order", Map.of("surfaceType", 1, "sectionOrder", 1),
                new Index().on("surfaceType", Sort.Direction.ASC).on("sectionOrder", Sort.Direction.ASC)
                        .named("idx_merch_type_order"));
        ensure("merchandising_surfaces", "idx_merch_product_lookup", Map.of("publishedPlacements.productId", 1),
                new Index().on("publishedPlacements.productId", Sort.Direction.ASC)
                        .named("idx_merch_product_lookup"));
        ensure("merchandising_snapshots", "idx_merch_snap_surface_ver", Map.of("surfaceKey", 1, "publishedVersion", -1),
                new Index().on("surfaceKey", Sort.Direction.ASC).on("publishedVersion", Sort.Direction.DESC)
                        .named("idx_merch_snap_surface_ver"));

        ensure("products", "uniq_product_sku", Map.of("sku", 1), new Index().on("sku", Sort.Direction.ASC)
                .unique().named("uniq_product_sku"));
        ensure("products", "uniq_product_variant_sku", Map.of("variants.sku", 1),
                new Index().on("variants.sku", Sort.Direction.ASC).unique()
                        .partial(PartialIndexFilter.of(Criteria.where("variants.sku").type(2)))
                        .named("uniq_product_variant_sku"));
        ensure("products", "uniq_product_code", Map.of("productCode", 1), new Index().on("productCode", Sort.Direction.ASC)
                .unique().partial(PartialIndexFilter.of(Criteria.where("productCode").type(2))).named("uniq_product_code"));
        ensure("products", "product_category_status_idx", Map.of("categoryId", 1, "status", 1), new Index().on("categoryId", Sort.Direction.ASC)
                .on("status", Sort.Direction.ASC).named("product_category_status_idx"));
        ensure("products", "product_seller_updated_idx", Map.of("sellerId", 1, "updatedAt", 1), new Index().on("sellerId", Sort.Direction.ASC)
                .on("updatedAt", Sort.Direction.ASC).named("product_seller_updated_idx"));
        ensure("products", "idx_products_variant_id", Map.of("variants._id", 1), new Index().on("variants._id", Sort.Direction.ASC)
                .named("idx_products_variant_id"));
        ensure("products", "product_assigned_collections_status_available_idx",
                Map.of("assignedCollections", 1, "status", 1, "isAvailable", 1),
                new Index().on("assignedCollections", Sort.Direction.ASC).on("status", Sort.Direction.ASC)
                        .on("isAvailable", Sort.Direction.ASC).named("product_assigned_collections_status_available_idx"));
        ensure("products", "product_sub_categories_status_idx",
                Map.of("subCategoryIds", 1, "status", 1),
                new Index().on("subCategoryIds", Sort.Direction.ASC).on("status", Sort.Direction.ASC)
                        .named("product_sub_categories_status_idx"));
        ensure("products", "product_title_idx",
                Map.of("title", 1),
                new Index().on("title", Sort.Direction.ASC).named("product_title_idx"));
        ensure("products", "product_display_order_idx",
                Map.of("status", 1, "isDeleted", 1, "displayOrder", 1, "title", 1),
                new Index().on("status", Sort.Direction.ASC).on("isDeleted", Sort.Direction.ASC)
                        .on("displayOrder", Sort.Direction.ASC).on("title", Sort.Direction.ASC)
                        .named("product_display_order_idx"));

        if (!mongoTemplate.collectionExists("orders")) {
            try {
                mongoTemplate.createCollection("orders");
            } catch (Exception e) {
                log.warn("Could not create orders collection: {}", e.getMessage());
            }
        }
        ensure("orders", "uniq_order_number_v2", Map.of("orderNumber", 1),
                new Index().on("orderNumber", Sort.Direction.ASC).unique()
                        .partial(PartialIndexFilter.of(Criteria.where("schemaVersion").is(2)))
                        .named("uniq_order_number_v2"));
        ensure("orders", "uniq_checkout_group_id_v2", Map.of("checkoutGroupId", 1),
                new Index().on("checkoutGroupId", Sort.Direction.ASC).unique()
                        .partial(PartialIndexFilter.of(Criteria.where("schemaVersion").is(2)))
                        .named("uniq_checkout_group_id_v2"));
        ensure("orders", "uniq_customer_idempotency_v2", Map.of("customerId", 1, "idempotencyKey", 1),
                new Index().on("customerId", Sort.Direction.ASC).on("idempotencyKey", Sort.Direction.ASC).unique()
                        .partial(PartialIndexFilter.of(Criteria.where("schemaVersion").is(2)
                                .and("idempotencyKey").type(2)))
                        .named("uniq_customer_idempotency_v2"));
        ensure("orders", "order_customer_created_idx", Map.of("customerId", 1, "createdAt", -1),
                new Index().on("customerId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
                        .named("order_customer_created_idx"));
        ensure("orders", "order_seller_fulfillment_created_idx", Map.of("sellerFulfillments.sellerId", 1, "createdAt", -1),
                new Index().on("sellerFulfillments.sellerId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
                        .named("order_seller_fulfillment_created_idx"));
        ensure("orders", "order_overall_status_created_idx", Map.of("overallStatus", 1, "createdAt", -1),
                new Index().on("overallStatus", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
                        .named("order_overall_status_created_idx"));
        ensure("orders", "order_provider_order_id_idx", Map.of("payment.providerOrderId", 1),
                new Index().on("payment.providerOrderId", Sort.Direction.ASC)
                        .named("order_provider_order_id_idx"));
        ensure("orders", "order_tracking_number_idx", Map.of("sellerFulfillments.shipments.trackingNumber", 1),
                new Index().on("sellerFulfillments.shipments.trackingNumber", Sort.Direction.ASC)
                        .named("order_tracking_number_idx"));
        ensure("orders", "order_fulfillment_status_deadline_idx",
                Map.of("sellerFulfillments.status", 1, "sellerFulfillments.responseDeadlineAt", 1),
                new Index().on("sellerFulfillments.status", Sort.Direction.ASC)
                        .on("sellerFulfillments.responseDeadlineAt", Sort.Direction.ASC)
                        .named("order_fulfillment_status_deadline_idx"));
        ensure("orders", "order_fulfillment_dispatch_sla_idx",
                Map.of("sellerFulfillments.status", 1, "sellerFulfillments.dispatchSlaDeadlineAt", 1),
                new Index().on("sellerFulfillments.status", Sort.Direction.ASC)
                        .on("sellerFulfillments.dispatchSlaDeadlineAt", Sort.Direction.ASC)
                        .named("order_fulfillment_dispatch_sla_idx"));

        ensure("orders", "order_placed_at_idx", Map.of("placedAt", -1),
                new Index().on("placedAt", Sort.Direction.DESC).named("order_placed_at_idx"));
        ensure("reviews", "review_product_status_created_idx",
                Map.of("productId", 1, "status", 1, "createdAt", -1),
                new Index().on("productId", Sort.Direction.ASC).on("status", Sort.Direction.ASC)
                        .on("createdAt", Sort.Direction.DESC).named("review_product_status_created_idx"));
        ensure("reviews", "review_seller_created_idx",
                Map.of("sellerId", 1, "createdAt", -1),
                new Index().on("sellerId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
                        .named("review_seller_created_idx"));
        ensure("reviews", "review_customer_product_idx",
                Map.of("productId", 1, "customerId", 1),
                new Index().on("productId", Sort.Direction.ASC).on("customerId", Sort.Direction.ASC)
                        .named("review_customer_product_idx"));

        ensureAttributionIndexes();
    }

    private void ensureAttributionIndexes() {
        String[] collections = {
                "order_attributions",
                "lead_attributions",
                "checkout_pending_attributions",
                "marketing_sessions",
                "conversion_delivery_logs",
                "channel_classification_rules",
                "marketing_audit_logs"
        };
        for (String col : collections) {
            if (!mongoTemplate.collectionExists(col)) {
                mongoTemplate.createCollection(col);
            }
        }
        ensure("order_attributions", "uniq_order_attr_order_id", Map.of("orderId", 1),
                new Index().on("orderId", Sort.Direction.ASC).unique().named("uniq_order_attr_order_id"));
        ensure("order_attributions", "idx_order_attr_channel_date", Map.of("channel", 1, "orderAt", -1),
                new Index().on("channel", Sort.Direction.ASC).on("orderAt", Sort.Direction.DESC).named("idx_order_attr_channel_date"));
        ensure("order_attributions", "idx_order_attr_order_at", Map.of("orderAt", -1),
                new Index().on("orderAt", Sort.Direction.DESC).named("idx_order_attr_order_at"));
        ensure("order_attributions", "idx_order_attr_lt_campaign_date", Map.of("lastTouch.utmCampaign", 1, "orderAt", -1),
                new Index().on("lastTouch.utmCampaign", Sort.Direction.ASC).on("orderAt", Sort.Direction.DESC).named("idx_order_attr_lt_campaign_date"));
        ensure("order_attributions", "idx_order_attr_retention", Map.of("piiRedactedAt", 1, "createdAt", 1),
                new Index().on("piiRedactedAt", Sort.Direction.ASC).on("createdAt", Sort.Direction.ASC).named("idx_order_attr_retention"));

        ensure("lead_attributions", "idx_lead_attr_type_id", Map.of("leadType", 1, "leadId", 1),
                new Index().on("leadType", Sort.Direction.ASC).on("leadId", Sort.Direction.ASC).named("idx_lead_attr_type_id"));
        ensure("lead_attributions", "idx_lead_attr_channel_date", Map.of("channel", 1, "convertedAt", -1),
                new Index().on("channel", Sort.Direction.ASC).on("convertedAt", Sort.Direction.DESC).named("idx_lead_attr_channel_date"));
        ensure("lead_attributions", "idx_lead_attr_converted_at", Map.of("convertedAt", -1),
                new Index().on("convertedAt", Sort.Direction.DESC).named("idx_lead_attr_converted_at"));

        ensure("checkout_pending_attributions", "uniq_pending_attr_lookup", Map.of("lookupKey", 1),
                new Index().on("lookupKey", Sort.Direction.ASC).unique().named("uniq_pending_attr_lookup"));
        ensure("checkout_pending_attributions", "ttl_pending_attr_expires", Map.of("expiresAt", 1),
                new Index().on("expiresAt", Sort.Direction.ASC).expire(0).named("ttl_pending_attr_expires"));

        ensure("marketing_sessions", "uniq_mkt_session_id", Map.of("sessionId", 1),
                new Index().on("sessionId", Sort.Direction.ASC).unique().named("uniq_mkt_session_id"));
        ensure("marketing_sessions", "idx_mkt_session_channel_date", Map.of("channel", 1, "visitedAt", -1),
                new Index().on("channel", Sort.Direction.ASC).on("visitedAt", Sort.Direction.DESC).named("idx_mkt_session_channel_date"));
        ensure("marketing_sessions", "idx_mkt_session_visited_at", Map.of("visitedAt", -1),
                new Index().on("visitedAt", Sort.Direction.DESC).named("idx_mkt_session_visited_at"));
        ensure("marketing_sessions", "idx_mkt_session_last_seen", Map.of("lastSeenAt", -1),
                new Index().on("lastSeenAt", Sort.Direction.DESC).named("idx_mkt_session_last_seen"));
        ensure("marketing_sessions", "ttl_mkt_session_expires", Map.of("expiresAt", 1),
                new Index().on("expiresAt", Sort.Direction.ASC).expire(0).named("ttl_mkt_session_expires"));

        ensure("conversion_delivery_logs", "uniq_conv_target_event", Map.of("target", 1, "eventId", 1),
                new Index().on("target", Sort.Direction.ASC).on("eventId", Sort.Direction.ASC).unique().named("uniq_conv_target_event"));
    }

    private void ensure(String collection, String requestedName, Map<String, Integer> requestedKeys, Index index) {
        try {
            if (!mongoTemplate.collectionExists(collection)) {
                log.warn("Skipping an index because existing collection {} is missing; startup will not create it.", collection);
                return;
            }
            List<IndexInfo> existingIndexes = mongoTemplate.indexOps(collection).getIndexInfo();
            boolean nameConflict = existingIndexes.stream()
                    .filter(existing -> requestedName != null && requestedName.equals(existing.getName()))
                    .anyMatch(existing -> !indexKeys(existing).equals(requestedKeys));
            if (nameConflict) {
                log.warn("Skipping index {} on {} because an existing index with that name has a different key definition. " +
                        "Resolve the index drift explicitly; startup will not drop or replace database indexes.", requestedName, collection);
                return;
            }
            mongoTemplate.indexOps(collection).ensureIndex(index);
        } catch (Exception e) {
            log.warn("Could not ensure index {} on {}: {}", requestedName, collection, e.getMessage());
        }
    }

    private Map<String, Integer> indexKeys(IndexInfo indexInfo) {
        Map<String, Integer> keys = new java.util.LinkedHashMap<>();
        indexInfo.getIndexFields().forEach(field -> {
            int direction = field.getDirection() == org.springframework.data.domain.Sort.Direction.DESC ? -1 : 1;
            keys.put(field.getKey(), direction);
        });
        return keys;
    }
}
