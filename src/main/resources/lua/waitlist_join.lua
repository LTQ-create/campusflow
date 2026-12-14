-- 原子加入有序候补队列脚本
-- KEYS:
--   [1] ruleHash           cf:act:rule:{activityId}
--   [2] stockKey           cf:act:stock:{activityId}
--   [3] enrolledSet        cf:act:enrolled:{activityId}
--   [4] waitlistZSet       cf:act:waitlist:{activityId}
--   [5] actBlacklistSet    cf:act:blacklist:{activityId}
--   [6] globalBlacklistSet cf:blacklist:global
--   [7] waitlistStream     cf:stream:waitlist
-- ARGV:
--   [1] activityId
--   [2] userId
--   [3] userRole
--   [4] userCollege
--   [5] userStatus
--   [6] nowMs
--   [7] registrationId
--   [8] score (单调递增 FIFO 排序分值)
--
-- Return codes:
--   >= 1 : 入队成功，返回当前候补名次 (1-based)
--     -1 : 活动不存在
--     -2 : 不在开放报名时间内
--     -3 : 无资格或黑名单
--     -4 : 已报名成功
--     -5 : 已在候补队列中
--     -6 : 未开启候补队列
--     -7 : 当前仍有剩余库存，请直接报名
--     -8 : 候补队列已满

if redis.call('EXISTS', KEYS[1]) == 0 then
    return -1
end

local rule = redis.call('HMGET', KEYS[1],
    'status', 'startMs', 'endMs', 'allowedRole', 'allowedCollege', 'waitlistEnabled', 'waitlistCapacity')
local status = rule[1]
local startMs = tonumber(rule[2] or '0')
local endMs = tonumber(rule[3] or '0')
local allowedRole = rule[4] or 'ALL'
local allowedCollege = rule[5] or 'ALL'
local waitlistEnabled = rule[6] or '0'
local waitlistCapacity = tonumber(rule[7] or '0')

local activityId = ARGV[1]
local userId = ARGV[2]
local userRole = ARGV[3]
local userCollege = ARGV[4]
local userStatus = ARGV[5]
local nowMs = tonumber(ARGV[6])
local registrationId = ARGV[7]
local score = tonumber(ARGV[8])

if status ~= 'PUBLISHED' or nowMs < startMs or nowMs > endMs then
    return -2
end

if userStatus ~= '1' then
    return -3
end
if redis.call('SISMEMBER', KEYS[5], userId) == 1 or redis.call('SISMEMBER', KEYS[6], userId) == 1 then
    return -3
end
if allowedRole ~= 'ALL' and allowedRole ~= userRole then
    return -3
end
if allowedCollege ~= 'ALL' then
    if string.find(',' .. allowedCollege .. ',', ',' .. userCollege .. ',', 1, true) == nil then
        return -3
    end
end

if redis.call('SISMEMBER', KEYS[3], userId) == 1 then
    return -4
end
if redis.call('ZSCORE', KEYS[4], userId) ~= false then
    return -5
end

if waitlistEnabled ~= '1' then
    return -6
end

local stock = tonumber(redis.call('GET', KEYS[2]) or '0')
if stock ~= nil and stock > 0 then
    return -7
end

local currentSize = redis.call('ZCARD', KEYS[4])
if currentSize >= waitlistCapacity then
    return -8
end

redis.call('ZADD', KEYS[4], score, userId)
local rank = redis.call('ZRANK', KEYS[4], userId) + 1

redis.call('XADD', KEYS[7], '*',
    'eventType', 'WAITLIST_JOIN',
    'registrationId', registrationId,
    'activityId', activityId,
    'userId', userId,
    'rank', tostring(rank),
    'ts', ARGV[6]
)

return rank
