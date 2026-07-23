package com.example.demoscope.common.llm;

import com.example.demoscope.common.tool.FunctionToolDefinition;
import java.util.List;
import java.util.function.Consumer;

public interface OpenAiChatCompletionClient {

    OpenAiChatCompletion complete(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools);

    void completeStream(
            List<OpenAiChatMessage> messages,
            Consumer<String> onDelta);
}
