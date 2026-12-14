package com.campusflow.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.campusflow.dto.LoginFormDTO;
import com.campusflow.dto.RegisterFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.dto.UserDTO;
import com.campusflow.entity.User;
import com.campusflow.mapper.UserMapper;
import com.campusflow.service.IUserService;
import com.campusflow.utils.PasswordEncoder;
import com.campusflow.utils.RedisConstants;
import com.campusflow.utils.RegexUtils;
import com.campusflow.utils.UserHolder;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 用户认证服务实现（黑马点评 Redis Hash + Token 续期模式）
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${campusflow.login.token-ttl-minutes:30}")
    private long tokenTtlMinutes;

    @Override
    public Result sendCode(String username) {
        if (RegexUtils.isUsernameInvalid(username)) {
            return Result.fail("用户名格式不正确（3-64位字母、数字或下划线）");
        }
        String code = RandomUtil.randomNumbers(6);
        stringRedisTemplate.opsForValue().set(
                RedisConstants.LOGIN_CODE_KEY + username.trim(),
                code,
                RedisConstants.LOGIN_CODE_TTL,
                TimeUnit.MINUTES
        );
        log.debug("Generated login code for username={}: {}", username, code);
        return Result.ok(code);
    }

    @Override
    public Result register(RegisterFormDTO form) {
        String username = form.getUsername().trim();
        if (RegexUtils.isUsernameInvalid(username)) {
            return Result.fail("用户名格式不正确（3-64位字母、数字或下划线）");
        }

        String role = StrUtil.isNotBlank(form.getRole()) ? form.getRole().trim().toUpperCase() : "STUDENT";
        if (!"STUDENT".equals(role) && !"TEACHER".equals(role)) {
            role = "STUDENT";
        }
        String college = StrUtil.isNotBlank(form.getCollege()) ? form.getCollege().trim().toUpperCase() : "CS";

        User user = new User()
                .setUsername(username)
                .setPasswordHash(PasswordEncoder.encode(form.getPassword()))
                .setRealName(form.getRealName().trim())
                .setRole(role)
                .setCollege(college)
                .setStatus(1);
        try {
            save(user);
        } catch (DuplicateKeyException e) {
            return Result.fail("用户名已存在");
        }

        String token = saveTokenToRedis(user);
        return Result.ok(token);
    }

    @Override
    public Result login(LoginFormDTO form) {
        String username = form.getUsername().trim();
        User user = query().eq("username", username).one();
        if (user == null) {
            return Result.fail("用户名或密码错误");
        }

        if (StrUtil.isNotBlank(form.getCode())) {
            String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + username);
            if (!form.getCode().equals(cacheCode)) {
                return Result.fail("验证码错误或已过期");
            }
            stringRedisTemplate.delete(RedisConstants.LOGIN_CODE_KEY + username);
        } else if (StrUtil.isNotBlank(form.getPassword())) {
            if (!PasswordEncoder.matches(user.getPasswordHash(), form.getPassword())) {
                return Result.fail("用户名或密码错误");
            }
        } else {
            return Result.fail("请输入密码或验证码");
        }

        if (user.getStatus() == null || user.getStatus() != 1) {
            return Result.fail("账号已被禁用");
        }

        String token = saveTokenToRedis(user);
        return Result.ok(token);
    }

    @Override
    public Result logout(String token) {
        if (StrUtil.isNotBlank(token)) {
            stringRedisTemplate.delete(RedisConstants.LOGIN_USER_KEY + token);
        }
        UserHolder.removeUser();
        return Result.ok();
    }

    @Override
    public Result me() {
        UserDTO current = UserHolder.getUser();
        if (current == null) {
            return Result.fail("未登录");
        }
        User user = getById(current.getId());
        if (user == null) {
            return Result.fail("用户不存在");
        }
        return Result.ok(BeanUtil.copyProperties(user, UserDTO.class));
    }

    private String saveTokenToRedis(User user) {
        String token = UUID.randomUUID().toString(true);
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        Map<String, Object> userMap = BeanUtil.beanToMap(
                userDTO,
                new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, fieldValue) ->
                                fieldValue == null ? null : fieldValue.toString())
        );
        String tokenKey = RedisConstants.LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        stringRedisTemplate.expire(tokenKey, tokenTtlMinutes, TimeUnit.MINUTES);
        return token;
    }
}
