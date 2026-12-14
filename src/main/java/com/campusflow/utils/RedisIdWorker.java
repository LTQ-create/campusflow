package com.campusflow.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 基于 Redis 自增的全局唯一 ID 生成器（黑马点评 RedisIdWorker 规范）
 * 结构：1位符号位(0) + 31位时间戳(秒) + 32位序列号
 */
@Component
public class RedisIdWorker {

    private static final long BEGIN_TIMESTAMP = 1767225600L; // 2026-01-01T00:00:00Z
    private static final int COUNT_BITS = 32;
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy:MM:dd");

    private final StringRedisTemplate stringRedisTemplate;

    public RedisIdWorker(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public long nextId(String keyPrefix) {
        LocalDateTime now = LocalDateTime.now();
        long nowSecond = now.toEpochSecond(ZoneOffset.UTC);
        long timestamp = nowSecond - BEGIN_TIMESTAMP;

        String date = now.format(DATE_FORMATTER);
        Long count = stringRedisTemplate.opsForValue().increment(RedisConstants.ID_ICR_PREFIX + keyPrefix + ":" + date);
        long seq = count != null ? count : 0L;

        return (timestamp << COUNT_BITS) | seq;
    }
}
