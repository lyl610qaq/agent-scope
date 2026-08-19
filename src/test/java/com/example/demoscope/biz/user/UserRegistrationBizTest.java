package com.example.demoscope.biz.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class UserRegistrationBizTest {

    private static final Instant NOW = Instant.parse("2026-08-19T01:00:00Z");
    private static final UUID USER_ID =
            UUID.fromString("56ac759b-b965-432f-852a-1cf21557c00c");

    private UserAccountRepository repository;
    private PasswordHasher passwordHasher;
    private UserSecurityEventRecorder recorder;
    private UserRegistrationBiz biz;

    @BeforeEach
    void setUp() {
        repository = mock(UserAccountRepository.class);
        passwordHasher = mock(PasswordHasher.class);
        recorder = mock(UserSecurityEventRecorder.class);
        biz = new UserRegistrationBiz(
                new UserInputNormalizer(),
                repository,
                passwordHasher,
                recorder,
                () -> USER_ID,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void normalizesHashesAndInsertsActiveUser() {
        when(passwordHasher.hash("secret123")).thenReturn("{bcrypt}hash");
        when(repository.insert(any(UserAccount.class)))
                .thenAnswer(invocation -> Optional.of(invocation.getArgument(0)));

        UserAccount result = biz.register(
                " ZhangSan ",
                " 13800138000 ",
                "secret123",
                " 张三 ");

        ArgumentCaptor<UserAccount> inserted =
                ArgumentCaptor.forClass(UserAccount.class);
        verify(repository).insert(inserted.capture());
        assertEquals("zhangsan", inserted.getValue().username());
        assertEquals("13800138000", inserted.getValue().phone());
        assertEquals("{bcrypt}hash", inserted.getValue().passwordHash());
        assertEquals("张三", inserted.getValue().nickname());
        assertEquals(UserStatus.ACTIVE, inserted.getValue().status());
        assertEquals(NOW, inserted.getValue().createdAt());
        assertEquals(USER_ID, result.id());
        verify(recorder).record("REGISTER", "SUCCESS", USER_ID.toString(), null);
    }

    @Test
    void rejectsExistingUsernameBeforeHashing() {
        when(repository.existsByUsername("zhangsan")).thenReturn(true);

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.register(
                        "ZhangSan", "13800138000", "secret123", null));

        assertEquals(UserAuthErrorCode.USER_USERNAME_CONFLICT, exception.code());
        verify(passwordHasher, never()).hash(any());
        verify(recorder).record(
                "REGISTER",
                "FAILED",
                null,
                UserAuthErrorCode.USER_USERNAME_CONFLICT);
    }

    @Test
    void rejectsExistingPhoneBeforeHashing() {
        when(repository.existsByPhone("13800138000")).thenReturn(true);

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.register(
                        "zhangsan", "13800138000", "secret123", null));

        assertEquals(UserAuthErrorCode.USER_PHONE_CONFLICT, exception.code());
        verify(passwordHasher, never()).hash(any());
    }

    @Test
    void mapsConcurrentInsertConflictAfterSecondLookup() {
        when(repository.existsByUsername("zhangsan")).thenReturn(false, true);
        when(passwordHasher.hash("secret123")).thenReturn("{bcrypt}hash");
        when(repository.insert(any(UserAccount.class))).thenReturn(Optional.empty());

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.register(
                        "zhangsan", "13800138000", "secret123", null));

        assertEquals(UserAuthErrorCode.USER_USERNAME_CONFLICT, exception.code());
        verify(recorder).record(
                "REGISTER",
                "FAILED",
                null,
                UserAuthErrorCode.USER_USERNAME_CONFLICT);
    }
}
