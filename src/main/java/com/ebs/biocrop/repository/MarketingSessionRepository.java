package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.MarketingSession;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MarketingSessionRepository extends MongoRepository<MarketingSession, String> {
    Optional<MarketingSession> findBySessionId(String sessionId);
    long countByLastSeenAtAfter(Instant cutoff);
    List<MarketingSession> findByLastSeenAtAfterOrderByLastSeenAtDesc(Instant cutoff);
}
