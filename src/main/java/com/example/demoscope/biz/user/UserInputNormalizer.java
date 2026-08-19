package com.example.demoscope.biz.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.UserAuthException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

public final class UserInputNormalizer {

    private static final int MAX_NAME_LENGTH = 64;
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 64;
    private static final int MAX_BCRYPT_BYTES = 72;
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");

    public String username(String value) {
        String normalized = required(value, "用户名不能为空")
                .toLowerCase(Locale.ROOT);
        requireLength(normalized, MAX_NAME_LENGTH, "用户名长度不能超过 64 个字符");
        if (PHONE.matcher(normalized).matches()) {
            throw invalid("用户名不能使用手机号格式");
        }
        return normalized;
    }

    public String phone(String value) {
        String normalized = required(value, "手机号不能为空");
        if (!PHONE.matcher(normalized).matches()) {
            throw invalid("手机号格式不正确");
        }
        return normalized;
    }

    public String nickname(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        requireLength(normalized, MAX_NAME_LENGTH, "昵称长度不能超过 64 个字符");
        return normalized;
    }

    public String password(String value) {
        if (value == null) {
            throw invalid("密码不能为空");
        }
        int characters = value.codePointCount(0, value.length());
        if (characters < MIN_PASSWORD_LENGTH
                || characters > MAX_PASSWORD_LENGTH) {
            throw invalid("密码长度必须为 8 至 64 个字符");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_BYTES) {
            throw invalid("密码 UTF-8 编码不能超过 72 字节");
        }
        return value;
    }

    public String account(String value) {
        String normalized = required(value, "登录账号不能为空");
        if (PHONE.matcher(normalized).matches()) {
            return normalized;
        }
        return username(normalized);
    }

    private String required(String value, String message) {
        if (value == null || value.isBlank()) {
            throw invalid(message);
        }
        return value.trim();
    }

    private void requireLength(String value, int max, String message) {
        if (value.codePointCount(0, value.length()) > max) {
            throw invalid(message);
        }
    }

    private UserAuthException invalid(String message) {
        return new UserAuthException(
                UserAuthErrorCode.USER_INVALID_REQUEST,
                message);
    }
}
