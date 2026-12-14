package com.campusflow.stream;

import com.campusflow.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 报名与取消释放库存 Stream 异步消费者 (消费组: cg-enroll)
 */
@Slf4j
@Component
public class EnrollStreamConsumer implements SmartLifecycle {

    private final StringRedisTemplate stringRedisTemplate;
    private final StreamMessageDispatcher messageDispatcher;
    private final ExecutorService streamConsumerExecutor;
    private final StreamInitializer streamInitializer;

    @Value("${campusflow.stream.enabled:true}")
    private boolean streamEnabled;

    @Value("${campusflow.stream.consumer-name:campusflow-node-1}")
    private String consumerName;

    @Value("${campusflow.stream.batch-size:50}")
    private int batchSize;

    @Value("${campusflow.stream.poll-timeout-ms:1000}")
    private long pollTimeoutMs;

    private final AtomicBoolean running = new AtomicBoolean(false);

    public EnrollStreamConsumer(
            StringRedisTemplate stringRedisTemplate,
            StreamMessageDispatcher messageDispatcher,
            @Qualifier("streamConsumerExecutor") ExecutorService streamConsumerExecutor,
            StreamInitializer streamInitializer) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.messageDispatcher = messageDispatcher;
        this.streamConsumerExecutor = streamConsumerExecutor;
        this.streamInitializer = streamInitializer;
    }

    @Override
    public void start() {
        if (!streamEnabled || !running.compareAndSet(false, true)) {
            return;
        }
        streamInitializer.ensureGroup(RedisConstants.STREAM_ENROLL_KEY, RedisConstants.GROUP_ENROLL);
        streamConsumerExecutor.submit(this::consumeLoop);
        log.info("EnrollStreamConsumer started, consumer={}", consumerName);
    }

    private void consumeLoop() {
        Consumer consumer = Consumer.from(RedisConstants.GROUP_ENROLL, consumerName);
        StreamReadOptions options = StreamReadOptions.empty()
                .count(batchSize)
                .block(Duration.ofMillis(pollTimeoutMs));
        StreamOffset<String> offset = StreamOffset.create(RedisConstants.STREAM_ENROLL_KEY, ReadOffset.lastConsumed());

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().read(consumer, options, offset);
                if (records == null || records.isEmpty()) {
                    continue;
                }
                for (MapRecord<String, Object, Object> record : records) {
                    try {
                        messageDispatcher.dispatchEnrollMessage(record.getValue());
                        stringRedisTemplate.opsForStream().acknowledge(
                                RedisConstants.STREAM_ENROLL_KEY,
                                RedisConstants.GROUP_ENROLL,
                                record.getId()
                        );
                    } catch (Exception ex) {
                        log.warn("Failed to process enroll stream message id={}, will retry via PEL: {}",
                                record.getId(), ex.getMessage());
                    }
                }
            } catch (Exception e) {
                if (running.get()) {
                    log.warn("EnrollStreamConsumer poll error: {}", e.getMessage());
                    sleepQuietly(1000L);
                }
            }
        }
    }

    @Override
    public void stop() {
        running.set(false);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
