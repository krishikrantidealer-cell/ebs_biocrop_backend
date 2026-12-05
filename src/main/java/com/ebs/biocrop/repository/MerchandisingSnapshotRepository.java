package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.MerchandisingSnapshot;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface MerchandisingSnapshotRepository extends MongoRepository<MerchandisingSnapshot, String> {
    List<MerchandisingSnapshot> findBySurfaceKeyOrderByPublishedVersionDesc(String surfaceKey);
    Optional<MerchandisingSnapshot> findBySurfaceKeyAndPublishedVersion(String surfaceKey, Long publishedVersion);
}
