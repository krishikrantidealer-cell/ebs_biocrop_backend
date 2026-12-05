package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.PartnerLead;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface PartnerLeadRepository extends MongoRepository<PartnerLead, String> {
    List<PartnerLead> findAllByOrderByCreatedAtDesc();
}
