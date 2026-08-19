package com.example.demoscope.biz.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import java.time.Duration;
import java.util.Objects;

public final class UserLogoutBiz {

    private final SessionTokenService tokenService;
    private final UserSessionStore sessionStore;
    private final UserSecurityEventRecorder recorder;
    private final Duration sessionTtl;

    public UserLogoutBiz(
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            UserSecurityEventRecorder recorder,
            Duration sessionTtl) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        if (sessionTtl == null || sessionTtl.isZero() || sessionTtl.isNegative()) {
            throw new IllegalArgumentException("sessionTtl must be positive");
        }
        this.sessionTtl = sessionTtl;
    }

    public void logout(String rawToken) {
        String userId = null;
        try {
            if (rawToken == null || rawToken.isBlank()) {
                throw invalidToken();
            }
            String digest = tokenService.digest(rawToken.trim());
            userId = sessionStore.findUserIdAndRefresh(digest, sessionTtl)
                    .orElseThrow(this::invalidToken);
            sessionStore.revokeAll(userId);
            recorder.record("LOGOUT_ALL", "SUCCESS", userId, null);
        } catch (UnauthenticatedUserException exception) {
            recorder.record(
                    "LOGOUT_ALL",
                    "FAILED",
                    userId,
                    UserAuthErrorCode.AUTH_INVALID_TOKEN);
            throw exception;
        }
    }

    private UnauthenticatedUserException invalidToken() {
        return new UnauthenticatedUserException("invalid authentication token");
    }
}
