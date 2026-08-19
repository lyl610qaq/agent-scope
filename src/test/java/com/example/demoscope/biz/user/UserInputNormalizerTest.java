package com.example.demoscope.biz.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.UserAuthException;
import org.junit.jupiter.api.Test;

class UserInputNormalizerTest {

    private final UserInputNormalizer normalizer = new UserInputNormalizer();

    @Test
    void normalizesUsernamePhoneNicknameAndAccount() {
        assertEquals("zhangsan", normalizer.username(" ZhangSan "));
        assertEquals("13800138000", normalizer.phone(" 13800138000 "));
        assertEquals("张三", normalizer.nickname(" 张三 "));
        assertNull(normalizer.nickname("  "));
        assertEquals("zhangsan", normalizer.account(" ZhangSan "));
        assertEquals("13800138000", normalizer.account(" 13800138000 "));
    }

    @Test
    void rejectsInvalidChineseMainlandPhone() {
        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> normalizer.phone("12800138000"));

        assertEquals(UserAuthErrorCode.USER_INVALID_REQUEST, exception.code());
    }

    @Test
    void rejectsPhoneNumberAsUsername() {
        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> normalizer.username("13800138000"));

        assertEquals(UserAuthErrorCode.USER_INVALID_REQUEST, exception.code());
    }

    @Test
    void rejectsPasswordOutsideCharacterRange() {
        assertThrows(UserAuthException.class, () -> normalizer.password("short"));
        assertThrows(
                UserAuthException.class,
                () -> normalizer.password("a".repeat(65)));
    }

    @Test
    void rejectsPasswordOverBcryptByteLimit() {
        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> normalizer.password("密".repeat(25)));

        assertEquals(UserAuthErrorCode.USER_INVALID_REQUEST, exception.code());
    }

    @Test
    void acceptsPasswordAtBcryptByteLimit() {
        assertEquals("密".repeat(24), normalizer.password("密".repeat(24)));
    }

    @Test
    void rejectsBlankAndOversizedNames() {
        assertThrows(UserAuthException.class, () -> normalizer.username(" "));
        assertThrows(
                UserAuthException.class,
                () -> normalizer.username("a".repeat(65)));
        assertThrows(
                UserAuthException.class,
                () -> normalizer.nickname("a".repeat(65)));
    }
}
