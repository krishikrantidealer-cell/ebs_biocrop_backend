package com.ebs.biocrop.config;

import com.ebs.biocrop.entity.Category;
import com.ebs.biocrop.repository.CategoryRepository;
import com.ebs.biocrop.service.CategoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Purges inactive (isActive == false) leaf categories from MongoDB on startup
 * so orphaned/disabled taxonomy leaf nodes do not linger in the database.
 */
@Component
public class InactiveCategoryCleanupRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(InactiveCategoryCleanupRunner.class);

    private final CategoryRepository categoryRepository;
    private final CategoryService categoryService;

    public InactiveCategoryCleanupRunner(CategoryRepository categoryRepository, CategoryService categoryService) {
        this.categoryRepository = categoryRepository;
        this.categoryService = categoryService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            List<Category> all = categoryRepository.findAll();
            Set<String> activeParentIds = new HashSet<>();
            for (Category c : all) {
                if (c != null && !Boolean.FALSE.equals(c.getIsActive()) && c.getParentId() != null) {
                    activeParentIds.add(c.getParentId());
                }
            }
            List<String> inactiveLeafIds = all.stream()
                    .filter(c -> c != null && Boolean.FALSE.equals(c.getIsActive()))
                    .map(Category::getId)
                    .filter(id -> id != null && !activeParentIds.contains(id))
                    .toList();
            if (!inactiveLeafIds.isEmpty()) {
                List<String> deleted = categoryService.permanentlyDeleteMany(inactiveLeafIds);
                log.info("[CLEANUP] Permanently deleted {} inactive category nodes from MongoDB", deleted.size());
            }
        } catch (Exception ex) {
            log.warn("[CLEANUP] Failed to purge inactive categories: {}", ex.getMessage());
        }
    }
}
