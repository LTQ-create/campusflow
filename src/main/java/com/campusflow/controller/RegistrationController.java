package com.campusflow.controller;

import com.campusflow.dto.Result;
import com.campusflow.service.IRegistrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

/**
 * 限额报名、有序候补与取消递补接口（黑马点评 VoucherOrderController 规范）
 */
@Tag(name = "报名与候补队列")
@RestController
@RequestMapping("/registration")
public class RegistrationController {

    @Resource
    private IRegistrationService registrationService;

    @Operation(summary = "高并发限额报名（Lua 原子校验与扣库存）")
    @PostMapping("/enroll/{id}")
    public Result enroll(@PathVariable("id") Long activityId) {
        return registrationService.enroll(activityId);
    }

    @Operation(summary = "名额抢光后加入 FIFO 候补队列")
    @PostMapping("/waitlist/{id}")
    public Result joinWaitlist(@PathVariable("id") Long activityId) {
        return registrationService.joinWaitlist(activityId);
    }

    @Operation(summary = "主动退出候补队列")
    @DeleteMapping("/waitlist/{id}")
    public Result leaveWaitlist(@PathVariable("id") Long activityId) {
        return registrationService.leaveWaitlist(activityId);
    }

    @Operation(summary = "取消报名（有候补触发异步递补，无候补回滚库存）")
    @PostMapping("/cancel/{id}")
    public Result cancelEnrollment(@PathVariable("id") Long activityId) {
        return registrationService.cancelEnrollment(activityId);
    }

    @Operation(summary = "查询当前用户在候补队列中的实时名次")
    @GetMapping("/waitlist/{id}/position")
    public Result waitlistPosition(@PathVariable("id") Long activityId) {
        return registrationService.queryWaitlistPosition(activityId);
    }

    @Operation(summary = "查询我的报名与候补记录")
    @GetMapping("/my")
    public Result myRegistrations() {
        return registrationService.queryMyRegistrations();
    }

    @Operation(summary = "查询报名记录状态流转审计日志")
    @GetMapping("/{registrationId}/logs")
    public Result stateLogs(@PathVariable("registrationId") Long registrationId) {
        return registrationService.queryStateLogs(registrationId);
    }
}
