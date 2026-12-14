package com.campusflow.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动自动预热已发布活动与校园资源到 Redis
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StartupWarmupRunner implements ApplicationRunner {

    private final IActivityService activityService;

    @Value("${campusflow.cache.warmup-on-startup:true}")
    private boolean warmupOnStartup;

    @Override
    public void run(ApplicationArguments args) {
        if (!warmupOnStartup) {
            return;
        }
        try {
            activityService.warmUpAllPublished();
        } catch (Exception e) {
            log.warn("Startup cache warmup skipped due to: {}", e.getMessage());
        }
    }
}
