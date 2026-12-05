package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.BulkEnquiry;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface BulkEnquiryRepository extends MongoRepository<BulkEnquiry, String> {
    List<BulkEnquiry> findAllByOrderByCreatedAtDesc();
}
