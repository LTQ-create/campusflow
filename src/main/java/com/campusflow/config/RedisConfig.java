package com.campusflow.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis Lua 脚本与异步线程池配置
 */
@Configuration
public class RedisConfig {

    @Bean
    public DefaultRedisScript<Long> enrollScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/enroll.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<Long> waitlistJoinScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/waitlist_join.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<Long> waitlistLeaveScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/waitlist_leave.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<Long> cancelEnrollScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/cancel_enroll.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<String> promoteWaitlistScript() {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/promote_waitlist.lua"));
        script.setResultType(String.class);
        return script;
    }

    @Bean(name = "cacheRebuildExecutor", destroyMethod = "shutdown")
    public ExecutorService cacheRebuildExecutor() {
        return new ThreadPoolExecutor(
                4,
                10,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(256),
                namedThreadFactory("cache-rebuild-"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @Bean(name = "streamConsumerExecutor", destroyMethod = "shutdown")
    public ExecutorService streamConsumerExecutor() {
        return Executors.newFixedThreadPool(2, namedThreadFactory("stream-consumer-"));
    }

    private ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread t = new Thread(runnable);
            t.setName(prefix + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }
}
