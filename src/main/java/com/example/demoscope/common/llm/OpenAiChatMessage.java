package com.example.demoscope.common.llm;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public record OpenAiChatMessage(
        String role,
        String content,
        List<OpenAiToolCall> toolCalls,
        String toolCallId,
        String name) {

    private static final Set<String> ROLES = Set.of("system", "user", "assistant", "tool");

    public OpenAiChatMessage {
        role = requireText(role, "role");
        if (!ROLES.contains(role)) {
            throw new IllegalArgumentException("Unsupported chat message role");
        }
        toolCalls = List.copyOf(Objects.requireNonNull(toolCalls, "toolCalls"));

        if ("assistant".equals(role)) {
            if (content == null && toolCalls.isEmpty()) {
                throw new IllegalArgumentException(
                        "Assistant message requires content or tool calls");
            }
            if (toolCallId != null || name != null) {
                throw new IllegalArgumentException(
                        "Assistant message cannot reference a tool call");
            }
        }
        else {
            if (!toolCalls.isEmpty()) {
                throw new IllegalArgumentException(
                        "Only assistant messages can contain tool calls");
            }
            if (content == null) {
                throw new IllegalArgumentException("Message content is required");
            }

            if ("tool".equals(role)) {
                toolCallId = requireText(toolCallId, "toolCallId");
                if (name != null) {
                    name = requireText(name, "name");
                }
            }
            else if (toolCallId != null || name != null) {
                throw new IllegalArgumentException(
                        "Only tool messages can reference a tool call");
            }
        }
    }

    public static OpenAiChatMessage system(String content) {
        return new OpenAiChatMessage(
                "system",
                content,
                List.of(),
                null,
                null);
    }

    public static OpenAiChatMessage user(String content) {
        return new OpenAiChatMessage(
                "user",
                content,
                List.of(),
                null,
                null);
    }

    public static OpenAiChatMessage assistant(
            String content,
            List<OpenAiToolCall> toolCalls) {
        return new OpenAiChatMessage(
                "assistant",
                content,
                toolCalls,
                null,
                null);
    }

    public static OpenAiChatMessage tool(
            String toolCallId,
            String name,
            String content) {
        return new OpenAiChatMessage(
                "tool",
                content,
                List.of(),
                toolCallId,
                name);
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
