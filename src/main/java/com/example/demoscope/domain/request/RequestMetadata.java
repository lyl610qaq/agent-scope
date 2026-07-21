package com.example.demoscope.domain.request;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RequestMetadata(String requestId, Instant requestAt) {

    public RequestMetadata {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        requestId = requestId.trim();
        Objects.requireNonNull(requestAt, "requestAt");
    }

    public static RequestMetadata create(Clock clock) {
        return new RequestMetadata(
                UUID.randomUUID().toString(),
                Objects.requireNonNull(clock, "clock").instant());
    }
}
