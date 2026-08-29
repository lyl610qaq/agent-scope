package com.example.demoscope.domain.evidence;

import java.time.Instant;
import java.util.Objects;

public record EvidenceAnalysisRecord(
        String requestId,
        Instant createdAt,
        EvidenceAnalysisCommand command,
        EvidenceAnalysisResult result) {

    public EvidenceAnalysisRecord {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException(
                    "requestId must not be blank");
        }
        requestId = requestId.strip();
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        command = Objects.requireNonNull(command, "command");
        result = Objects.requireNonNull(result, "result");
    }
}
