package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class OpenAiChatCompletionGateTest {

    @Test
    void hasNoToolCallsWhenToolCallsAreEmpty() {
        OpenAiChatCompletion completion =
                new OpenAiChatCompletion("response-1", "hello", List.of());

        assertThat(completion.hasToolCalls()).isFalse();
    }

    @Test
    void hasToolCallsWhenContentIsNullAndOneCallExists() {
        OpenAiChatCompletion completion = new OpenAiChatCompletion(
                "response-2",
                null,
                List.of(new OpenAiToolCall("id1", "lookup", "{}")));

        assertThat(completion.hasToolCalls()).isTrue();
    }

    @Test
    void hasToolCallsWhenMultipleCallsExist() {
        OpenAiChatCompletion completion = new OpenAiChatCompletion(
                "response-3",
                "hello",
                List.of(
                        new OpenAiToolCall("id1", "lookup", "{}"),
                        new OpenAiToolCall("id2", "lookup", "{}")));

        assertThat(completion.hasToolCalls()).isTrue();
    }
}
