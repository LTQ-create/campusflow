package com.campusflow.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.campusflow.dto.ActivityDetailDTO;
import com.campusflow.dto.ActivityFormDTO;
import com.campusflow.dto.BlacklistFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.entity.Activity;
import com.campusflow.entity.ActivityBlacklist;
import com.campusflow.entity.Registration;
import com.campusflow.mapper.ActivityBlacklistMapper;
import com.campusflow.mapper.ActivityMapper;
import com.campusflow.mapper.RegistrationMapper;
import com.campusflow.service.IActivityService;
import com.campusflow.utils.BusinessException;
import com.campusflow.utils.CacheClient;
import com.campusflow.utils.RedisConstants;
import com.campusflow.utils.SystemConstants;
import com.campusflow.utils.UserHolder;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 校园活动与资源服务实现（黑马点评 ServiceImpl + CacheClient 多级缓存规范）
 */
@Slf4j
@Service
public class ActivityServiceImpl extends ServiceImpl<ActivityMapper, Activity> implements IActivityService {

    private static final ZoneId DEFAULT_ZONE = ZoneId.systemDefault();

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private CacheClient cacheClient;

    @Resource
    private ActivityBlacklistMapper blacklistMapper;

    @Resource
    private RegistrationMapper registrationMapper;

    @Value("${campusflow.cache.logical-expire-seconds:300}")
    private long logicalExpireSeconds;

    @Value("${campusflow.cache.normal-ttl-seconds:600}")
    private long normalTtlSeconds;

    @Value("${campusflow.cache.ttl-jitter-seconds:120}")
    private long ttlJitterSeconds;

    @Override
    public Result queryActivityList(Integer current, Integer size, String itemType, String status) {
        int pageNum = current != null && current > 0 ? current : 1;
        int pageSize = size != null && size > 0
                ? Math.min(size, SystemConstants.MAX_PAGE_SIZE)
                : SystemConstants.DEFAULT_PAGE_SIZE;

        Page<Activity> page = lambdaQuery()
                .eq(StrUtil.isNotBlank(itemType), Activity::getItemType,
                        StrUtil.isNotBlank(itemType) ? itemType.trim().toUpperCase() : null)
                .eq(StrUtil.isNotBlank(status), Activity::getStatus,
                        StrUtil.isNotBlank(status) ? status.trim().toUpperCase() : null)
                .orderByDesc(Activity::getHotFlag, Activity::getId)
                .page(new Page<>(pageNum, pageSize));

        List<ActivityDetailDTO> records = page.getRecords().stream()
                .map(this::toDetailDTO)
                .toList();
        return Result.ok(records, page.getTotal());
    }

    @Override
    public Result queryById(Long id) {
        ActivityDetailDTO detail;
        String hotKey = RedisConstants.CACHE_HOT_ACTIVITY_KEY + id;
        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(hotKey))) {
            detail = cacheClient.queryWithLogicalExpire(
                    RedisConstants.CACHE_HOT_ACTIVITY_KEY,
                    RedisConstants.LOCK_ACTIVITY_KEY,
                    id,
                    ActivityDetailDTO.class,
                    this::loadDetailFromDb,
                    logicalExpireSeconds,
                    TimeUnit.SECONDS
            );
        } else {
            detail = cacheClient.queryWithPassThrough(
                    RedisConstants.CACHE_ACTIVITY_KEY,
                    id,
                    ActivityDetailDTO.class,
                    this::loadDetailFromDb,
                    normalTtlSeconds,
                    ttlJitterSeconds
            );
            if (detail != null && Integer.valueOf(1).equals(detail.getHotFlag())) {
                cacheClient.setWithLogicalExpire(hotKey, detail, logicalExpireSeconds, TimeUnit.SECONDS);
            }
        }

        if (detail == null) {
            return Result.fail("活动或资源不存在");
        }

        // 用 Redis 实时库存与候补队列人数覆盖快照值
        String stockStr = stringRedisTemplate.opsForValue().get(RedisConstants.ACTIVITY_STOCK_KEY + id);
        if (stockStr != null) {
            try {
                detail.setRemainingStock(Integer.parseInt(stockStr));
            } catch (NumberFormatException ignored) {
            }
        }
        Long waitlistCount = stringRedisTemplate.opsForZSet().zCard(RedisConstants.ACTIVITY_WAITLIST_KEY + id);
        detail.setWaitlistCount(waitlistCount != null ? waitlistCount : 0L);
        return Result.ok(detail);
    }

    @Override
    public void saveActivity2Redis(Long id, Long expireSeconds) {
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException("活动或资源不存在");
        }

        syncRuleHash(activity);

        stringRedisTemplate.opsForValue().set(
                RedisConstants.ACTIVITY_STOCK_KEY + id,
                String.valueOf(activity.getRemainingStock())
        );
        stringRedisTemplate.opsForValue().setIfAbsent(
                RedisConstants.ACTIVITY_PROMOTE_QUOTA_KEY + id,
                "0"
        );

        syncBlacklistSets(id);
        syncRegistrationSets(id);

        ActivityDetailDTO detail = toDetailDTO(activity);
        long ttl = expireSeconds != null && expireSeconds > 0 ? expireSeconds : logicalExpireSeconds;
        refreshDetailCache(activity, detail, ttl);
        log.info("Warmed up activityId={}, title={}, stock={}, hotFlag={}",
                id, activity.getTitle(), activity.getRemainingStock(), activity.getHotFlag());
    }

    @Override
    public void warmUpAllPublished() {
        List<Activity> published = lambdaQuery()
                .eq(Activity::getStatus, "PUBLISHED")
                .list();
        for (Activity activity : published) {
            saveActivity2Redis(activity.getId(), logicalExpireSeconds);
        }
        log.info("Startup warmup completed for {} published activities/resources.", published.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result createActivity(ActivityFormDTO form) {
        Activity activity = new Activity()
                .setTitle(form.getTitle().trim())
                .setDescription(form.getDescription())
                .setItemType(StrUtil.isNotBlank(form.getItemType()) ? form.getItemType().toUpperCase() : "ACTIVITY")
                .setLocation(form.getLocation().trim())
                .setTotalStock(form.getTotalStock())
                .setRemainingStock(form.getTotalStock())
                .setWaitlistEnabled(form.getWaitlistEnabled() != null ? form.getWaitlistEnabled() : 1)
                .setWaitlistCapacity(form.getWaitlistCapacity() != null ? form.getWaitlistCapacity() : 200)
                .setAllowedRole(StrUtil.isNotBlank(form.getAllowedRole()) ? form.getAllowedRole().toUpperCase() : "ALL")
                .setAllowedCollege(StrUtil.isNotBlank(form.getAllowedCollege()) ? form.getAllowedCollege().toUpperCase() : "ALL")
                .setHotFlag(form.getHotFlag() != null ? form.getHotFlag() : 0)
                .setStatus(StrUtil.isNotBlank(form.getStatus()) ? form.getStatus().toUpperCase() : "PUBLISHED")
                .setEnrollStartTime(form.getEnrollStartTime())
                .setEnrollEndTime(form.getEnrollEndTime())
                .setEventStartTime(form.getEventStartTime())
                .setEventEndTime(form.getEventEndTime())
                .setVersion(0)
                .setCreatedBy(UserHolder.getUser().getId());

        save(activity);
        saveActivity2Redis(activity.getId(), logicalExpireSeconds);
        return Result.ok(toDetailDTO(activity));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result updateActivity(Long id, ActivityFormDTO form) {
        Activity activity = getById(id);
        if (activity == null) {
            return Result.fail("活动或资源不存在");
        }

        activity.setTitle(form.getTitle().trim())
                .setDescription(form.getDescription())
                .setLocation(form.getLocation().trim())
                .setWaitlistEnabled(form.getWaitlistEnabled())
                .setWaitlistCapacity(form.getWaitlistCapacity())
                .setAllowedRole(StrUtil.isNotBlank(form.getAllowedRole()) ? form.getAllowedRole().toUpperCase() : activity.getAllowedRole())
                .setAllowedCollege(StrUtil.isNotBlank(form.getAllowedCollege()) ? form.getAllowedCollege().toUpperCase() : activity.getAllowedCollege())
                .setHotFlag(form.getHotFlag())
                .setStatus(StrUtil.isNotBlank(form.getStatus()) ? form.getStatus().toUpperCase() : activity.getStatus())
                .setEnrollStartTime(form.getEnrollStartTime())
                .setEnrollEndTime(form.getEnrollEndTime())
                .setEventStartTime(form.getEventStartTime())
                .setEventEndTime(form.getEventEndTime());

        updateById(activity);
        syncRuleHash(activity);
        ActivityDetailDTO detail = toDetailDTO(activity);
        refreshDetailCache(activity, detail, logicalExpireSeconds);
        return Result.ok(detail);
    }

    @Override
    public Result addBlacklist(Long activityId, BlacklistFormDTO form) {
        ActivityBlacklist entry = new ActivityBlacklist()
                .setActivityId(activityId)
                .setUserId(form.getUserId())
                .setReason(form.getReason());
        try {
            blacklistMapper.insert(entry);
        } catch (DuplicateKeyException ignored) {
        }
        String redisKey = activityId == 0L
                ? RedisConstants.GLOBAL_BLACKLIST_KEY
                : RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId;
        stringRedisTemplate.opsForSet().add(redisKey, String.valueOf(form.getUserId()));
        return Result.ok();
    }

    @Override
    public Result removeBlacklist(Long activityId, Long userId) {
        blacklistMapper.delete(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ActivityBlacklist>()
                        .eq(ActivityBlacklist::getActivityId, activityId)
                        .eq(ActivityBlacklist::getUserId, userId)
        );
        String redisKey = activityId == 0L
                ? RedisConstants.GLOBAL_BLACKLIST_KEY
                : RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId;
        stringRedisTemplate.opsForSet().remove(redisKey, String.valueOf(userId));
        return Result.ok();
    }

    private ActivityDetailDTO loadDetailFromDb(Long id) {
        Activity activity = getById(id);
        return activity != null ? toDetailDTO(activity) : null;
    }

    private void syncRuleHash(Activity activity) {
        String ruleKey = RedisConstants.ACTIVITY_RULE_KEY + activity.getId();
        Map<String, String> ruleMap = new HashMap<>();
        ruleMap.put("status", activity.getStatus());
        ruleMap.put("startMs", String.valueOf(toEpochMillis(activity.getEnrollStartTime())));
        ruleMap.put("endMs", String.valueOf(toEpochMillis(activity.getEnrollEndTime())));
        ruleMap.put("allowedRole", activity.getAllowedRole() != null ? activity.getAllowedRole() : "ALL");
        ruleMap.put("allowedCollege", activity.getAllowedCollege() != null ? activity.getAllowedCollege() : "ALL");
        ruleMap.put("waitlistEnabled", String.valueOf(activity.getWaitlistEnabled() != null ? activity.getWaitlistEnabled() : 0));
        ruleMap.put("waitlistCapacity", String.valueOf(activity.getWaitlistCapacity() != null ? activity.getWaitlistCapacity() : 0));
        stringRedisTemplate.opsForHash().putAll(ruleKey, ruleMap);
    }

    private void refreshDetailCache(Activity activity, ActivityDetailDTO detail, long logicalSeconds) {
        String hotKey = RedisConstants.CACHE_HOT_ACTIVITY_KEY + activity.getId();
        if (Integer.valueOf(1).equals(activity.getHotFlag())) {
            cacheClient.setWithLogicalExpire(hotKey, detail, logicalSeconds, TimeUnit.SECONDS);
        } else {
            stringRedisTemplate.delete(hotKey);
        }
        cacheClient.setWithRandomTtl(
                RedisConstants.CACHE_ACTIVITY_KEY + activity.getId(),
                detail,
                normalTtlSeconds,
                ttlJitterSeconds
        );
    }

    private void syncBlacklistSets(Long activityId) {
        String actBlacklistKey = RedisConstants.ACTIVITY_BLACKLIST_KEY + activityId;
        stringRedisTemplate.delete(actBlacklistKey);
        List<ActivityBlacklist> actList = blacklistMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ActivityBlacklist>()
                        .eq(ActivityBlacklist::getActivityId, activityId)
        );
        if (!actList.isEmpty()) {
            String[] userIds = actList.stream().map(b -> String.valueOf(b.getUserId())).toArray(String[]::new);
            stringRedisTemplate.opsForSet().add(actBlacklistKey, userIds);
        }

        List<ActivityBlacklist> globalList = blacklistMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ActivityBlacklist>()
                        .eq(ActivityBlacklist::getActivityId, 0L)
        );
        if (!globalList.isEmpty()) {
            String[] globalIds = globalList.stream().map(b -> String.valueOf(b.getUserId())).toArray(String[]::new);
            stringRedisTemplate.opsForSet().add(RedisConstants.GLOBAL_BLACKLIST_KEY, globalIds);
        }
    }

    private void syncRegistrationSets(Long activityId) {
        String enrolledKey = RedisConstants.ACTIVITY_ENROLLED_KEY + activityId;
        String waitlistKey = RedisConstants.ACTIVITY_WAITLIST_KEY + activityId;

        List<Registration> activeList = registrationMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Registration>()
                        .eq(Registration::getActivityId, activityId)
                        .eq(Registration::getActiveFlag, 1)
                        .orderByAsc(Registration::getWaitlistJoinedAt, Registration::getCreatedAt)
        );
        if (activeList.isEmpty()) {
            return;
        }
        for (Registration reg : activeList) {
            String uid = String.valueOf(reg.getUserId());
            if ("ENROLLED".equals(reg.getStatus())) {
                stringRedisTemplate.opsForSet().add(enrolledKey, uid);
            } else if ("WAITLISTED".equals(reg.getStatus())) {
                long score = reg.getWaitlistJoinedAt() != null
                        ? toEpochMillis(reg.getWaitlistJoinedAt()) * 1000L
                        : System.currentTimeMillis();
                stringRedisTemplate.opsForZSet().addIfAbsent(waitlistKey, uid, score);
            }
        }
    }

    private ActivityDetailDTO toDetailDTO(Activity activity) {
        ActivityDetailDTO dto = BeanUtil.copyProperties(activity, ActivityDetailDTO.class);
        dto.setWaitlistCount(0L);
        return dto;
    }

    private long toEpochMillis(LocalDateTime time) {
        return time != null ? time.atZone(DEFAULT_ZONE).toInstant().toEpochMilli() : 0L;
    }
}
