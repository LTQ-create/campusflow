package com.campusflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.campusflow.dto.CancelResultDTO;
import com.campusflow.dto.EnrollResultDTO;
import com.campusflow.dto.RegistrationDTO;
import com.campusflow.dto.Result;
import com.campusflow.dto.UserDTO;
import com.campusflow.dto.WaitlistPositionDTO;
import com.campusflow.dto.WaitlistResultDTO;
import com.campusflow.entity.Activity;
import com.campusflow.entity.Registration;
import com.campusflow.entity.RegistrationStateLog;
import com.campusflow.mapper.ActivityMapper;
import com.campusflow.mapper.RegistrationMapper;
import com.campusflow.mapper.RegistrationStateLogMapper;
import com.campusflow.service.IRegistrationService;
import com.campusflow.utils.RedisConstants;
import com.campusflow.utils.RedisIdWorker;
import com.campusflow.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 限额报名、有序候补与取消递补服务实现（黑马点评 Lua + RedisIdWorker + Stream 异步削峰模式）
 */
@Service
@RequiredArgsConstructor
public class RegistrationServiceImpl extends ServiceImpl<RegistrationMapper, Registration> implements IRegistrationService {

    private static final long SCORE_EPOCH_MS = 1767225600000L; // 2026-01-01T00:00:00Z

    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> enrollScript;
    private final DefaultRedisScript<Long> waitlistJoinScript;
    private final DefaultRedisScript<Long> waitlistLeaveScript;
    private final DefaultRedisScript<Long> cancelEnrollScript;
    private final RedisIdWorker redisIdWorker;
    private final RegistrationStateLogMapper stateLogMapper;
    private final ActivityMapper activityMapper;

    private final AtomicLong waitlistSequence = new AtomicLong(0L);

    @Override
    public Result enroll(Long activityId) {
        UserDTO user = UserHolder.getUser();
        long registrationId = redisIdWorker.nextId("reg");
        long nowMs = System.currentTimeMillis();

        List<String> keys = Arrays.asList(
                RedisConstants.ACTIVITY_RULE_KEY + activityId,
                RedisConstants.ACTIVITY_STOCK_KEY + activityId,
                RedisConstants.ACTIVITY_ENROLLED_KEY + activityId,
                RedisConstants.ACTIVITY_WAITLIST_KEY + activityId,
                RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId,
                RedisConstants.GLOBAL_BLACKLIST_KEY,
                RedisConstants.STREAM_ENROLL_KEY
        );

        Long result = stringRedisTemplate.execute(
                enrollScript,
                keys,
                String.valueOf(activityId),
                String.valueOf(user.getId()),
                user.getRole(),
                user.getCollege(),
                String.valueOf(user.getStatus()),
                String.valueOf(nowMs),
                String.valueOf(registrationId)
        );

        if (result == null) {
            return Result.fail("报名系统繁忙，请稍后重试");
        }

        return switch (result.intValue()) {
            case 1 -> Result.ok(EnrollResultDTO.builder()
                    .registrationId(registrationId)
                    .activityId(activityId)
                    .userId(user.getId())
                    .status("ENROLLED")
                    .message("报名成功")
                    .build());
            case 0 -> Result.fail("名额已抢光");
            case -1 -> Result.fail("活动或资源不存在");
            case -2 -> Result.fail("不在开放报名时间窗口内或未发布");
            case -3 -> Result.fail("不满足报名资格或已被列入黑名单");
            case -4 -> Result.fail("不能重复报名");
            case -5 -> Result.fail("您已在候补队列中");
            default -> Result.fail("报名失败");
        };
    }

    @Override
    public Result joinWaitlist(Long activityId) {
        UserDTO user = UserHolder.getUser();
        long registrationId = redisIdWorker.nextId("reg");
        long nowMs = System.currentTimeMillis();
        long seq = waitlistSequence.incrementAndGet() % 1000L;
        long score = Math.max(1L, nowMs - SCORE_EPOCH_MS) * 1000L + seq;

        List<String> keys = Arrays.asList(
                RedisConstants.ACTIVITY_RULE_KEY + activityId,
                RedisConstants.ACTIVITY_STOCK_KEY + activityId,
                RedisConstants.ACTIVITY_ENROLLED_KEY + activityId,
                RedisConstants.ACTIVITY_WAITLIST_KEY + activityId,
                RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId,
                RedisConstants.GLOBAL_BLACKLIST_KEY,
                RedisConstants.STREAM_WAITLIST_KEY
        );

        Long result = stringRedisTemplate.execute(
                waitlistJoinScript,
                keys,
                String.valueOf(activityId),
                String.valueOf(user.getId()),
                user.getRole(),
                user.getCollege(),
                String.valueOf(user.getStatus()),
                String.valueOf(nowMs),
                String.valueOf(registrationId),
                String.valueOf(score)
        );

        if (result == null) {
            return Result.fail("候补系统繁忙，请稍后重试");
        }
        if (result >= 1) {
            Long total = stringRedisTemplate.opsForZSet().zCard(RedisConstants.ACTIVITY_WAITLIST_KEY + activityId);
            return Result.ok(WaitlistResultDTO.builder()
                    .registrationId(registrationId)
                    .activityId(activityId)
                    .userId(user.getId())
                    .rank(result)
                    .totalWaitlist(total != null ? total : result)
                    .status("WAITLISTED")
                    .message("已加入候补队列，当前排第 " + result + " 位")
                    .build());
        }

        return switch (result.intValue()) {
            case -1 -> Result.fail("活动或资源不存在");
            case -2 -> Result.fail("不在开放报名时间窗口内或未发布");
            case -3 -> Result.fail("不满足报名资格或已被列入黑名单");
            case -4 -> Result.fail("不能重复报名");
            case -5 -> Result.fail("您已在候补队列中");
            case -6 -> Result.fail("该活动未开启候补队列");
            case -7 -> Result.fail("当前仍有剩余名额，请直接报名");
            case -8 -> Result.fail("候补队列已满");
            default -> Result.fail("加入候补队列失败");
        };
    }

    @Override
    public Result leaveWaitlist(Long activityId) {
        UserDTO user = UserHolder.getUser();
        long nowMs = System.currentTimeMillis();
        List<String> keys = Arrays.asList(
                RedisConstants.ACTIVITY_WAITLIST_KEY + activityId,
                RedisConstants.STREAM_WAITLIST_KEY
        );

        Long result = stringRedisTemplate.execute(
                waitlistLeaveScript,
                keys,
                String.valueOf(activityId),
                String.valueOf(user.getId()),
                String.valueOf(nowMs)
        );

        if (result == null || result == 0L) {
            return Result.fail("您当前不在该活动的候补队列中");
        }

        return Result.ok(CancelResultDTO.builder()
                .activityId(activityId)
                .userId(user.getId())
                .action("WAITLIST_LEFT")
                .message("已退出候补队列")
                .build());
    }

    @Override
    public Result cancelEnrollment(Long activityId) {
        UserDTO user = UserHolder.getUser();
        long nowMs = System.currentTimeMillis();
        List<String> keys = Arrays.asList(
                RedisConstants.ACTIVITY_STOCK_KEY + activityId,
                RedisConstants.ACTIVITY_ENROLLED_KEY + activityId,
                RedisConstants.ACTIVITY_WAITLIST_KEY + activityId,
                RedisConstants.ACTIVITY_PROMOTE_QUOTA_KEY + activityId,
                RedisConstants.STREAM_ENROLL_KEY,
                RedisConstants.STREAM_WAITLIST_KEY
        );

        Long result = stringRedisTemplate.execute(
                cancelEnrollScript,
                keys,
                String.valueOf(activityId),
                String.valueOf(user.getId()),
                String.valueOf(nowMs)
        );

        if (result == null || result == 0L) {
            return Result.fail("您尚未成功报名该活动");
        }

        if (result == 2L) {
            return Result.ok(CancelResultDTO.builder()
                    .activityId(activityId)
                    .userId(user.getId())
                    .action("CANCELLED_PROMOTE_TRIGGERED")
                    .message("已取消报名，名额已进入候补递补流程")
                    .build());
        }

        return Result.ok(CancelResultDTO.builder()
                .activityId(activityId)
                .userId(user.getId())
                .action("CANCELLED_STOCK_RELEASED")
                .message("已取消报名，名额已释放回库存")
                .build());
    }

    @Override
    public Result queryWaitlistPosition(Long activityId) {
        UserDTO user = UserHolder.getUser();
        String waitlistKey = RedisConstants.ACTIVITY_WAITLIST_KEY + activityId;
        Long zeroBasedRank = stringRedisTemplate.opsForZSet().rank(waitlistKey, String.valueOf(user.getId()));
        Long total = stringRedisTemplate.opsForZSet().zCard(waitlistKey);

        return Result.ok(WaitlistPositionDTO.builder()
                .activityId(activityId)
                .userId(user.getId())
                .inWaitlist(zeroBasedRank != null)
                .rank(zeroBasedRank != null ? zeroBasedRank + 1 : null)
                .totalWaitlist(total != null ? total : 0L)
                .build());
    }

    @Override
    public Result queryMyRegistrations() {
        UserDTO user = UserHolder.getUser();
        List<Registration> list = lambdaQuery()
                .eq(Registration::getUserId, user.getId())
                .orderByDesc(Registration::getCreatedAt)
                .list();
        if (list.isEmpty()) {
            return Result.ok(Collections.emptyList(), 0L);
        }

        Set<Long> activityIds = list.stream().map(Registration::getActivityId).collect(Collectors.toSet());
        Map<Long, Activity> activityMap = activityMapper.selectBatchIds(activityIds).stream()
                .collect(Collectors.toMap(Activity::getId, Function.identity()));

        List<RegistrationDTO> dtos = list.stream().map(reg -> {
            Activity act = activityMap.get(reg.getActivityId());
            return RegistrationDTO.builder()
                    .id(reg.getId())
                    .activityId(reg.getActivityId())
                    .activityTitle(act != null ? act.getTitle() : null)
                    .itemType(act != null ? act.getItemType() : null)
                    .location(act != null ? act.getLocation() : null)
                    .status(reg.getStatus())
                    .source(reg.getSource())
                    .waitlistJoinedAt(reg.getWaitlistJoinedAt())
                    .promotedAt(reg.getPromotedAt())
                    .cancelledAt(reg.getCancelledAt())
                    .createdAt(reg.getCreatedAt())
                    .build();
        }).toList();
        return Result.ok(dtos, (long) dtos.size());
    }

    @Override
    public Result queryStateLogs(Long registrationId) {
        UserDTO user = UserHolder.getUser();
        Registration reg = getById(registrationId);
        if (reg == null) {
            return Result.fail("报名记录不存在");
        }
        if (!user.isAdminOrTeacher() && !reg.getUserId().equals(user.getId())) {
            return Result.fail("无权限查看该记录状态日志");
        }
        List<RegistrationStateLog> logs = stateLogMapper.selectList(
                new LambdaQueryWrapper<RegistrationStateLog>()
                        .eq(RegistrationStateLog::getRegistrationId, registrationId)
                        .orderByAsc(RegistrationStateLog::getId)
        );
        return Result.ok(logs);
    }
}
