package com.campusflow.stream;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.campusflow.entity.Registration;
import com.campusflow.entity.RegistrationStateLog;
import com.campusflow.entity.StreamDeadLetter;
import com.campusflow.mapper.ActivityMapper;
import com.campusflow.mapper.RegistrationMapper;
import com.campusflow.mapper.RegistrationStateLogMapper;
import com.campusflow.mapper.StreamDeadLetterMapper;
import com.campusflow.utils.RedisConstants;
import com.campusflow.utils.RedisIdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Redis Stream 事件事务落库服务（由 StreamMessageDispatcher 跨 Bean 调用以保证 @Transactional 生效）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StreamPersistenceService {

    private final RegistrationMapper registrationMapper;
    private final RegistrationStateLogMapper stateLogMapper;
    private final ActivityMapper activityMapper;
    private final StreamDeadLetterMapper deadLetterMapper;
    private final RedisIdWorker redisIdWorker;
    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<String> promoteWaitlistScript;
    private final RedissonClient redissonClient;

    @Transactional(rollbackFor = Exception.class)
    public void handleEnroll(Map<Object, Object> body) {
        long registrationId = Long.parseLong(str(body.get("registrationId")));
        long activityId = Long.parseLong(str(body.get("activityId")));
        long userId = Long.parseLong(str(body.get("userId")));
        long ts = parseTs(body.get("ts"));

        if (registrationMapper.selectById(registrationId) != null) {
            return;
        }

        Registration registration = new Registration()
                .setId(registrationId)
                .setActivityId(activityId)
                .setUserId(userId)
                .setStatus("ENROLLED")
                .setSource("DIRECT")
                .setActiveFlag(1)
                .setCreatedAt(toLocalDateTime(ts));

        try {
            registrationMapper.insert(registration);
        } catch (DuplicateKeyException e) {
            log.info("Duplicate active enroll ignored idempotently: activityId={}, userId={}", activityId, userId);
            return;
        }

        int updated = activityMapper.decrementStockIfAvailable(activityId);
        if (updated == 0) {
            log.warn("MySQL stock decrement returned 0 for activityId={}, registrationId={}", activityId, registrationId);
        }

        insertStateLog(registrationId, activityId, userId, null,
                "ENROLLED", "ENROLL_DIRECT", "高并发报名成功");
    }

    @Transactional(rollbackFor = Exception.class)
    public void handleCancelRelease(Map<Object, Object> body) {
        long activityId = Long.parseLong(str(body.get("activityId")));
        long userId = Long.parseLong(str(body.get("userId")));
        long ts = parseTs(body.get("ts"));
        LocalDateTime cancelTime = toLocalDateTime(ts);

        Registration activeReg = findActiveRegistration(activityId, userId);
        if (activeReg == null) {
            throw new IllegalStateException("Active ENROLLED record not yet persisted for activityId="
                    + activityId + ", userId=" + userId);
        }
        if (!"ENROLLED".equals(activeReg.getStatus())) {
            return;
        }

        markRegistrationCancelled(activeReg.getId(), cancelTime);
        activityMapper.incrementStockIfUnderTotal(activityId);
        insertStateLog(activeReg.getId(), activityId, userId, "ENROLLED",
                "CANCELLED", "USER_CANCEL", "用户取消报名，名额直接回滚库存");
    }

    @Transactional(rollbackFor = Exception.class)
    public void handleWaitlistJoin(Map<Object, Object> body) {
        long registrationId = Long.parseLong(str(body.get("registrationId")));
        long activityId = Long.parseLong(str(body.get("activityId")));
        long userId = Long.parseLong(str(body.get("userId")));
        long ts = parseTs(body.get("ts"));

        if (registrationMapper.selectById(registrationId) != null) {
            return;
        }

        Registration reg = new Registration()
                .setId(registrationId)
                .setActivityId(activityId)
                .setUserId(userId)
                .setStatus("WAITLISTED")
                .setSource("DIRECT")
                .setActiveFlag(1)
                .setWaitlistJoinedAt(toLocalDateTime(ts));

        try {
            registrationMapper.insert(reg);
        } catch (DuplicateKeyException e) {
            log.info("Duplicate active waitlist ignored idempotently: activityId={}, userId={}", activityId, userId);
            return;
        }

        insertStateLog(registrationId, activityId, userId, null,
                "WAITLISTED", "WAITLIST_JOIN", "名额已满，进入候补队列");
    }

    @Transactional(rollbackFor = Exception.class)
    public void handleWaitlistLeave(Map<Object, Object> body) {
        long activityId = Long.parseLong(str(body.get("activityId")));
        long userId = Long.parseLong(str(body.get("userId")));
        long ts = parseTs(body.get("ts"));

        Registration activeReg = findActiveRegistration(activityId, userId);
        if (activeReg == null) {
            throw new IllegalStateException("Active WAITLISTED record not yet persisted for activityId="
                    + activityId + ", userId=" + userId);
        }
        if (!"WAITLISTED".equals(activeReg.getStatus())) {
            return;
        }

        markRegistrationCancelled(activeReg.getId(), toLocalDateTime(ts));
        insertStateLog(activeReg.getId(), activityId, userId, "WAITLISTED",
                "CANCELLED", "WAITLIST_CANCEL", "用户主动退出候补队列");
    }

    @Transactional(rollbackFor = Exception.class)
    public void handlePromoteTrigger(Map<Object, Object> body) {
        long activityId = Long.parseLong(str(body.get("activityId")));
        long cancelledUserId = Long.parseLong(str(body.get("cancelledUserId")));
        long ts = parseTs(body.get("ts"));
        LocalDateTime now = toLocalDateTime(ts);

        RLock lock = redissonClient.getLock(RedisConstants.LOCK_PROMOTE_KEY + activityId);
        boolean locked = false;
        try {
            locked = lock.tryLock(5, 15, TimeUnit.SECONDS);
            if (!locked) {
                throw new IllegalStateException("Failed to acquire promote lock for activityId=" + activityId);
            }

            // 步骤 A: 确认取消方在 MySQL 中已完成落库并置为 CANCELLED，若未落库则抛异常由 PEL 重试
            Registration cancelledReg = findActiveRegistration(activityId, cancelledUserId);
            if (cancelledReg != null && "ENROLLED".equals(cancelledReg.getStatus())) {
                markRegistrationCancelled(cancelledReg.getId(), now);
                insertStateLog(cancelledReg.getId(), activityId, cancelledUserId,
                        "ENROLLED", "CANCELLED", "USER_CANCEL", "用户取消报名，触发候补自动递补");
            } else if (cancelledReg == null) {
                boolean hasCancelled = registrationMapper.selectCount(
                        new LambdaQueryWrapper<Registration>()
                                .eq(Registration::getActivityId, activityId)
                                .eq(Registration::getUserId, cancelledUserId)
                                .eq(Registration::getStatus, "CANCELLED")
                ) > 0;
                if (!hasCancelled) {
                    throw new IllegalStateException("Cancelled user ENROLLED record not yet persisted: activityId="
                            + activityId + ", userId=" + cancelledUserId);
                }
            }

            // 步骤 B: 执行 promote_waitlist.lua 弹出队首合法候补者
            List<String> keys = Arrays.asList(
                    RedisConstants.ACTIVITY_STOCK_KEY + activityId,
                    RedisConstants.ACTIVITY_ENROLLED_KEY + activityId,
                    RedisConstants.ACTIVITY_WAITLIST_KEY + activityId,
                    RedisConstants.ACTIVITY_PROMOTE_QUOTA_KEY + activityId,
                    RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId,
                    RedisConstants.GLOBAL_BLACKLIST_KEY
            );
            String promoteResult = stringRedisTemplate.execute(promoteWaitlistScript, keys, String.valueOf(activityId));

            if (promoteResult == null || "NO_QUOTA".equals(promoteResult)) {
                return;
            }
            if ("EMPTY_RETURNED_STOCK".equals(promoteResult)) {
                activityMapper.incrementStockIfUnderTotal(activityId);
                return;
            }

            long promotedUserId = Long.parseLong(promoteResult);
            Registration waitlistReg = findActiveRegistration(activityId, promotedUserId);
            LocalDateTime promotedTime = LocalDateTime.now();

            if (waitlistReg != null) {
                registrationMapper.update(null, new LambdaUpdateWrapper<Registration>()
                        .eq(Registration::getId, waitlistReg.getId())
                        .set(Registration::getStatus, "ENROLLED")
                        .set(Registration::getSource, "WAITLIST_PROMOTED")
                        .set(Registration::getPromotedAt, promotedTime)
                );
                insertStateLog(waitlistReg.getId(), activityId, promotedUserId,
                        "WAITLISTED", "ENROLLED", "WAITLIST_PROMOTE", "候补队列自动递补成功");
            } else {
                long regId = redisIdWorker.nextId("reg");
                Registration reg = new Registration()
                        .setId(regId)
                        .setActivityId(activityId)
                        .setUserId(promotedUserId)
                        .setStatus("ENROLLED")
                        .setSource("WAITLIST_PROMOTED")
                        .setActiveFlag(1)
                        .setPromotedAt(promotedTime);
                registrationMapper.insert(reg);
                insertStateLog(regId, activityId, promotedUserId,
                        "WAITLISTED", "ENROLLED", "WAITLIST_PROMOTE", "候补队列自动递补成功(兜底落库)");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for promote lock", e);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    public void saveDeadLetter(String streamKey, String messageId, String payload, String errorMsg, int retryCount) {
        StreamDeadLetter dl = new StreamDeadLetter()
                .setStreamKey(streamKey)
                .setMessageId(messageId)
                .setPayload(payload)
                .setErrorMessage(errorMsg != null && errorMsg.length() > 500 ? errorMsg.substring(0, 500) : errorMsg)
                .setRetryCount(retryCount)
                .setStatus("PENDING");
        try {
            deadLetterMapper.insert(dl);
        } catch (DuplicateKeyException ignored) {
        }
    }

    private Registration findActiveRegistration(Long activityId, Long userId) {
        return registrationMapper.selectOne(new LambdaQueryWrapper<Registration>()
                .eq(Registration::getActivityId, activityId)
                .eq(Registration::getUserId, userId)
                .eq(Registration::getActiveFlag, 1));
    }

    private void markRegistrationCancelled(Long registrationId, LocalDateTime cancelledAt) {
        registrationMapper.update(null, new LambdaUpdateWrapper<Registration>()
                .eq(Registration::getId, registrationId)
                .set(Registration::getStatus, "CANCELLED")
                .set(Registration::getActiveFlag, null)
                .set(Registration::getCancelledAt, cancelledAt));
    }

    private void insertStateLog(Long regId, Long activityId, Long userId,
                                String fromStatus, String toStatus, String eventType, String remark) {
        stateLogMapper.insert(new RegistrationStateLog()
                .setRegistrationId(regId)
                .setActivityId(activityId)
                .setUserId(userId)
                .setFromStatus(fromStatus)
                .setToStatus(toStatus)
                .setEventType(eventType)
                .setRemark(remark));
    }

    private String str(Object obj) {
        return obj != null ? String.valueOf(obj) : "";
    }

    private long parseTs(Object obj) {
        try {
            return obj != null ? Long.parseLong(String.valueOf(obj)) : System.currentTimeMillis();
        } catch (NumberFormatException e) {
            return System.currentTimeMillis();
        }
    }

    private LocalDateTime toLocalDateTime(long epochMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault());
    }
}
