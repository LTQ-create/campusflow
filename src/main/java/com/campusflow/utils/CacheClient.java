package com.campusflow.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 通用 Redis 缓存工具类（黑马点评 CacheClient 规范）：
 * 1. set / setWithRandomTtl：防缓存雪崩（随机 TTL 抖动）
 * 2. setWithLogicalExpire：写入逻辑过期对象 RedisData
 * 3. queryWithPassThrough：空值缓存 ("") 解决缓存穿透
 * 4. queryWithLogicalExpire：逻辑过期 + Redisson 互斥锁异步重建解决热点击穿
 * 5. queryWithMutex：互斥锁同步重建解决缓存击穿
 */
@Slf4j
@Component
public class CacheClient {

    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final ExecutorService cacheRebuildExecutor;
    private final CacheMetrics cacheMetrics;
    private final Set<String> rebuildingKeys = ConcurrentHashMap.newKeySet();

    @Value("${campusflow.cache.null-ttl-seconds:120}")
    private long nullTtlSeconds = 120L;

    @Value("${campusflow.cache.hot-physical-ttl-seconds:86400}")
    private long hotPhysicalTtlSeconds = 86400L;

    public CacheClient(
            StringRedisTemplate stringRedisTemplate,
            RedissonClient redissonClient,
            ObjectMapper objectMapper,
            @Qualifier("cacheRebuildExecutor") ExecutorService cacheRebuildExecutor,
            CacheMetrics cacheMetrics) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.redissonClient = redissonClient;
        this.objectMapper = objectMapper;
        this.cacheRebuildExecutor = cacheRebuildExecutor;
        this.cacheMetrics = cacheMetrics;
    }

    public void set(String key, Object value, Long time, TimeUnit unit) {
        try {
            stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), time, unit);
        } catch (Exception e) {
            log.warn("Failed to set cache key={}", key, e);
        }
    }

    public void setWithRandomTtl(String key, Object value, long baseTtlSeconds, long jitterSeconds) {
        long jitter = jitterSeconds > 0 ? ThreadLocalRandom.current().nextLong(jitterSeconds + 1) : 0L;
        long ttl = Math.max(1L, baseTtlSeconds + jitter);
        set(key, value, ttl, TimeUnit.SECONDS);
    }

    public void setWithLogicalExpire(String key, Object value, Long time, TimeUnit unit) {
        try {
            RedisData redisData = new RedisData();
            redisData.setData(value);
            redisData.setExpireTime(LocalDateTime.now().plusSeconds(Math.max(1L, unit.toSeconds(time))));
            stringRedisTemplate.opsForValue().set(
                    key,
                    objectMapper.writeValueAsString(redisData),
                    Math.max(60L, hotPhysicalTtlSeconds),
                    TimeUnit.SECONDS
            );
        } catch (Exception e) {
            log.warn("Failed to set logical-expire cache key={}", key, e);
        }
    }

    public void setNullValue(String key) {
        stringRedisTemplate.opsForValue().set(key, "", Math.max(10L, nullTtlSeconds), TimeUnit.SECONDS);
    }

    /**
     * 缓存穿透防护（空值缓存 + 随机 TTL 抖动）
     */
    public <R, ID> R queryWithPassThrough(
            String keyPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Long time,
            TimeUnit unit) {
        return queryWithPassThrough(keyPrefix, id, type, dbFallback, unit.toSeconds(time), 120L);
    }

    public <R, ID> R queryWithPassThrough(
            String keyPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            long baseTtlSeconds,
            long jitterSeconds) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);

        if (StrUtil.isNotBlank(json)) {
            R cached = readValue(json, type);
            if (cached != null) {
                cacheMetrics.recordHit();
                return cached;
            }
        }
        if (json != null) {
            // 命中空值哨兵 ""，直接拦下穿透流量
            cacheMetrics.recordNullHit();
            return null;
        }

        cacheMetrics.recordMiss();
        R r = dbFallback.apply(id);
        if (r == null) {
            setNullValue(key);
            return null;
        }
        setWithRandomTtl(key, r, baseTtlSeconds, jitterSeconds);
        return r;
    }

    /**
     * 互斥锁同步重建查询（黑马点评 queryWithMutex 规范）
     */
    public <R, ID> R queryWithMutex(
            String keyPrefix,
            String lockPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Long time,
            TimeUnit unit) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (StrUtil.isNotBlank(json)) {
            R cached = readValue(json, type);
            if (cached != null) {
                cacheMetrics.recordHit();
                return cached;
            }
        }
        if (json != null) {
            cacheMetrics.recordNullHit();
            return null;
        }

        String lockKey = lockPrefix + id;
        R r;
        try {
            boolean isLock = tryLock(lockKey);
            if (!isLock) {
                Thread.sleep(50);
                return queryWithMutex(keyPrefix, lockPrefix, id, type, dbFallback, time, unit);
            }
            // Double check
            String retryJson = stringRedisTemplate.opsForValue().get(key);
            if (StrUtil.isNotBlank(retryJson)) {
                R cached = readValue(retryJson, type);
                if (cached != null) {
                    cacheMetrics.recordHit();
                    return cached;
                }
            }
            if (retryJson != null) {
                cacheMetrics.recordNullHit();
                return null;
            }

            cacheMetrics.recordMiss();
            r = dbFallback.apply(id);
            if (r == null) {
                setNullValue(key);
                return null;
            }
            set(key, r, time, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } finally {
            unlock(lockKey);
        }
        return r;
    }

    /**
     * 逻辑过期 + Redisson 分布式锁异步重建（黑马点评 queryWithLogicalExpire 规范）
     */
    public <R, ID> R queryWithLogicalExpire(
            String keyPrefix,
            String lockPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Long time,
            TimeUnit unit) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);

        if (json == null) {
            return coldLoadHotData(key, lockPrefix + id, id, type, dbFallback, time, unit);
        }
        if (json.isEmpty()) {
            cacheMetrics.recordNullHit();
            return null;
        }

        RedisData redisData = readValue(json, RedisData.class);
        R r = redisData != null ? convertData(redisData.getData(), type) : null;
        if (r == null) {
            return coldLoadHotData(key, lockPrefix + id, id, type, dbFallback, time, unit);
        }

        LocalDateTime expireTime = redisData.getExpireTime();
        if (expireTime != null && expireTime.isAfter(LocalDateTime.now())) {
            cacheMetrics.recordHit();
            return r;
        }

        // 已逻辑过期：返回旧数据，同时去重后由工作线程抢占 Redisson 锁并异步重建
        cacheMetrics.recordLogicalExpireHit();
        if (rebuildingKeys.add(key)) {
            try {
                cacheRebuildExecutor.submit(() -> {
                    RLock lock = redissonClient.getLock(lockPrefix + id);
                    boolean locked = false;
                    try {
                        locked = lock.tryLock(0, RedisConstants.LOCK_ACTIVITY_TTL, TimeUnit.SECONDS);
                        if (!locked) {
                            return;
                        }
                        String latestJson = stringRedisTemplate.opsForValue().get(key);
                        if (StrUtil.isNotBlank(latestJson)) {
                            RedisData latest = readValue(latestJson, RedisData.class);
                            if (latest != null && latest.getExpireTime() != null
                                    && latest.getExpireTime().isAfter(LocalDateTime.now())) {
                                return;
                            }
                        }
                        cacheMetrics.recordRebuild();
                        R fresh = dbFallback.apply(id);
                        if (fresh == null) {
                            setNullValue(key);
                        } else {
                            setWithLogicalExpire(key, fresh, time, unit);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        log.error("Async logical-expire rebuild failed for key={}", key, e);
                    } finally {
                        if (locked && lock.isHeldByCurrentThread()) {
                            lock.unlock();
                        }
                        rebuildingKeys.remove(key);
                    }
                });
            } catch (RejectedExecutionException e) {
                rebuildingKeys.remove(key);
                log.warn("Cache rebuild rejected for key={}", key, e);
            }
        }
        return r;
    }

    private <R, ID> R coldLoadHotData(
            String key,
            String lockKey,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Long time,
            TimeUnit unit) {
        cacheMetrics.recordMiss();
        RLock lock = redissonClient.getLock(lockKey);
        boolean locked = false;
        try {
            locked = lock.tryLock(3, RedisConstants.LOCK_ACTIVITY_TTL, TimeUnit.SECONDS);
            String retryJson = stringRedisTemplate.opsForValue().get(key);
            if (retryJson != null) {
                if (retryJson.isEmpty()) {
                    return null;
                }
                RedisData retryData = readValue(retryJson, RedisData.class);
                R cached = retryData != null ? convertData(retryData.getData(), type) : null;
                if (cached != null) {
                    return cached;
                }
            }

            R dbValue = dbFallback.apply(id);
            if (dbValue == null) {
                setNullValue(key);
                return null;
            }
            setWithLogicalExpire(key, dbValue, time, unit);
            return dbValue;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return dbFallback.apply(id);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private boolean tryLock(String key) {
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", RedisConstants.LOCK_ACTIVITY_TTL, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    private void unlock(String key) {
        stringRedisTemplate.delete(key);
    }

    private <T> T readValue(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("Failed to deserialize cache value as {}", type.getSimpleName(), e);
            return null;
        }
    }

    private <T> T convertData(Object data, Class<T> type) {
        if (data == null) {
            return null;
        }
        try {
            return objectMapper.convertValue(data, type);
        } catch (Exception e) {
            log.warn("Failed to convert RedisData payload to {}", type.getSimpleName(), e);
            return null;
        }
    }
}
