package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.ProductImage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Pre-signs every product image variant in parallel right after startup so the first catalog
 * request after a deploy / cold start is served from the signed-URL cache instead of making
 * thousands of sequential IAM signBlob calls.
 */
@Component
public class SignedUrlCacheWarmer {
    private static final Logger log = LoggerFactory.getLogger(SignedUrlCacheWarmer.class);

    private final MongoTemplate mongoTemplate;
    private final GcsImageStorageService imageStorage;

    public SignedUrlCacheWarmer(MongoTemplate mongoTemplate, GcsImageStorageService imageStorage) {
        this.mongoTemplate = mongoTemplate;
        this.imageStorage = imageStorage;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmOnStartup() {
        Thread t = new Thread(this::warm, "signed-url-warmer");
        t.setDaemon(true);
        t.start();
    }

    private void warm() {
        long start = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(24);
        try {
            Query q = Query.query(Criteria.where("isDeleted").ne(true));
            q.fields().include("_id").include("sellerId").include("productImages");
            List<Product> products = mongoTemplate.find(q, Product.class);
            List<Runnable> jobs = new ArrayList<>();
            for (Product p : products) {
                if (p.getProductImages() == null) continue;
                for (ProductImage img : p.getProductImages()) {
                    for (String obj : new String[]{img.getOriginalObjectName(), img.getMidObjectName(), img.getLowObjectName()}) {
                        if (obj == null || obj.isBlank()) continue;
                        jobs.add(() -> {
                            try {
                                imageStorage.createReadUrl(p.getSellerId(), p.getId(), obj);
                            } catch (Exception ignored) { }
                        });
                    }
                }
            }
            jobs.forEach(pool::submit);
            pool.shutdown();
            pool.awaitTermination(5, TimeUnit.MINUTES);
            log.info("[SignedUrlCacheWarmer] Pre-signed {} image URLs for {} products in {} ms",
                    jobs.size(), products.size(), System.currentTimeMillis() - start);
        } catch (Exception ex) {
            log.warn("[SignedUrlCacheWarmer] Warm-up failed: {}", ex.getMessage());
            pool.shutdownNow();
        }
    }
}
