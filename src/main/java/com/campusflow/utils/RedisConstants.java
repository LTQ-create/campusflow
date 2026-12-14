package com.campusflow.utils;

/**
 * Redis Key 前缀与 TTL 常量表（黑马点评 RedisConstants 规范）
 */
public final class RedisConstants {

    private RedisConstants() {
    }

    // 登录与 Token 续期
    public static final String LOGIN_CODE_KEY = "login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;
    public static final String LOGIN_USER_KEY = "login:token:";
    public static final Long LOGIN_USER_TTL = 30L;

    // 多级缓存与分布式锁
    public static final Long CACHE_NULL_TTL = 2L;
    public static final Long CACHE_ACTIVITY_TTL = 10L;
    public static final String CACHE_ACTIVITY_KEY = "cf:act:detail:";
    public static final String CACHE_HOT_ACTIVITY_KEY = "cf:act:hot:";

    public static final String LOCK_ACTIVITY_KEY = "cf:lock:cache:act:";
    public static final Long LOCK_ACTIVITY_TTL = 10L;
    public static final String LOCK_PROMOTE_KEY = "cf:lock:promote:";
    public static final String LOCK_RECONCILE_KEY = "cf:lock:reconcile:";

    // Lua 原子限额报名与候补集合
    public static final String ACTIVITY_RULE_KEY = "cf:act:rule:";
    public static final String ACTIVITY_STOCK_KEY = "cf:act:stock:";
    public static final String ACTIVITY_PROMOTE_QUOTA_KEY = "cf:act:promote_quota:";
    public static final String ACTIVITY_ENROLLED_KEY = "cf:act:enrolled:";
    public static final String ACTIVITY_WAITLIST_KEY = "cf:act:waitlist:";
    public static final String ACTIVITY_BLACKLIST_KEY = "cf:act:blacklist:";
    public static final String GLOBAL_BLACKLIST_KEY = "cf:blacklist:global";

    // Redis Stream 异步削峰队列与消费组
    public static final String STREAM_ENROLL_KEY = "cf:stream:enroll";
    public static final String STREAM_WAITLIST_KEY = "cf:stream:waitlist";
    public static final String GROUP_ENROLL = "cg-enroll";
    public static final String GROUP_WAITLIST = "cg-waitlist";

    // RedisIdWorker 自增键前缀
    public static final String ID_ICR_PREFIX = "icr:";
}
