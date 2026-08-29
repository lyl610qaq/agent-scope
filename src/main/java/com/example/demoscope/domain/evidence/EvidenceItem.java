package com.example.demoscope.domain.evidence;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record EvidenceItem(
        UUID id,
        EvidenceSourceType sourceType,
        String sourceRef,
        String sourceTitle,
        String rawContent,
        Map<String, Object> metadata,
        String contentHash,
        Integer retrievalRank,
        Double retrievalScore) {

    public EvidenceItem {
        id = Objects.requireNonNull(id, "id");
        sourceType = Objects.requireNonNull(sourceType, "sourceType");
        rawContent = Objects.requireNonNull(rawContent, "rawContent");
        metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata"));
        if (contentHash == null
                || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(
                    "contentHash must be lowercase SHA-256");
        }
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
