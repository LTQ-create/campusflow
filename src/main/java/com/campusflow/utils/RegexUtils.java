package com.campusflow.utils;

import cn.hutool.core.util.StrUtil;

/**
 * 格式校验工具类（黑马点评 RegexUtils 规范）
 */
public final class RegexUtils {

    private static final String USERNAME_REGEX = "^[a-zA-Z0-9_]{3,64}$";
    private static final String CODE_REGEX = "^\\d{6}$";

    private RegexUtils() {
    }

    public static boolean isUsernameInvalid(String username) {
        return StrUtil.isBlank(username) || !username.matches(USERNAME_REGEX);
    }

    public static boolean isCodeInvalid(String code) {
        return StrUtil.isBlank(code) || !code.matches(CODE_REGEX);
    }
}
