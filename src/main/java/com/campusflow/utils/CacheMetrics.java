package com.campusflow.utils;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * 线程安全的缓存命中率与异步重建指标统计器
 */
@Component
public class CacheMetrics {

    private final LongAdder totalRequests = new LongAdder();
    private final LongAdder hitCount = new LongAdder();
    private final LongAdder nullHitCount = new LongAdder();
    private final LongAdder logicalExpireHitCount = new LongAdder();
    private final LongAdder missCount = new LongAdder();
    private final LongAdder rebuildCount = new LongAdder();

    public void recordHit() {
        totalRequests.increment();
        hitCount.increment();
    }

    public void recordNullHit() {
        totalRequests.increment();
        nullHitCount.increment();
    }

    public void recordLogicalExpireHit() {
        totalRequests.increment();
        logicalExpireHitCount.increment();
    }

    public void recordMiss() {
        totalRequests.increment();
        missCount.increment();
    }

    public void recordRebuild() {
        rebuildCount.increment();
    }

    public double getHitRate() {
        long total = totalRequests.sum();
        if (total == 0) {
            return 0.0;
        }
        long hits = hitCount.sum() + nullHitCount.sum() + logicalExpireHitCount.sum();
        return Math.round((hits * 10000.0) / total) / 100.0;
    }

    public void reset() {
        totalRequests.reset();
        hitCount.reset();
        nullHitCount.reset();
        logicalExpireHitCount.reset();
        missCount.reset();
        rebuildCount.reset();
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("totalRequests", totalRequests.sum());
        map.put("hitCount", hitCount.sum());
        map.put("nullHitCount", nullHitCount.sum());
        map.put("logicalExpireHitCount", logicalExpireHitCount.sum());
        map.put("missCount", missCount.sum());
        map.put("rebuildCount", rebuildCount.sum());
        map.put("hitRatePercent", getHitRate());
        return map;
    }
}
