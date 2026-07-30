package com.example.demoscope.biz.interview;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.constant.auth.AuthConstants;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.springframework.util.StringUtils;

public final class DefaultInterviewUserProvider implements InterviewUserProvider {

    public static final String SESSION_HEADER = "X-Interview-Session-Id";

    private final CurrentUserProvider delegate;
    private final String anonymousUserId;
    private final String tokenHeaderName;

    public DefaultInterviewUserProvider(
            CurrentUserProvider delegate,
            String anonymousUserId) {
        this(
                delegate,
                anonymousUserId,
                AuthConstants.DEFAULT_TOKEN_HEADER);
    }

    public DefaultInterviewUserProvider(
            CurrentUserProvider delegate,
            String anonymousUserId,
            String tokenHeaderName) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.anonymousUserId = requireText(anonymousUserId, "anonymousUserId");
        this.tokenHeaderName = requireText(tokenHeaderName, "tokenHeaderName");
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        Objects.requireNonNull(request, "request");
        if (StringUtils.hasText(request.getHeader(tokenHeaderName))) {
            return delegate.requireUserId(request);
        }
        return anonymousUserId(request.getHeader(SESSION_HEADER));
    }

    @Override
    public String requireUserId(
            String rawToken,
            String anonymousSessionId) {
        if (StringUtils.hasText(rawToken)) {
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
