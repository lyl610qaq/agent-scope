package com.example.demoscope.domain.evidence;

public record EvidenceAnalysisSettings(
        boolean enabled,
        int maxInputItems,
        int maxItemCharacters,
        int maxSelectedItems,
        double minRelevanceScore) {

    public EvidenceAnalysisSettings {
        if (maxInputItems < 1) {
            throw new IllegalArgumentException(
                    "maxInputItems must be positive");
        }
        if (maxItemCharacters < 1) {
            throw new IllegalArgumentException(
                    "maxItemCharacters must be positive");
        }
        if (maxSelectedItems < 1) {
            throw new IllegalArgumentException(
                    "maxSelectedItems must be positive");
        }
        if (maxSelectedItems > maxInputItems) {
            throw new IllegalArgumentException(
                    "maxSelectedItems must not exceed maxInputItems");
        }
        if (!Double.isFinite(minRelevanceScore)
                || minRelevanceScore < 0.0
                || minRelevanceScore > 1.0) {
            throw new IllegalArgumentException(
                    "minRelevanceScore must be between 0 and 1");
        }
    }
}
