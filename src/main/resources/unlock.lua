-- 校验线程标识并原子释放分布式锁 (黑马点评 SimpleRedisLock 同款)
if (redis.call('get', KEYS[1]) == ARGV[1]) then
    return redis.call('del', KEYS[1])
end
return 0
