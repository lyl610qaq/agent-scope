package com.example.demoscope.domain.evidence;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EvidenceKeyFact(
        String statement,
        List<UUID> evidenceIds,
        double confidence) {

    public EvidenceKeyFact {
        statement = requireText(statement, "statement");
        evidenceIds = List.copyOf(
                Objects.requireNonNull(evidenceIds, "evidenceIds"));
        if (evidenceIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "evidenceIds must not be empty");
        }
        if (!Double.isFinite(confidence)
                || confidence < 0.0
                || confidence > 1.0) {
            throw new IllegalArgumentException(
                    "confidence must be between 0 and 1");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.strip();
    }
}
