package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.MarketingAuditLog;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface MarketingAuditLogRepository extends MongoRepository<MarketingAuditLog, String> {
}
