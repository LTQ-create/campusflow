-- 原子取消报名脚本
-- KEYS:
--   [1] stockKey        cf:act:stock:{activityId}
--   [2] enrolledSet     cf:act:enrolled:{activityId}
--   [3] waitlistZSet    cf:act:waitlist:{activityId}
--   [4] promoteQuotaKey cf:act:promote_quota:{activityId}
--   [5] enrollStream    cf:stream:enroll
--   [6] waitlistStream  cf:stream:waitlist
-- ARGV:
--   [1] activityId
--   [2] userId
--   [3] nowMs
--
-- Return codes:
--   0 : 用户尚未报名该活动
--   1 : 取消成功且无候补，名额直接回滚到公共库存
--   2 : 取消成功且存在候补队列，名额转入待递补配额并触发异步递补

local activityId = ARGV[1]
local userId = ARGV[2]
local nowMs = ARGV[3]

if redis.call('SISMEMBER', KEYS[2], userId) == 0 then
    return 0
end

redis.call('SREM', KEYS[2], userId)

local waitlistSize = redis.call('ZCARD', KEYS[3])
if waitlistSize > 0 then
    -- 预留名额到 promote_quota，防止并发新请求在递补前抢占该释放名额
    redis.call('INCR', KEYS[4])
    redis.call('XADD', KEYS[6], '*',
        'eventType', 'PROMOTE_TRIGGER',
        'activityId', activityId,
        'cancelledUserId', userId,
        'ts', nowMs
    )
    return 2
else
    redis.call('INCR', KEYS[1])
    redis.call('XADD', KEYS[5], '*',
        'eventType', 'CANCEL_RELEASE',
        'activityId', activityId,
        'userId', userId,
        'ts', nowMs
    )
    return 1
end
