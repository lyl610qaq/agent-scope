package com.example.demoscope.domain.memory;

import java.time.Instant;
import java.util.UUID;

public record MemoryTurn(
        String requestId,
        String userMessage,
        String assistantMessage,
        Instant createdAt) {

    public MemoryTurn(
            String userMessage,
            String assistantMessage,
            Instant createdAt) {
        this(
                UUID.randomUUID().toString(),
                userMessage,
                assistantMessage,
                createdAt);
    }
}
