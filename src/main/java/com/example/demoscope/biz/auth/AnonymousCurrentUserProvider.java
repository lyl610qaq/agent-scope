package com.example.demoscope.biz.auth;

import jakarta.servlet.http.HttpServletRequest;

public final class AnonymousCurrentUserProvider implements CurrentUserProvider {

    private final String userId;

    public AnonymousCurrentUserProvider(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException(
                    "anonymous userId must not be blank");
        }
        this.userId = userId.trim();
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        return userId;
    }

    @Override
    public String requireUserId(String rawToken) {
        return userId;
    }
}
