package com.campusflow.stream;

import com.campusflow.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis Stream Pending Entries List (PEL) 异常消息补偿与死信转储定时任务
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingMessageRecoveryTask {

    private final StringRedisTemplate stringRedisTemplate;
    private final StreamPersistenceService persistenceService;
    private final StreamMessageDispatcher messageDispatcher;
    private final ConcurrentHashMap<String, AtomicInteger> retryCounters = new ConcurrentHashMap<>();

    @Value("${campusflow.stream.enabled:true}")
    private boolean streamEnabled;

    @Value("${campusflow.stream.consumer-name:campusflow-node-1}")
    private String consumerName;

    @Value("${campusflow.stream.max-retry-count:5}")
    private int maxRetryCount;

    @Scheduled(fixedDelay = 5000L)
    public void recoverPendingMessages() {
        if (!streamEnabled) {
            return;
        }
        recoverStream(RedisConstants.STREAM_ENROLL_KEY, RedisConstants.GROUP_ENROLL, true);
        recoverStream(RedisConstants.STREAM_WAITLIST_KEY, RedisConstants.GROUP_WAITLIST, false);
    }

    private void recoverStream(String streamKey, String groupName, boolean isEnrollStream) {
        try {
            List<MapRecord<String, Object, Object>> pendingRecords = stringRedisTemplate.opsForStream().read(
                    Consumer.from(groupName, consumerName),
                    StreamReadOptions.empty().count(20),
                    StreamOffset.create(streamKey, ReadOffset.from("0"))
            );
            if (pendingRecords == null || pendingRecords.isEmpty()) {
                return;
            }

            for (MapRecord<String, Object, Object> record : pendingRecords) {
                String msgId = record.getId().getValue();
                String retryKey = streamKey + ":" + msgId;
                try {
                    if (isEnrollStream) {
                        messageDispatcher.dispatchEnrollMessage(record.getValue());
                    } else {
                        messageDispatcher.dispatchWaitlistMessage(record.getValue());
                    }
                    stringRedisTemplate.opsForStream().acknowledge(streamKey, groupName, record.getId());
                    retryCounters.remove(retryKey);
                } catch (Exception ex) {
                    int retries = retryCounters.computeIfAbsent(retryKey, k -> new AtomicInteger(0))
                            .incrementAndGet();
                    if (retries >= maxRetryCount) {
                        log.error("Moving poisoned stream message to dead letter: stream={}, id={}, retries={}",
                                streamKey, msgId, retries, ex);
                        persistenceService.saveDeadLetter(
                                streamKey,
                                msgId,
                                String.valueOf(record.getValue()),
                                ex.getMessage(),
                                retries
                        );
                        stringRedisTemplate.opsForStream().acknowledge(streamKey, groupName, record.getId());
                        retryCounters.remove(retryKey);
                    } else {
                        log.debug("PEL retry {}/{} for stream={}, id={}: {}",
                                retries, maxRetryCount, streamKey, msgId, ex.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("PEL recovery sweep skipped for {}: {}", streamKey, e.getMessage());
        }
    }
}
