package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.MerchandisingSurface;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface MerchandisingSurfaceRepository extends MongoRepository<MerchandisingSurface, String> {
    Optional<MerchandisingSurface> findBySurfaceKey(String surfaceKey);
    List<MerchandisingSurface> findAllByOrderBySurfaceTypeAscSectionOrderAscTitleAsc();
    List<MerchandisingSurface> findByPublishedPlacementsProductId(String productId);
}
