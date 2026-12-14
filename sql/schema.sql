CREATE DATABASE IF NOT EXISTS campusflow
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE campusflow;

-- 用户表
CREATE TABLE IF NOT EXISTS cf_user (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    real_name     VARCHAR(64)  NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'STUDENT' COMMENT 'STUDENT|TEACHER|ADMIN',
    college       VARCHAR(64)  NOT NULL DEFAULT 'ALL',
    status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1=正常, 0=禁用',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_username (username),
    KEY idx_role_college (role, college)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- 校园活动与资源预约项目表
CREATE TABLE IF NOT EXISTS cf_activity (
    id                BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title             VARCHAR(128)  NOT NULL,
    description       TEXT          NULL,
    item_type         VARCHAR(16)   NOT NULL DEFAULT 'ACTIVITY' COMMENT 'ACTIVITY|RESOURCE',
    location          VARCHAR(128)  NOT NULL,
    total_stock       INT           NOT NULL,
    remaining_stock   INT           NOT NULL,
    waitlist_enabled  TINYINT       NOT NULL DEFAULT 1 COMMENT '1=开启候补, 0=关闭',
    waitlist_capacity INT           NOT NULL DEFAULT 200,
    allowed_role      VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT 'ALL|STUDENT|TEACHER',
    allowed_college   VARCHAR(256)  NOT NULL DEFAULT 'ALL' COMMENT 'ALL 或逗号分隔学院列表',
    hot_flag          TINYINT       NOT NULL DEFAULT 0 COMMENT '1=热点活动(启用逻辑过期缓存)',
    status            VARCHAR(16)   NOT NULL DEFAULT 'PUBLISHED' COMMENT 'DRAFT|PUBLISHED|CLOSED',
    enroll_start_time DATETIME      NOT NULL,
    enroll_end_time   DATETIME      NOT NULL,
    event_start_time  DATETIME      NOT NULL,
    event_end_time    DATETIME      NOT NULL,
    version           INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    created_by        BIGINT        NOT NULL,
    created_at        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_status_hot (status, hot_flag),
    KEY idx_enroll_window (enroll_start_time, enroll_end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='校园活动与资源表';

-- 资格黑名单表 (activity_id = 0 表示全局黑名单)
CREATE TABLE IF NOT EXISTS cf_activity_blacklist (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT       NOT NULL DEFAULT 0 COMMENT '0=全局黑名单, >0=指定活动黑名单',
    user_id     BIGINT       NOT NULL,
    reason      VARCHAR(255) NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_activity_user (activity_id, user_id),
    KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报名资格黑名单表';

-- 报名与候补记录表
-- active_flag=1 表示有效占用(ENROLLED/WAITLISTED), NULL 表示已取消/失败(CANCELLED/FAILED)
-- 利用 MySQL 唯一索引允许 NULL 重复的特性，保证同一用户对同一活动最多存在一条有效记录，同时支持取消后重新报名
CREATE TABLE IF NOT EXISTS cf_registration (
    id               BIGINT      NOT NULL PRIMARY KEY COMMENT 'Snowflake ID',
    activity_id      BIGINT      NOT NULL,
    user_id          BIGINT      NOT NULL,
    status           VARCHAR(16) NOT NULL COMMENT 'ENROLLED|WAITLISTED|CANCELLED|FAILED',
    source           VARCHAR(24) NOT NULL DEFAULT 'DIRECT' COMMENT 'DIRECT|WAITLIST_PROMOTED',
    active_flag      TINYINT     NULL DEFAULT 1 COMMENT '1=有效占座/候补, NULL=已释放',
    waitlist_joined_at DATETIME  NULL,
    promoted_at      DATETIME    NULL,
    cancelled_at     DATETIME    NULL,
    created_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_active_enroll (activity_id, user_id, active_flag),
    KEY idx_user_status (user_id, status),
    KEY idx_activity_status (activity_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报名与候补记录表';

-- 报名状态流转审计日志表
CREATE TABLE IF NOT EXISTS cf_registration_state_log (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    registration_id BIGINT       NOT NULL,
    activity_id     BIGINT       NOT NULL,
    user_id         BIGINT       NOT NULL,
    from_status     VARCHAR(16)  NULL,
    to_status       VARCHAR(16)  NOT NULL,
    event_type      VARCHAR(32)  NOT NULL COMMENT 'ENROLL_DIRECT|WAITLIST_JOIN|WAITLIST_PROMOTE|USER_CANCEL|WAITLIST_CANCEL',
    remark          VARCHAR(255) NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_registration_id (registration_id),
    KEY idx_activity_user (activity_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报名状态流转日志表';

-- Redis Stream 死信队列记录表
CREATE TABLE IF NOT EXISTS cf_stream_dead_letter (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    stream_key    VARCHAR(64)  NOT NULL,
    message_id    VARCHAR(64)  NOT NULL,
    payload       TEXT         NOT NULL,
    error_message VARCHAR(512) NULL,
    retry_count   INT          NOT NULL DEFAULT 0,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING|RESOLVED',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_stream_msg (stream_key, message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Stream 死信队列记录表';
