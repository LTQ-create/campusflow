package com.campusflow.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SimpleRedisLockTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Test
    void tryLockAndUnlockShouldInvokeRedisSetIfAbsentAndLuaScript() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("lock:order:1"), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(true, false);

        SimpleRedisLock lock = new SimpleRedisLock("order:1", stringRedisTemplate);
        assertTrue(lock.tryLock(10L));
        assertFalse(lock.tryLock(10L));

        lock.unlock();
        verify(stringRedisTemplate).execute(
                any(DefaultRedisScript.class),
                eq(Collections.singletonList("lock:order:1")),
                anyString()
        );
    }
}
