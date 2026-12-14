package com.campusflow.stream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Redis Stream 消费组幂等初始化器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StreamInitializer {

    private final StringRedisTemplate stringRedisTemplate;

    public void ensureGroup(String streamKey, String groupName) {
        try {
            stringRedisTemplate.execute((RedisCallback<Object>) connection -> {
                byte[] keyBytes = streamKey.getBytes(StandardCharsets.UTF_8);
                try {
                    connection.streamCommands().xGroupCreate(keyBytes, groupName, ReadOffset.from("0-0"), true);
                    log.info("Created Redis Stream group '{}' on '{}'", groupName, streamKey);
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (!msg.contains("BUSYGROUP")) {
                        throw e;
                    }
                }
                return null;
            });
        } catch (Exception e) {
            log.warn("Failed to initialize stream group '{}' on '{}': {}", groupName, streamKey, e.getMessage());
        }
    }
}
