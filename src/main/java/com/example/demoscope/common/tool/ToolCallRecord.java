package com.example.demoscope.common.tool;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ToolCallRecord(
        UUID id,
        String toolName,
        String businessType,
        String userId,
        String conversationId,
        String businessId,
        String rawArgumentsJson,
        String rawResultJson,
        ToolCallStatus status,
        String errorMessage,
        long durationMs,
        Instant createdAt) {

    public ToolCallRecord {
        id = Objects.requireNonNull(id, "id");
        toolName = requireNonBlank(toolName, "toolName");
        businessType = requireNonBlank(businessType, "businessType");
        rawArgumentsJson = Objects.requireNonNull(rawArgumentsJson, "rawArgumentsJson");
        rawResultJson = Objects.requireNonNull(rawResultJson, "rawResultJson");
        status = Objects.requireNonNull(status, "status");
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
    }

    private static String requireNonBlank(String value, String name) {
        String nonNullValue = Objects.requireNonNull(value, name);
        if (nonNullValue.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return nonNullValue;
    }
}
