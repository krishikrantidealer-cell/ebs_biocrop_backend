package com.ebs.biocrop.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Purges IP address and User-Agent from attribution records older than 24 months
 * while preserving channel, UTM campaign, and revenue metrics per DPDP compliance.
 */
@Service
public class AttributionRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AttributionRetentionJob.class);
    private final MongoTemplate mongoTemplate;
    @Autowired(required = false)
    private MongoScheduledLockService scheduledLockService;

    public AttributionRetentionJob(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @Scheduled(cron = "0 30 2 * * *")
    public void redactExpiredPii() {
        Runnable job = () -> {
            Instant cutoff = Instant.now().minus(730, ChronoUnit.DAYS);
            Query q = Query.query(Criteria.where("piiRedactedAt").is(null).and("createdAt").lt(cutoff));
            Update u = new Update()
                    .set("ipAddress", null)
                    .set("userAgent", null)
                    .set("piiRedactedAt", Instant.now());

            long ordersRedacted = mongoTemplate.updateMulti(q, u, "order_attributions").getModifiedCount();
            long leadsRedacted = mongoTemplate.updateMulti(q, u, "lead_attributions").getModifiedCount();
            if (ordersRedacted > 0 || leadsRedacted > 0) {
                log.info("[RETENTION] Redacted IP/UA (>24m) on {} order_attributions and {} lead_attributions",
                        ordersRedacted, leadsRedacted);
            }
        };
        if (scheduledLockService != null) {
            scheduledLockService.runWithLock("attribution_pii_retention", Duration.ofMinutes(10), job);
        } else {
            job.run();
        }
    }
}
