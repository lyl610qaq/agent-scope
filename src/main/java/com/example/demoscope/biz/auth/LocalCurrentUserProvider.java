package com.example.demoscope.biz.auth;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSessionStore;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Objects;

public final class LocalCurrentUserProvider implements CurrentUserProvider {

    private final BearerTokenExtractor tokenExtractor;
    private final SessionTokenService tokenService;
    private final UserSessionStore sessionStore;
    private final Duration sessionTtl;

    public LocalCurrentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            Duration sessionTtl) {
        this.tokenExtractor = Objects.requireNonNull(tokenExtractor, "tokenExtractor");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        if (sessionTtl == null || sessionTtl.isZero() || sessionTtl.isNegative()) {
            throw new IllegalArgumentException("sessionTtl must be positive");
        }
        this.sessionTtl = sessionTtl;
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        return requireNormalizedToken(tokenExtractor.extract(request));
    }

    @Override
    public String requireUserId(String rawToken) {
        return requireNormalizedToken(tokenExtractor.normalize(rawToken));
    }

    private String requireNormalizedToken(String token) {
        try {
            String digest = tokenService.digest(token);
            return sessionStore.findUserIdAndRefresh(digest, sessionTtl)
                    .orElseThrow(() -> new UnauthenticatedUserException(
                            "invalid authentication token"));
        } catch (UnauthenticatedUserException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new AuthenticationServiceUnavailableException(
                    "authentication service unavailable",
                    exception);
        }
    }
}
