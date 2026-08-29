package com.example.demoscope.domain.evidence;

public record EvidenceModelResponse(
        String modelName,
        String responseId,
        String content,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        String usageJson) {

    public EvidenceModelResponse {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException(
                    "modelName must not be blank");
        }
        modelName = modelName.strip();
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("content must not be blank");
        }
        requireNonNegative(promptTokens, "promptTokens");
        requireNonNegative(completionTokens, "completionTokens");
        requireNonNegative(totalTokens, "totalTokens");
    }

    private static void requireNonNegative(Integer value, String name) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException(
                    name + " must not be negative");
        }
    }
}
