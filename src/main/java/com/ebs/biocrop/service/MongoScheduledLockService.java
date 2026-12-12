package com.ebs.biocrop.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Lightweight MongoDB-backed distributed lease lock for cluster-wide {@code @Scheduled} jobs.
 * Ensures only one backend instance executes a given scheduled sweep at a time.
 */
@Service
public class MongoScheduledLockService {

    private static final Logger log = LoggerFactory.getLogger(MongoScheduledLockService.class);
    private static final String COLLECTION = "scheduled_locks";

    private final MongoTemplate mongoTemplate;
    private final String instanceId = UUID.randomUUID().toString();

    public MongoScheduledLockService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public boolean tryAcquire(String lockName, Duration leaseDuration) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(leaseDuration);
        Query query = Query.query(new Criteria().andOperator(
                Criteria.where("_id").is(lockName),
                new Criteria().orOperator(
                        Criteria.where("expiresAt").is(null),
                        Criteria.where("expiresAt").lte(now)
                )
        ));
        Update update = new Update()
                .setOnInsert("_id", lockName)
                .set("owner", instanceId)
                .set("acquiredAt", now)
                .set("expiresAt", expiresAt);
        try {
            Map<?, ?> lockDoc = mongoTemplate.findAndModify(
                    query,
                    update,
                    FindAndModifyOptions.options().upsert(true).returnNew(true),
                    Map.class,
                    COLLECTION);
            return lockDoc != null && instanceId.equals(lockDoc.get("owner"));
        } catch (DuplicateKeyException ignored) {
            return false;
        } catch (Exception ex) {
            log.warn("[SCHED-LOCK] Failed to acquire lock {}: {}", lockName, ex.getMessage());
            return false;
        }
    }

    public void release(String lockName) {
        try {
            Query query = Query.query(Criteria.where("_id").is(lockName).and("owner").is(instanceId));
            mongoTemplate.updateFirst(query, new Update().set("expiresAt", Instant.now()), COLLECTION);
        } catch (Exception ex) {
            log.debug("[SCHED-LOCK] Failed to release lock {}: {}", lockName, ex.getMessage());
        }
    }

    public void runWithLock(String lockName, Duration leaseDuration, Runnable task) {
        if (!tryAcquire(lockName, leaseDuration)) {
            return;
        }
        try {
            task.run();
        } finally {
            release(lockName);
        }
    }
}
