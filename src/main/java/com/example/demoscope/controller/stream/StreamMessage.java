package com.example.demoscope.controller.stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;
import java.util.UUID;
import org.springframework.util.StringUtils;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record StreamMessage(
        String type,
        String action,
        String content,
        Object data,
        String toolCallId,
        String toolName,
        String message,
        String status,
        Integer evidenceCount,
        String finishReason,
        String batchId,
        Integer round,
        Integer sourceCount,
        Integer itemCount,
        Integer selectedCount,
        Integer conflictCount,
        String reason,
        Long durationMs) {

    public static StreamMessage start(String action) {
        return new StreamMessage("start", requireText(action, "action"), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public static StreamMessage delta(String content) {
        return new StreamMessage("delta", null, Objects.requireNonNull(content, "content"), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public static StreamMessage snapshot(Object data) {
        return new StreamMessage("snapshot", null, null, Objects.requireNonNull(data, "data"), null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public static StreamMessage done() {
        return done(null);
    }

    public static StreamMessage done(String finishReason) {
        return new StreamMessage("done", null, null, null, null, null, null, null, null, finishReason, null, null, null, null, null, null, null, null);
    }

    public static StreamMessage error(String message) {
        return new StreamMessage("error", null, null, null, null, null, requireText(message, "message"), null, null, null, null, null, null, null, null, null, null, null);
    }

    public static StreamMessage error(String status, String message) {
        return new StreamMessage(
                "error",
                null,
                null,
                null,
                null,
                null,
                requireText(message, "message"),
                requireText(status, "status"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static StreamMessage toolCallStarted(UUID toolCallId, String toolName, String message) {
        return toolCallStarted(Objects.requireNonNull(toolCallId, "toolCallId").toString(), toolName, message);
    }

    public static StreamMessage toolCallStarted(String toolCallId, String toolName, String message) {
        return new StreamMessage(
                "tool_call_started",
                null,
                null,
                null,
                requireText(toolCallId, "toolCallId"),
                requireText(toolName, "toolName"),
                requireText(message, "message"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static StreamMessage toolCallStarted(String toolName, String message) {
        return new StreamMessage(
                "tool_call_started",
                null,
                null,
                null,
                null,
                requireText(toolName, "toolName"),
                requireText(message, "message"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static StreamMessage toolCallFinished(UUID toolCallId, String toolName, String status, int evidenceCount) {
        return toolCallFinished(Objects.requireNonNull(toolCallId, "toolCallId").toString(), toolName, status, evidenceCount);
    }

    public static StreamMessage toolCallFinished(String toolCallId, String toolName, String status, int evidenceCount) {
        return new StreamMessage(
                "tool_call_finished",
                null,
                null,
                null,
                requireText(toolCallId, "toolCallId"),
                requireText(toolName, "toolName"),
                null,
                requireText(status, "status"),
                evidenceCount,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static StreamMessage toolCallFinished(String toolName, String status, int evidenceCount) {
        return new StreamMessage(
                "tool_call_finished",
                null,
                null,
                null,
                null,
                requireText(toolName, "toolName"),
                null,
                requireText(status, "status"),
                evidenceCount,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static StreamMessage evidenceAnalysisStarted(
            UUID batchId,
            int round,
            int sourceCount,
            int itemCount) {
        return new StreamMessage(
                "evidence_analysis_started",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Objects.requireNonNull(batchId, "batchId").toString(),
                nonNegative(round, "round"),
                nonNegative(sourceCount, "sourceCount"),
                nonNegative(itemCount, "itemCount"),
                null,
                null,
                null,
                null);
    }

    public static StreamMessage evidenceAnalysisCompleted(
            UUID batchId,
            int round,
            int selectedCount,
            int conflictCount,
            long durationMs) {
        return new StreamMessage(
                "evidence_analysis_completed",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Objects.requireNonNull(batchId, "batchId").toString(),
                nonNegative(round, "round"),
                null,
                null,
                nonNegative(selectedCount, "selectedCount"),
                nonNegative(conflictCount, "conflictCount"),
                null,
                nonNegative(durationMs, "durationMs"));
    }

    public static StreamMessage evidenceAnalysisDegraded(
            UUID batchId,
            int round,
            String reason,
            int selectedCount,
            long durationMs) {
        return new StreamMessage(
                "evidence_analysis_degraded",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Objects.requireNonNull(batchId, "batchId").toString(),
                nonNegative(round, "round"),
                null,
                null,
                nonNegative(selectedCount, "selectedCount"),
                null,
                requireText(reason, "reason"),
                nonNegative(durationMs, "durationMs"));
    }

    private static String requireText(String value, String name) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static int nonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return value;
    }

    private static long nonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return value;
    }
}
