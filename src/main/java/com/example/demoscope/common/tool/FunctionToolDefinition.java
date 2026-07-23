package com.example.demoscope.common.tool;

import java.util.Map;
import java.util.Objects;

public record FunctionToolDefinition(
        String name,
        String description,
        Map<String, Object> parametersSchema) {

    public FunctionToolDefinition {
        name = Objects.requireNonNull(name, "name");
        description = Objects.requireNonNull(description, "description");
        parametersSchema = Map.copyOf(Objects.requireNonNull(parametersSchema, "parametersSchema"));
    }
}
