package com.campusflow.controller;

import com.campusflow.dto.LoginFormDTO;
import com.campusflow.dto.RegisterFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.service.IUserService;
import com.campusflow.utils.RefreshTokenInterceptor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 用户登录与认证接口（黑马点评 UserController 规范）
 */
@Tag(name = "用户认证")
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private IUserService userService;

    @Operation(summary = "发送登录验证码")
    @PostMapping("/code")
    public Result sendCode(@RequestParam("username") String username) {
        return userService.sendCode(username);
    }

    @Operation(summary = "注册校园账号并返回 Token")
    @PostMapping("/register")
    public Result register(@Valid @RequestBody RegisterFormDTO form) {
        return userService.register(form);
    }

    @Operation(summary = "密码或验证码登录并返回 Token")
    @PostMapping("/login")
    public Result login(@Valid @RequestBody LoginFormDTO form) {
        return userService.login(form);
    }

    @Operation(summary = "退出登录并清除 Redis Token")
    @PostMapping("/logout")
    public Result logout(HttpServletRequest request) {
        String token = RefreshTokenInterceptor.extractToken(request.getHeader("authorization"));
        return userService.logout(token);
    }

    @Operation(summary = "获取当前登录用户信息")
    @GetMapping("/me")
    public Result me() {
        return userService.me();
    }
}
