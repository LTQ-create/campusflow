package com.campusflow.utils;

import com.campusflow.dto.ActivityDetailDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CacheClientTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    private ObjectMapper objectMapper;
    private CacheMetrics cacheMetrics;
    private CacheClient cacheClient;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        cacheMetrics = new CacheMetrics();
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        cacheClient = new CacheClient(stringRedisTemplate, redissonClient, objectMapper, new DirectExecutorService(), cacheMetrics);
    }

    @Test
    void queryWithPassThroughShouldCacheNullSentinelToPreventPenetration() {
        when(valueOperations.get("cf:act:detail:999")).thenReturn(null, "");
        AtomicInteger dbCalls = new AtomicInteger(0);

        ActivityDetailDTO first = cacheClient.queryWithPassThrough(
                RedisConstants.CACHE_ACTIVITY_KEY,
                999L,
                ActivityDetailDTO.class,
                id -> {
                    dbCalls.incrementAndGet();
                    return null;
                },
                600L,
                120L
        );
        ActivityDetailDTO second = cacheClient.queryWithPassThrough(
                RedisConstants.CACHE_ACTIVITY_KEY,
                999L,
                ActivityDetailDTO.class,
                id -> {
                    dbCalls.incrementAndGet();
                    return null;
                },
                600L,
                120L
        );

        assertNull(first);
        assertNull(second);
        assertEquals(1, dbCalls.get());
        verify(valueOperations).set(eq("cf:act:detail:999"), eq(""), anyLong(), eq(TimeUnit.SECONDS));
        assertEquals(1L, cacheMetrics.snapshot().get("missCount"));
        assertEquals(1L, cacheMetrics.snapshot().get("nullHitCount"));
    }

    @Test
    void queryWithPassThroughShouldReturnCachedHit() throws Exception {
        ActivityDetailDTO sample = ActivityDetailDTO.builder()
                .id(1L)
                .title("AI Forum")
                .totalStock(1000)
                .remainingStock(800)
                .build();
        when(valueOperations.get("cf:act:detail:1")).thenReturn(objectMapper.writeValueAsString(sample));

        ActivityDetailDTO result = cacheClient.queryWithPassThrough(
                RedisConstants.CACHE_ACTIVITY_KEY,
                1L,
                ActivityDetailDTO.class,
                id -> {
                    fail("DB should not be called on cache hit");
                    return null;
                },
                10L,
                TimeUnit.MINUTES
        );

        assertNotNull(result);
        assertEquals("AI Forum", result.getTitle());
        assertEquals(100.0, cacheMetrics.getHitRate());
    }

    @Test
    void queryWithLogicalExpireShouldReturnImmediatelyWhenNotExpired() throws Exception {
        ActivityDetailDTO sample = ActivityDetailDTO.builder().id(1L).title("Hot Lecture").build();
        RedisData redisData = new RedisData();
        redisData.setData(sample);
        redisData.setExpireTime(LocalDateTime.now().plusMinutes(5));
        when(valueOperations.get("cf:act:hot:1")).thenReturn(objectMapper.writeValueAsString(redisData));

        ActivityDetailDTO result = cacheClient.queryWithLogicalExpire(
                RedisConstants.CACHE_HOT_ACTIVITY_KEY,
                RedisConstants.LOCK_ACTIVITY_KEY,
                1L,
                ActivityDetailDTO.class,
                id -> {
                    fail("DB should not be called when logical cache is fresh");
                    return null;
                },
                300L,
                TimeUnit.SECONDS
        );

        assertNotNull(result);
        assertEquals("Hot Lecture", result.getTitle());
        verifyNoInteractions(redissonClient);
    }

    @Test
    void queryWithLogicalExpireShouldReturnStaleAndRebuildUnderLockWhenExpired() throws Exception {
        ActivityDetailDTO stale = ActivityDetailDTO.builder().id(1L).title("Old Title").build();
        ActivityDetailDTO fresh = ActivityDetailDTO.builder().id(1L).title("New Title").build();
        RedisData expiredData = new RedisData();
        expiredData.setData(stale);
        expiredData.setExpireTime(LocalDateTime.now().minusSeconds(30));
        String expiredJson = objectMapper.writeValueAsString(expiredData);

        when(valueOperations.get("cf:act:hot:1")).thenReturn(expiredJson, expiredJson);
        when(redissonClient.getLock("cf:lock:cache:act:1")).thenReturn(rLock);
        when(rLock.tryLock(0, RedisConstants.LOCK_ACTIVITY_TTL, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        ActivityDetailDTO result = cacheClient.queryWithLogicalExpire(
                RedisConstants.CACHE_HOT_ACTIVITY_KEY,
                RedisConstants.LOCK_ACTIVITY_KEY,
                1L,
                ActivityDetailDTO.class,
                id -> fresh,
                300L,
                TimeUnit.SECONDS
        );

        assertNotNull(result);
        assertEquals("Old Title", result.getTitle());
        verify(rLock).tryLock(0, RedisConstants.LOCK_ACTIVITY_TTL, TimeUnit.SECONDS);
        verify(rLock).unlock();
        verify(valueOperations).set(eq("cf:act:hot:1"), contains("New Title"), anyLong(), eq(TimeUnit.SECONDS));
        assertEquals(1L, cacheMetrics.snapshot().get("logicalExpireHitCount"));
        assertEquals(1L, cacheMetrics.snapshot().get("rebuildCount"));
        assertEquals(100.0, cacheMetrics.getHitRate());
    }

    private static class DirectExecutorService extends AbstractExecutorService {
        private volatile boolean shutdown = false;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }

        @Override
        public void execute(Runnable command) {
            command.run();
        }
    }
}
