package com.campusflow.controller;

import com.campusflow.dto.Result;
import com.campusflow.service.IReconciliationService;
import com.campusflow.utils.CacheMetrics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

/**
 * 缓存命中率统计与双端对账指标接口
 */
@Tag(name = "监控与对账指标")
@RestController
@RequestMapping("/metrics")
public class MetricsController {

    @Resource
    private CacheMetrics cacheMetrics;

    @Resource
    private IReconciliationService reconciliationService;

    @Operation(summary = "获取缓存命中率与异步重建统计")
    @GetMapping("/cache")
    public Result cacheStats() {
        return Result.ok(cacheMetrics.snapshot());
    }

    @Operation(summary = "重置缓存统计计数器")
    @PostMapping("/cache/reset")
    public Result resetCacheStats() {
        cacheMetrics.reset();
        return Result.ok("Cache metrics reset");
    }

    @Operation(summary = "检查指定活动 Redis 与 MySQL 库存及报名一致性")
    @GetMapping("/activity/{activityId}/consistency")
    public Result activityConsistency(@PathVariable("activityId") Long activityId) {
        return reconciliationService.checkConsistency(activityId);
    }
}
