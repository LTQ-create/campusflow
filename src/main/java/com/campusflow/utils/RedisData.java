package com.campusflow.utils;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 逻辑过期缓存包装对象（黑马点评 RedisData 同款）
 */
@Data
public class RedisData {

    private LocalDateTime expireTime;
    private Object data;
}
