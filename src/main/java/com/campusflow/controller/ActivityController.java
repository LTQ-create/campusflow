package com.campusflow.controller;

import com.campusflow.dto.ActivityFormDTO;
import com.campusflow.dto.BlacklistFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.service.IActivityService;
import com.campusflow.service.IReconciliationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 校园活动与资源查询及管理接口（黑马点评 ShopController 规范）
 */
@Tag(name = "活动与校园资源")
@RestController
public class ActivityController {

    @Resource
    private IActivityService activityService;

    @Resource
    private IReconciliationService reconciliationService;

    @Operation(summary = "分页查询活动与校园资源")
    @GetMapping("/activity/list")
    public Result queryActivityList(
            @RequestParam(value = "current", defaultValue = "1") Integer current,
            @RequestParam(value = "size", defaultValue = "10") Integer size,
            @RequestParam(value = "itemType", required = false) String itemType,
            @RequestParam(value = "status", required = false) String status) {
        return activityService.queryActivityList(current, size, itemType, status);
    }

    @Operation(summary = "根据 ID 查询活动详情（热点逻辑过期 / 普通防穿透缓存）")
    @GetMapping("/activity/{id}")
    public Result queryActivityById(@PathVariable("id") Long id) {
        return activityService.queryById(id);
    }

    @Operation(summary = "管理员新增活动或校园资源")
    @PostMapping("/admin/activity")
    public Result createActivity(@Valid @RequestBody ActivityFormDTO form) {
        return activityService.createActivity(form);
    }

    @Operation(summary = "管理员更新活动配置并刷新缓存")
    @PutMapping("/admin/activity/{id}")
    public Result updateActivity(
            @PathVariable("id") Long id,
            @Valid @RequestBody ActivityFormDTO form) {
        return activityService.updateActivity(id, form);
    }

    @Operation(summary = "管理员预热活动规则、库存与详情缓存")
    @PostMapping("/admin/activity/{id}/warmup")
    public Result warmUpActivity(@PathVariable("id") Long id) {
        activityService.saveActivity2Redis(id, null);
        return Result.ok("活动预热完成");
    }

    @Operation(summary = "添加活动黑名单或全局黑名单(activityId=0)")
    @PostMapping("/admin/activity/{id}/blacklist")
    public Result addBlacklist(
            @PathVariable("id") Long id,
            @Valid @RequestBody BlacklistFormDTO form) {
        return activityService.addBlacklist(id, form);
    }

    @Operation(summary = "移出活动黑名单或全局黑名单(activityId=0)")
    @DeleteMapping("/admin/activity/{id}/blacklist/{userId}")
    public Result removeBlacklist(
            @PathVariable("id") Long id,
            @PathVariable("userId") Long userId) {
        return activityService.removeBlacklist(id, userId);
    }

    @Operation(summary = "核验 Redis 与 MySQL 数据一致性")
    @PostMapping("/admin/activity/{id}/reconcile")
    public Result reconcile(@PathVariable("id") Long id) {
        return reconciliationService.checkConsistency(id);
    }
}
