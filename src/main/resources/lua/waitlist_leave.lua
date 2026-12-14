-- 原子退出候补队列脚本
-- KEYS:
--   [1] waitlistZSet   cf:act:waitlist:{activityId}
--   [2] waitlistStream cf:stream:waitlist
-- ARGV:
--   [1] activityId
--   [2] userId
--   [3] nowMs
--
-- Return codes:
--   1 : 退出成功
--   0 : 当前不在候补队列中

local removed = redis.call('ZREM', KEYS[1], ARGV[2])
if removed == 0 then
    return 0
end

redis.call('XADD', KEYS[2], '*',
    'eventType', 'WAITLIST_LEAVE',
    'activityId', ARGV[1],
    'userId', ARGV[2],
    'ts', ARGV[3]
)

return 1
