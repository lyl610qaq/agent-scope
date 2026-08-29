package com.example.demoscope.domain.evidence;

import java.util.List;
import java.util.Objects;

public record EvidenceAnalysisCommand(
        String userId,
        String conversationId,
        String businessType,
        String businessId,
        int agentRound,
        String queryText,
        List<RawEvidence> rawEvidence,
        EvidenceAnalysisEventSink eventSink) {

    public EvidenceAnalysisCommand {
        businessType = requireText(businessType, "businessType");
        if (agentRound < 0) {
            throw new IllegalArgumentException(
                    "agentRound must not be negative");
        }
        queryText = requireText(queryText, "queryText");
        rawEvidence = List.copyOf(
                Objects.requireNonNull(rawEvidence, "rawEvidence"));
        eventSink = Objects.requireNonNull(eventSink, "eventSink");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.strip();
    }
}
