-- 原子高并发报名脚本
-- KEYS:
--   [1] ruleHash           cf:act:rule:{activityId}
--   [2] stockKey           cf:act:stock:{activityId}
--   [3] enrolledSet        cf:act:enrolled:{activityId}
--   [4] waitlistZSet       cf:act:waitlist:{activityId}
--   [5] actBlacklistSet    cf:act:blacklist:{activityId}
--   [6] globalBlacklistSet cf:blacklist:global
--   [7] enrollStream       cf:stream:enroll
-- ARGV:
--   [1] activityId
--   [2] userId
--   [3] userRole
--   [4] userCollege
--   [5] userStatus
--   [6] nowMs
--   [7] registrationId
--
-- Return codes:
--    1 : 报名成功
--    0 : 库存不足 (可转入候补)
--   -1 : 活动不存在或未预热
--   -2 : 活动未发布或不在报名时间窗口内
--   -3 : 用户无报名资格或已被列入黑名单
--   -4 : 已报名成功，请勿重复报名
--   -5 : 已在候补队列中

if redis.call('EXISTS', KEYS[1]) == 0 then
    return -1
end

local rule = redis.call('HMGET', KEYS[1], 'status', 'startMs', 'endMs', 'allowedRole', 'allowedCollege')
local status = rule[1]
local startMs = tonumber(rule[2] or '0')
local endMs = tonumber(rule[3] or '0')
local allowedRole = rule[4] or 'ALL'
local allowedCollege = rule[5] or 'ALL'

local activityId = ARGV[1]
local userId = ARGV[2]
local userRole = ARGV[3]
local userCollege = ARGV[4]
local userStatus = ARGV[5]
local nowMs = tonumber(ARGV[6])
local registrationId = ARGV[7]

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

local stock = tonumber(redis.call('GET', KEYS[2]) or '0')
if stock == nil or stock <= 0 then
    return 0
end

redis.call('DECR', KEYS[2])
redis.call('SADD', KEYS[3], userId)
redis.call('XADD', KEYS[7], '*',
    'eventType', 'ENROLL',
    'registrationId', registrationId,
    'activityId', activityId,
    'userId', userId,
    'ts', ARGV[6]
)

return 1
