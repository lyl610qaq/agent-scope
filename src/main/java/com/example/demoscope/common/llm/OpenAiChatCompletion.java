package com.example.demoscope.common.llm;

import java.util.List;
import java.util.Objects;

public record OpenAiChatCompletion(
        String responseId,
        String content,
        List<OpenAiToolCall> toolCalls) {

    public OpenAiChatCompletion {
        Objects.requireNonNull(responseId, "responseId");
        if (responseId.isBlank()) {
            throw new IllegalArgumentException("responseId must not be blank");
        }
        toolCalls = List.copyOf(Objects.requireNonNull(toolCalls, "toolCalls"));
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
