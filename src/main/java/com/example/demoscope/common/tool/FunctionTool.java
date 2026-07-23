package com.example.demoscope.common.tool;

import java.util.Objects;

public interface FunctionTool {

    default String name() {
        return Objects.requireNonNull(definition(), "definition").name();
    }

    FunctionToolDefinition definition();

    ToolCallResult execute(ToolCallArguments arguments, ToolCallContext context);
}
