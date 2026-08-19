package com.example.demoscope.biz.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.SessionToken;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.domain.user.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class UserLoginBizTest {

    private static final Instant NOW = Instant.parse("2026-08-19T01:00:00Z");
    private static final Duration TTL = Duration.ofDays(7);
    private static final String DUMMY_HASH = "{bcrypt}dummy";

    private UserAccountRepository repository;
    private PasswordHasher passwordHasher;
    private SessionTokenService tokenService;
    private UserSessionStore sessionStore;
    private LoginFailureLimiter limiter;
    private UserSecurityEventRecorder recorder;
    private UserLoginBiz biz;

    @BeforeEach
    void setUp() {
        repository = mock(UserAccountRepository.class);
        passwordHasher = mock(PasswordHasher.class);
        tokenService = mock(SessionTokenService.class);
        sessionStore = mock(UserSessionStore.class);
        limiter = mock(LoginFailureLimiter.class);
        recorder = mock(UserSecurityEventRecorder.class);
        biz = new UserLoginBiz(
                new UserInputNormalizer(),
                repository,
                passwordHasher,
                tokenService,
                sessionStore,
                limiter,
                recorder,
                Clock.fixed(NOW, ZoneOffset.UTC),
                TTL,
                DUMMY_HASH);
    }

    @Test
    void loginCreatesSessionAfterPasswordMatches() {
        UserAccount user = user(UserStatus.ACTIVE);
        when(repository.findByAccount("zhangsan")).thenReturn(Optional.of(user));
        when(passwordHasher.matches("secret123", user.passwordHash()))
                .thenReturn(true);
        when(tokenService.generate())
                .thenReturn(new SessionToken("raw-token", "digest-1"));

        LoginResult result = biz.login(" ZhangSan ", "secret123", "127.0.0.1");

        InOrder order = inOrder(limiter, tokenService, sessionStore);
        order.verify(limiter).acquire("zhangsan", "127.0.0.1");
        order.verify(limiter).clear("zhangsan", "127.0.0.1");
        order.verify(tokenService).generate();
        order.verify(sessionStore).create(
                user.id().toString(), "digest-1", NOW, TTL);
        assertEquals("raw-token", result.token().rawToken());
        assertEquals(TTL, result.ttl());
        verify(recorder).record(
                "LOGIN", "SUCCESS", user.id().toString(), null);
    }

    @Test
    void phoneCanBeUsedAsAccount() {
        when(repository.findByAccount("13800138000"))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(passwordHasher.matches("secret123", "{bcrypt}hash"))
                .thenReturn(true);
        when(tokenService.generate())
                .thenReturn(new SessionToken("raw-token", "digest-1"));

        biz.login(" 13800138000 ", "secret123", "127.0.0.1");

        verify(repository).findByAccount("13800138000");
    }

    @Test
    void missingUserStillChecksDummyHashAndReturnsGenericError() {
        when(repository.findByAccount("nobody")).thenReturn(Optional.empty());

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.login("nobody", "secret123", "127.0.0.1"));

        verify(passwordHasher).matches("secret123", DUMMY_HASH);
        verify(limiter).acquire("nobody", "127.0.0.1");
        assertEquals(UserAuthErrorCode.AUTH_INVALID_CREDENTIALS, exception.code());
        assertEquals("invalid account or password", exception.getMessage());
    }

    @Test
    void disabledUserStillChecksPasswordAndReturnsGenericError() {
        UserAccount disabled = user(UserStatus.DISABLED);
        when(repository.findByAccount("zhangsan")).thenReturn(Optional.of(disabled));

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.login("zhangsan", "secret123", "127.0.0.1"));

        verify(passwordHasher).matches("secret123", disabled.passwordHash());
        verify(limiter).acquire("zhangsan", "127.0.0.1");
        assertEquals(UserAuthErrorCode.AUTH_INVALID_CREDENTIALS, exception.code());
    }

    @Test
    void rateLimitIsCheckedBeforeDatabaseLookup() {
        UserAuthException limited = new UserAuthException(
                UserAuthErrorCode.AUTH_LOGIN_RATE_LIMITED,
                "too many login attempts");
        org.mockito.Mockito.doThrow(limited)
                .when(limiter).acquire("zhangsan", "127.0.0.1");

        assertThrows(
                UserAuthException.class,
                () -> biz.login("zhangsan", "secret123", "127.0.0.1"));

        verifyNoInteractions(repository);
        verify(tokenService, never()).generate();
    }

    @Test
    void failureCounterMustClearBeforeSessionIsCreated() {
        UserAccount user = user(UserStatus.ACTIVE);
        when(repository.findByAccount("zhangsan")).thenReturn(Optional.of(user));
        when(passwordHasher.matches("secret123", user.passwordHash()))
                .thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("redis down"))
                .when(limiter).clear("zhangsan", "127.0.0.1");

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.login("zhangsan", "secret123", "127.0.0.1"));

        assertEquals(UserAuthErrorCode.USER_SERVICE_UNAVAILABLE, exception.code());
        verify(tokenService, never()).generate();
        verifyNoInteractions(sessionStore);
        verify(limiter).rollback("zhangsan", "127.0.0.1");
    }

    @Test
    void databaseFailureRollsBackReservedAttempt() {
        when(repository.findByAccount("zhangsan"))
                .thenThrow(new UserAuthException(
                        UserAuthErrorCode.USER_SERVICE_UNAVAILABLE,
                        "user service unavailable"));

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> biz.login("zhangsan", "secret123", "127.0.0.1"));

        assertEquals(UserAuthErrorCode.USER_SERVICE_UNAVAILABLE, exception.code());
        verify(limiter).rollback("zhangsan", "127.0.0.1");
        verify(tokenService, never()).generate();
    }

    private UserAccount user(UserStatus status) {
        return new UserAccount(
                UUID.fromString("56ac759b-b965-432f-852a-1cf21557c00c"),
                "zhangsan",
                "13800138000",
                "{bcrypt}hash",
                "张三",
                status,
                NOW.minusSeconds(60),
                NOW.minusSeconds(60));
    }
}
