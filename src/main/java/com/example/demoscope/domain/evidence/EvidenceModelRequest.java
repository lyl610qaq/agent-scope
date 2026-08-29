package com.example.demoscope.domain.evidence;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EvidenceModelRequest(
        UUID batchId,
        String systemPrompt,
        String userPrompt,
        List<EvidenceItem> evidence) {

    public EvidenceModelRequest {
        batchId = Objects.requireNonNull(batchId, "batchId");
        systemPrompt = requireText(systemPrompt, "systemPrompt");
        userPrompt = requireText(userPrompt, "userPrompt");
        evidence = List.copyOf(
                Objects.requireNonNull(evidence, "evidence"));
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
