package com.example.demoscope.biz.interview;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.springframework.util.StringUtils;

public final class DefaultInterviewUserProvider implements InterviewUserProvider {

    public static final String SESSION_HEADER = "X-Interview-Session-Id";

    private final CurrentUserProvider delegate;
    private final String anonymousUserId;
    private final boolean authEnabled;

    public DefaultInterviewUserProvider(
            CurrentUserProvider delegate,
            String anonymousUserId,
            boolean authEnabled) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.anonymousUserId = requireText(anonymousUserId, "anonymousUserId");
        this.authEnabled = authEnabled;
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        Objects.requireNonNull(request, "request");
        if (authEnabled) {
            return delegate.requireUserId(request);
        }
        return anonymousUserId(request.getHeader(SESSION_HEADER));
    }

    @Override
    public String requireUserId(
            String rawToken,
            String anonymousSessionId) {
        if (authEnabled) {
            return delegate.requireUserId(rawToken);
        }
        return anonymousUserId(anonymousSessionId);
    }

    private String anonymousUserId(String anonymousSessionId) {
        if (!StringUtils.hasText(anonymousSessionId)) {
            return anonymousUserId;
        }
        return anonymousUserId
                + ":"
                + anonymousSessionId.trim()
                        .replaceAll("[^A-Za-z0-9._:-]", "-");
    }

    private static String requireText(String value, String name) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
