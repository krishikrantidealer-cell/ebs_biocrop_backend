package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.OrderAttribution;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.Optional;

public interface OrderAttributionRepository extends MongoRepository<OrderAttribution, String> {
    Optional<OrderAttribution> findByOrderId(String orderId);
    boolean existsByOrderId(String orderId);
}
