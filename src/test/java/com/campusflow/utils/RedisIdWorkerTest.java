package com.campusflow.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisIdWorkerTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Test
    void nextIdShouldCombineTimestampAndRedisIncrement() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(startsWith("icr:reg:"))).thenReturn(1L, 2L, 3L);

        RedisIdWorker worker = new RedisIdWorker(stringRedisTemplate);
        long id1 = worker.nextId("reg");
        long id2 = worker.nextId("reg");
        long id3 = worker.nextId("reg");

        assertTrue(id1 > 0);
        assertTrue(id2 > id1);
        assertTrue(id3 > id2);
        assertEquals(1L, id1 & 0xFFFFFFFFL);
        assertEquals(2L, id2 & 0xFFFFFFFFL);
        assertEquals(3L, id3 & 0xFFFFFFFFL);
    }
}
