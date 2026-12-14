USE campusflow;

-- 默认密码均为: Campus@123
-- hash 格式: <32位hex盐>:<sha256(salt + ":" + rawPassword)>
INSERT INTO cf_user (id, username, password_hash, real_name, role, college, status)
VALUES
    (1, 'admin', '63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf', '系统管理员', 'ADMIN', 'ALL', 1),
    (2, 'teacher_zhang', '63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf', '张教授', 'TEACHER', 'CS', 1),
    (3, 'stu_li', '63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf', '李天麒', 'STUDENT', 'CS', 1),
    (4, 'stu_wang', '63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf', '王同学', 'STUDENT', 'EE', 1),
    (5, 'stu_blocked', '63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf', '受限测试账号', 'STUDENT', 'CS', 1)
ON DUPLICATE KEY UPDATE username = VALUES(username);

-- 种子活动与校园资源预约项目 (动态时间窗口，确保启动即处于可报名状态)
INSERT INTO cf_activity (
    id, title, description, item_type, location,
    total_stock, remaining_stock, waitlist_enabled, waitlist_capacity,
    allowed_role, allowed_college, hot_flag, status,
    enroll_start_time, enroll_end_time, event_start_time, event_end_time,
    version, created_by
)
VALUES
    (1, '2026 人工智能前沿技术高峰论坛（千人压测热点场）',
     '面向全校师生开放的大型学术论坛，用于高并发报名与逻辑过期缓存压测场景（初始库存 1000）。',
     'ACTIVITY', '中心校区鼎新大讲堂',
     1000, 1000, 1, 500,
     'ALL', 'ALL', 1, 'PUBLISHED',
     DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 30 DAY),
     DATE_ADD(NOW(), INTERVAL 31 DAY), DATE_ADD(NOW(), INTERVAL 32 DAY),
     0, 1),
    (2, '高并发系统设计实战工作坊（候补递补演示场）',
     '限额 5 人的小班实战工作坊，开启有序候补队列，演示售罄入队与取消自动递补。',
     'ACTIVITY', '计算机楼 B204 研讨室',
     5, 5, 1, 50,
     'STUDENT', 'ALL', 1, 'PUBLISHED',
     DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 30 DAY),
     DATE_ADD(NOW(), INTERVAL 31 DAY), DATE_ADD(NOW(), INTERVAL 32 DAY),
     0, 1),
    (3, '中心图书馆 302 团队研讨室预约',
     '图书馆隔音小组研讨室（配白板与投屏），每次预约限 1 个席位代表团队锁定。',
     'RESOURCE', '中心图书馆 3F-302',
     10, 10, 1, 20,
     'ALL', 'ALL', 0, 'PUBLISHED',
     DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 14 DAY),
     DATE_ADD(NOW(), INTERVAL 15 DAY), DATE_ADD(NOW(), INTERVAL 15 DAY),
     0, 1),
    (4, '物联网工程创新实验室 GPU 算力机位预约',
     '仅限计算机学院(CS)与电子学院(EE)学生预约，用于模型训练与嵌入式实验。',
     'RESOURCE', '南岭校区工科实验楼 508',
     20, 20, 1, 30,
     'STUDENT', 'CS,EE', 0, 'PUBLISHED',
     DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 20 DAY),
     DATE_ADD(NOW(), INTERVAL 21 DAY), DATE_ADD(NOW(), INTERVAL 22 DAY),
     0, 2),
    (5, '宋治平体育馆羽毛球 1 号场地黄金时段',
     '校园羽毛球场地预约（晚间 19:00-21:00），不开启候补队列。',
     'RESOURCE', '宋治平体育馆 1 号场',
     4, 4, 0, 0,
     'ALL', 'ALL', 0, 'PUBLISHED',
     DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 7 DAY),
     DATE_ADD(NOW(), INTERVAL 8 DAY), DATE_ADD(NOW(), INTERVAL 8 DAY),
     0, 1)
ON DUPLICATE KEY UPDATE title = VALUES(title);

-- 为受限测试账号添加针对活动 2 的黑名单记录，便于测试资格拦截
INSERT INTO cf_activity_blacklist (activity_id, user_id, reason)
VALUES (2, 5, '爽约次数过多，限制报名该活动')
ON DUPLICATE KEY UPDATE reason = VALUES(reason);
