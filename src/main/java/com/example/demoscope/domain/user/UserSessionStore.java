package com.example.demoscope.domain.user;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public interface UserSessionStore {

    void create(
            String userId,
            String tokenDigest,
            Instant createdAt,
            Duration ttl);

    Optional<String> findUserIdAndRefresh(
            String tokenDigest,
            Duration ttl);

    void revokeAll(String userId);
}
