package com.example.demoscope.biz.auth;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

public final class LocalCurrentUserProvider implements CurrentUserProvider {

    private final BearerTokenExtractor tokenExtractor;
    private final SessionTokenService tokenService;
    private final UserSessionStore sessionStore;
    private final Duration sessionTtl;
    private final UserSecurityEventRecorder recorder;

    public LocalCurrentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            Duration sessionTtl) {
        this(
                tokenExtractor,
                tokenService,
                sessionStore,
                sessionTtl,
                (action, result, userId, errorCode) -> { });
    }

    public LocalCurrentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            Duration sessionTtl,
            UserSecurityEventRecorder recorder) {
        this.tokenExtractor = Objects.requireNonNull(tokenExtractor, "tokenExtractor");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        if (sessionTtl == null || sessionTtl.isZero() || sessionTtl.isNegative()) {
            throw new IllegalArgumentException("sessionTtl must be positive");
        }
        this.sessionTtl = sessionTtl;
        this.recorder = Objects.requireNonNull(recorder, "recorder");
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        return authenticate(() -> tokenExtractor.extract(request));
    }

    @Override
    public String requireUserId(String rawToken) {
        return authenticate(() -> tokenExtractor.normalize(rawToken));
    }

    private String authenticate(Supplier<String> tokenSupplier) {
        try {
            String token = tokenSupplier.get();
            String digest = tokenService.digest(token);
            String userId = sessionStore.findUserIdAndRefresh(digest, sessionTtl)
                    .orElseThrow(() -> new UnauthenticatedUserException(
                            "invalid authentication token"));
            recorder.record("AUTHENTICATE", "SUCCESS", userId, null);
            return userId;
        } catch (UnauthenticatedUserException exception) {
            recorder.record(
                    "AUTHENTICATE",
                    "FAILED",
                    null,
                    UserAuthErrorCode.AUTH_INVALID_TOKEN);
            throw exception;
        } catch (AuthenticationServiceUnavailableException exception) {
            recordUnavailable();
            throw exception;
        } catch (RuntimeException exception) {
            recordUnavailable();
            throw new AuthenticationServiceUnavailableException(
                    "authentication service unavailable",
                    exception);
        }
    }

    private void recordUnavailable() {
        recorder.record(
                "AUTHENTICATE",
                "FAILED",
                null,
                UserAuthErrorCode.USER_SERVICE_UNAVAILABLE);
    }
}
