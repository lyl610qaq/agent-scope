package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class OpenAiToolCallValidationTest {

    @Test
    void keepsAllFieldsWhenValid() {
        OpenAiToolCall toolCall = new OpenAiToolCall("call-1", "query_database", "{\"query\":\"x\"}");

        assertThat(toolCall.id()).isEqualTo("call-1");
        assertThat(toolCall.functionName()).isEqualTo("query_database");
        assertThat(toolCall.argumentsJson()).isEqualTo("{\"query\":\"x\"}");
    }

    @Test
    void rejectsBlankId() {
        assertThatThrownBy(() -> new OpenAiToolCall("   ", "query_database", "{\"query\":\"x\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBlankFunctionName() {
        assertThatThrownBy(() -> new OpenAiToolCall("call-1", " \t\n", "{\"query\":\"x\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullArgumentsJson() {
        assertThatThrownBy(() -> new OpenAiToolCall("call-1", "query_database", null))
                .isInstanceOf(NullPointerException.class);
    }
}
