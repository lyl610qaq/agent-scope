package com.example.demoscope.domain.user;

import java.time.Duration;
import java.util.Objects;

public record LoginResult(
        SessionToken token,
        Duration ttl,
        UserAccount user) {

    public LoginResult {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(ttl, "ttl");
        Objects.requireNonNull(user, "user");
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }
}
