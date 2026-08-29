package com.example.demoscope.domain.evidence;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EvidenceAnalysisResult(
        UUID batchId,
        EvidenceAnalysisStatus status,
        String summary,
        List<EvidenceKeyFact> keyFacts,
        List<EvidenceConflict> conflicts,
        List<String> gaps,
        List<EvidenceDecision> decisions,
        String modelName,
        long durationMs,
        EvidenceAnalysisFailureCode failureCode,
        String errorMessage) {

    public EvidenceAnalysisResult {
        batchId = Objects.requireNonNull(batchId, "batchId");
        status = Objects.requireNonNull(status, "status");
        summary = summary == null ? "" : summary.strip();
        keyFacts = List.copyOf(
                Objects.requireNonNull(keyFacts, "keyFacts"));
        conflicts = List.copyOf(
                Objects.requireNonNull(conflicts, "conflicts"));
        gaps = List.copyOf(Objects.requireNonNull(gaps, "gaps"));
        decisions = List.copyOf(
                Objects.requireNonNull(decisions, "decisions"));
        if (durationMs < 0) {
            throw new IllegalArgumentException(
                    "durationMs must not be negative");
        }
    }

    public List<EvidenceItem> selectedEvidence() {
        return decisions.stream()
                .filter(EvidenceDecision::selected)
                .map(EvidenceDecision::evidence)
                .toList();
    }
}
