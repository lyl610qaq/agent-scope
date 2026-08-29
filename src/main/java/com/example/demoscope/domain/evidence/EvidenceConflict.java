package com.example.demoscope.domain.evidence;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EvidenceConflict(
        String topic,
        List<UUID> evidenceIds,
        String resolution,
        String reason) {

    public EvidenceConflict {
        topic = requireText(topic, "topic");
        evidenceIds = List.copyOf(
                Objects.requireNonNull(evidenceIds, "evidenceIds"));
        if (evidenceIds.size() < 2) {
            throw new IllegalArgumentException(
                    "evidenceIds must contain at least two entries");
        }
        resolution = resolution == null ? "" : resolution.strip();
        reason = requireText(reason, "reason");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.strip();
    }
}
