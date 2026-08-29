package com.example.demoscope.biz.tool;

import com.example.demoscope.common.llm.OpenAiToolCall;
import com.example.demoscope.common.tool.ToolCallResult;
import java.util.Objects;

public record ExecutedToolCall(
        OpenAiToolCall call,
        ToolCallResult result) {

    public ExecutedToolCall {
        call = Objects.requireNonNull(call, "call");
        result = Objects.requireNonNull(result, "result");
    }
}
