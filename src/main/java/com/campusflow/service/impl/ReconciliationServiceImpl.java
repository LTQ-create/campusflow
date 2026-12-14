package com.campusflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusflow.dto.ConsistencyReportDTO;
import com.campusflow.dto.Result;
import com.campusflow.entity.Activity;
import com.campusflow.entity.Registration;
import com.campusflow.mapper.ActivityMapper;
import com.campusflow.mapper.RegistrationMapper;
import com.campusflow.service.IReconciliationService;
import com.campusflow.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * Redis 与 MySQL 一致性对账服务实现
 */
@Service
@RequiredArgsConstructor
public class ReconciliationServiceImpl implements IReconciliationService {

    private final ActivityMapper activityMapper;
    private final RegistrationMapper registrationMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;

    @Override
    public Result checkConsistency(Long activityId) {
        RLock lock = redissonClient.getLock(RedisConstants.LOCK_RECONCILE_KEY + activityId);
        boolean locked = false;
        try {
            locked = lock.tryLock(3, 10, TimeUnit.SECONDS);
            Activity activity = activityMapper.selectById(activityId);
            if (activity == null) {
                return Result.fail("活动或资源不存在");
            }

            long redisStock = parseLongOrZero(
                    stringRedisTemplate.opsForValue().get(RedisConstants.ACTIVITY_STOCK_KEY + activityId));
            long redisPromoteQuota = parseLongOrZero(
                    stringRedisTemplate.opsForValue().get(RedisConstants.ACTIVITY_PROMOTE_QUOTA_KEY + activityId));
            Long enrolledSize = stringRedisTemplate.opsForSet().size(RedisConstants.ACTIVITY_ENROLLED_KEY + activityId);
            Long waitlistSize = stringRedisTemplate.opsForZSet().zCard(RedisConstants.ACTIVITY_WAITLIST_KEY + activityId);

            long redisEnrolledCount = enrolledSize != null ? enrolledSize : 0L;
            long redisWaitlistCount = waitlistSize != null ? waitlistSize : 0L;

            long mysqlEnrolledCount = registrationMapper.selectCount(
                    new LambdaQueryWrapper<Registration>()
                            .eq(Registration::getActivityId, activityId)
                            .eq(Registration::getStatus, "ENROLLED")
            );
            long mysqlWaitlistedCount = registrationMapper.selectCount(
                    new LambdaQueryWrapper<Registration>()
                            .eq(Registration::getActivityId, activityId)
                            .eq(Registration::getStatus, "WAITLISTED")
            );
            long duplicateUsers = registrationMapper.countDuplicateEnrolledUsers(activityId);

            long total = activity.getTotalStock();
            int mysqlRemaining = activity.getRemainingStock();

            boolean noOversell = redisStock >= 0 && mysqlRemaining >= 0
                    && redisEnrolledCount <= total && mysqlEnrolledCount <= total;
            boolean noDuplicate = duplicateUsers == 0;
            boolean stockSumMatches = (redisStock + redisPromoteQuota + redisEnrolledCount == total)
                    && (mysqlRemaining + mysqlEnrolledCount == total);
            boolean synced = (redisEnrolledCount == mysqlEnrolledCount)
                    && (redisWaitlistCount == mysqlWaitlistedCount)
                    && (redisStock + redisPromoteQuota == mysqlRemaining);

            boolean consistent = noOversell && noDuplicate && stockSumMatches && synced;
            String detail = consistent
                    ? "OK: 零超卖、零重复报名，Redis 与 MySQL 库存及状态完全一致"
                    : String.format("MISMATCH: noOversell=%s, noDuplicate=%s, stockSumMatches=%s, synced=%s",
                            noOversell, noDuplicate, stockSumMatches, synced);

            return Result.ok(ConsistencyReportDTO.builder()
                    .activityId(activityId)
                    .totalStock(activity.getTotalStock())
                    .redisStock(redisStock)
                    .redisPromoteQuota(redisPromoteQuota)
                    .redisEnrolledCount(redisEnrolledCount)
                    .redisWaitlistCount(redisWaitlistCount)
                    .mysqlRemainingStock(mysqlRemaining)
                    .mysqlEnrolledCount(mysqlEnrolledCount)
                    .mysqlWaitlistedCount(mysqlWaitlistedCount)
                    .mysqlDuplicateEnrolledUsers(duplicateUsers)
                    .consistent(consistent)
                    .detail(detail)
                    .build());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.fail("对账锁等待被中断");
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private long parseLongOrZero(String val) {
        if (val == null || val.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
