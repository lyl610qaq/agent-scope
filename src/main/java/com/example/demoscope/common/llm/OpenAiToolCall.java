package com.example.demoscope.common.llm;

import java.util.Objects;

public record OpenAiToolCall(
        String id,
        String functionName,
        String argumentsJson) {

    public OpenAiToolCall {
        id = requireText(id, "id");
        functionName = requireText(functionName, "functionName");
        argumentsJson = Objects.requireNonNull(argumentsJson, "argumentsJson");
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
