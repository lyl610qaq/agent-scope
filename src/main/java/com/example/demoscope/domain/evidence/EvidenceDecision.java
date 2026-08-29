package com.example.demoscope.domain.evidence;

import java.util.Objects;

public record EvidenceDecision(
        EvidenceItem evidence,
        Double relevanceScore,
        boolean selected,
        String reason) {

    public EvidenceDecision {
        evidence = Objects.requireNonNull(evidence, "evidence");
        if (relevanceScore != null && (!Double.isFinite(relevanceScore)
                || relevanceScore < 0.0
                || relevanceScore > 1.0)) {
            throw new IllegalArgumentException(
                    "relevanceScore must be between 0 and 1");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        reason = reason.strip();
    }
}
