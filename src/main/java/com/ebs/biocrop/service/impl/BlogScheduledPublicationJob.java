package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.service.BlogService;
import com.ebs.biocrop.service.MongoScheduledLockService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class BlogScheduledPublicationJob {

    private static final Logger log = LoggerFactory.getLogger(BlogScheduledPublicationJob.class);
    private final BlogService blogService;
    @Autowired(required = false)
    private MongoScheduledLockService scheduledLockService;

    public BlogScheduledPublicationJob(BlogService blogService) {
        this.blogService = blogService;
    }

    @Scheduled(fixedDelayString = "${app.blogs.scheduler-interval-ms:30000}")
    public void publishDueBlogs() {
        Runnable job = () -> {
            try {
                blogService.publishDueScheduledBlogs();
            } catch (RuntimeException exception) {
                log.error("Scheduled blog publication pass failed", exception);
            }
        };
        if (scheduledLockService != null) {
            scheduledLockService.runWithLock("blog_scheduled_publication", Duration.ofSeconds(25), job);
        } else {
            job.run();
        }
    }
}
