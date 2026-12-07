package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.CheckoutPendingAttribution;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.Optional;

public interface CheckoutPendingAttributionRepository extends MongoRepository<CheckoutPendingAttribution, String> {
    Optional<CheckoutPendingAttribution> findByLookupKey(String lookupKey);
    void deleteByLookupKey(String lookupKey);
}
