package com.campusflow.utils;

import cn.hutool.core.util.RandomUtil;
import cn.hutool.crypto.digest.DigestUtil;

/**
 * 密码加盐 SHA-256 工具类（黑马点评 PasswordEncoder 同款命名，兼容 sql/seed.sql）
 * 存储格式: <32位hex盐>:<sha256(salt + ":" + rawPassword)>
 */
public final class PasswordEncoder {

    private PasswordEncoder() {
    }

    public static String encode(String password) {
        String salt = RandomUtil.randomString("0123456789abcdef", 32);
        return encode(password, salt);
    }

    private static String encode(String password, String salt) {
        return salt + ":" + DigestUtil.sha256Hex(salt + ":" + password);
    }

    public static boolean matches(String encodedPassword, String rawPassword) {
        if (encodedPassword == null || rawPassword == null) {
            return false;
        }
        if (!encodedPassword.contains(":")) {
            return false;
        }
        String[] parts = encodedPassword.split(":", 2);
        String salt = parts[0];
        return encodedPassword.equals(encode(rawPassword, salt));
    }
}
