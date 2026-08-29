package com.example.demoscope.domain.evidence;

import java.util.Map;
import java.util.Objects;

public record RawEvidence(
        EvidenceSourceType sourceType,
        String sourceRef,
        String sourceTitle,
        String rawContent,
        Map<String, Object> metadata,
        Integer retrievalRank,
        Double retrievalScore) {

    public RawEvidence {
        sourceType = Objects.requireNonNull(sourceType, "sourceType");
        rawContent = rawContent == null ? "" : rawContent;
        metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata"));
        if (retrievalRank != null && retrievalRank < 1) {
            throw new IllegalArgumentException(
                    "retrievalRank must be positive");
        }
        requireScore(retrievalScore, "retrievalScore");
    }

    private static void requireScore(Double score, String name) {
        if (score != null && (!Double.isFinite(score)
                || score < 0.0
                || score > 1.0)) {
            throw new IllegalArgumentException(
                    name + " must be between 0 and 1");
        }
    }
}
