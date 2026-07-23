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
        String finishReason) {

    public static StreamMessage start(String action) {
        return new StreamMessage("start", requireText(action, "action"), null, null, null, null, null, null, null, null);
    }

    public static StreamMessage delta(String content) {
        return new StreamMessage("delta", null, Objects.requireNonNull(content, "content"), null, null, null, null, null, null, null);
    }

    public static StreamMessage snapshot(Object data) {
        return new StreamMessage("snapshot", null, null, Objects.requireNonNull(data, "data"), null, null, null, null, null, null);
    }

    public static StreamMessage done() {
        return done(null);
    }

    public static StreamMessage done(String finishReason) {
        return new StreamMessage("done", null, null, null, null, null, null, null, null, finishReason);
    }

    public static StreamMessage error(String message) {
        return new StreamMessage("error", null, null, null, null, null, requireText(message, "message"), null, null, null);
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
                null);
    }

    private static String requireText(String value, String name) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
