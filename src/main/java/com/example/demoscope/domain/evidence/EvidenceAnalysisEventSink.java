package com.example.demoscope.domain.evidence;

import java.util.UUID;

public interface EvidenceAnalysisEventSink {

    default void started(
            UUID batchId,
            int round,
            int sourceCount,
            int itemCount) {
    }

    default void completed(
            UUID batchId,
            int selectedCount,
            int conflictCount,
            long durationMs) {
    }

    default void degraded(
            UUID batchId,
            EvidenceAnalysisFailureCode reason,
            int selectedCount,
            long durationMs) {
    }

    static EvidenceAnalysisEventSink noop() {
        return new EvidenceAnalysisEventSink() {
        };
    }
}
