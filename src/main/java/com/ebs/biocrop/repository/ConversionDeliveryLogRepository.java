package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.ConversionDeliveryLog;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ConversionDeliveryLogRepository extends MongoRepository<ConversionDeliveryLog, String> {
    Optional<ConversionDeliveryLog> findByTargetAndEventId(String target, String eventId);
    List<ConversionDeliveryLog> findByStatusAndAttemptsLessThanAndNextRetryAtBefore(
            String status, int maxAttempts, Instant now);
    List<ConversionDeliveryLog> findTop100ByOrderByCreatedAtDesc();
}
