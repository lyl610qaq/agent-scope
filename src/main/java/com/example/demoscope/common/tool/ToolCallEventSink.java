package com.example.demoscope.common.tool;

import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import java.util.UUID;

public interface ToolCallEventSink extends EvidenceAnalysisEventSink {

    ToolCallEventSink NOOP = new ToolCallEventSink() {
        @Override
        public void started(String toolName, String message) {
        }

        @Override
        public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
        }
    };

    void started(String toolName, String message);

    void finished(String toolName, ToolCallStatus status, int evidenceCount);

    default void started(UUID toolCallId, String toolName, String message) {
        started(toolName, message);
    }

    default void finished(
            UUID toolCallId,
            String toolName,
            ToolCallStatus status,
            int evidenceCount) {
        finished(toolName, status, evidenceCount);
    }

    static ToolCallEventSink noop() {
        return NOOP;
    }
}
