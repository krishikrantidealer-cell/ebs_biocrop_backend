package com.ebs.biocrop.repository;

import com.ebs.biocrop.entity.ChannelClassificationRule;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.List;

public interface ChannelClassificationRuleRepository extends MongoRepository<ChannelClassificationRule, String> {
    List<ChannelClassificationRule> findAllByOrderByPriorityAsc();
}
