package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.LeadAttribution;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.Optional;

public interface LeadAttributionRepository extends MongoRepository<LeadAttribution, String> {
    Optional<LeadAttribution> findByLeadTypeAndLeadId(String leadType, String leadId);
}
