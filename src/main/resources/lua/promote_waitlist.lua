-- 原子候补递补弹窗出队脚本 (由 WaitlistStreamConsumer 在 Redisson 锁保护下调用)
-- KEYS:
--   [1] stockKey           cf:act:stock:{activityId}
--   [2] enrolledSet        cf:act:enrolled:{activityId}
--   [3] waitlistZSet       cf:act:waitlist:{activityId}
--   [4] promoteQuotaKey    cf:act:promote_quota:{activityId}
--   [5] actBlacklistSet    cf:act:blacklist:{activityId}
--   [6] globalBlacklistSet cf:blacklist:global
-- ARGV:
--   [1] activityId
--
-- Return String:
--   "NO_QUOTA"             : 当前无待递补配额
--   "EMPTY_RETURNED_STOCK" : 候补队列已无合法候选人，配额已退回公共库存
--   "<userId>"             : 成功递补的用户 ID

local quota = tonumber(redis.call('GET', KEYS[4]) or '0')
if quota == nil or quota <= 0 then
    return 'NO_QUOTA'
end

while true do
    local popped = redis.call('ZPOPMIN', KEYS[3], 1)
    if #popped == 0 then
        redis.call('DECR', KEYS[4])
        redis.call('INCR', KEYS[1])
        return 'EMPTY_RETURNED_STOCK'
    end

    local candidateId = popped[1]
    local inActBlacklist = redis.call('SISMEMBER', KEYS[5], candidateId) == 1
    local inGlobalBlacklist = redis.call('SISMEMBER', KEYS[6], candidateId) == 1
    local alreadyEnrolled = redis.call('SISMEMBER', KEYS[2], candidateId) == 1

    if not inActBlacklist and not inGlobalBlacklist and not alreadyEnrolled then
        redis.call('DECR', KEYS[4])
        redis.call('SADD', KEYS[2], candidateId)
        return tostring(candidateId)
    end
end
