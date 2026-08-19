package com.example.demoscope.biz.user;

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
import java.util.Objects;
import java.util.Optional;

public final class UserLoginBiz {

    private final UserInputNormalizer normalizer;
    private final UserAccountRepository repository;
    private final PasswordHasher passwordHasher;
    private final SessionTokenService tokenService;
    private final UserSessionStore sessionStore;
    private final LoginFailureLimiter limiter;
    private final UserSecurityEventRecorder recorder;
    private final Clock clock;
    private final Duration sessionTtl;
    private final String dummyPasswordHash;

    public UserLoginBiz(
            UserInputNormalizer normalizer,
            UserAccountRepository repository,
            PasswordHasher passwordHasher,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            LoginFailureLimiter limiter,
            UserSecurityEventRecorder recorder,
            Clock clock,
            Duration sessionTtl,
            String dummyPasswordHash) {
        this.normalizer = Objects.requireNonNull(normalizer, "normalizer");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (sessionTtl == null || sessionTtl.isZero() || sessionTtl.isNegative()) {
            throw new IllegalArgumentException("sessionTtl must be positive");
        }
        if (dummyPasswordHash == null || dummyPasswordHash.isBlank()) {
            throw new IllegalArgumentException("dummyPasswordHash must not be blank");
        }
        this.sessionTtl = sessionTtl;
        this.dummyPasswordHash = dummyPasswordHash;
    }

    public LoginResult login(
            String account,
            String password,
            String sourceIp) {
        String userId = null;
        String normalizedAccount = null;
        String normalizedSourceIp = null;
        boolean attemptReserved = false;
        try {
            normalizedAccount = normalizer.account(account);
            String normalizedPassword = normalizer.password(password);
            normalizedSourceIp = requireSourceIp(sourceIp);
            limiter.acquire(normalizedAccount, normalizedSourceIp);
            attemptReserved = true;

            Optional<UserAccount> found =
                    repository.findByAccount(normalizedAccount);
            if (found.isEmpty()) {
                passwordHasher.matches(normalizedPassword, dummyPasswordHash);
                throw invalidCredentials();
            }

            UserAccount user = found.orElseThrow();
            userId = user.id().toString();
            boolean passwordMatches = passwordHasher.matches(
                    normalizedPassword,
                    user.passwordHash());
            if (user.status() != UserStatus.ACTIVE || !passwordMatches) {
                throw invalidCredentials();
            }

            limiter.clear(normalizedAccount, normalizedSourceIp);
            attemptReserved = false;
            SessionToken token = tokenService.generate();
            Instant createdAt = clock.instant();
            sessionStore.create(
                    userId,
                    token.digest(),
                    createdAt,
                    sessionTtl);
            recorder.record("LOGIN", "SUCCESS", userId, null);
            return new LoginResult(token, sessionTtl, user);
        } catch (UserAuthException exception) {
            if (attemptReserved
                    && exception.code()
                            != UserAuthErrorCode.AUTH_INVALID_CREDENTIALS) {
                rollbackAttempt(normalizedAccount, normalizedSourceIp, exception);
            }
            recorder.record("LOGIN", "FAILED", userId, exception.code());
            throw exception;
        } catch (RuntimeException exception) {
            if (attemptReserved) {
                rollbackAttempt(normalizedAccount, normalizedSourceIp, exception);
            }
            UserAuthException unavailable = new UserAuthException(
                    UserAuthErrorCode.USER_SERVICE_UNAVAILABLE,
                    "user service unavailable",
                    exception);
            recorder.record(
                    "LOGIN",
                    "FAILED",
                    userId,
                    unavailable.code());
            throw unavailable;
        }
    }

    private void rollbackAttempt(
            String account,
            String sourceIp,
            RuntimeException original) {
        try {
            limiter.rollback(account, sourceIp);
        } catch (RuntimeException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }

    private String requireSourceIp(String sourceIp) {
        if (sourceIp == null || sourceIp.isBlank()) {
            throw new UserAuthException(
                    UserAuthErrorCode.USER_INVALID_REQUEST,
                    "source IP is required");
        }
        return sourceIp.trim();
    }

    private UserAuthException invalidCredentials() {
        return new UserAuthException(
                UserAuthErrorCode.AUTH_INVALID_CREDENTIALS,
                "invalid account or password");
    }
}
