package com.example.demoscope.controller.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StreamMessageToolCallTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void serializesToolCallStartedAndFinished() throws Exception {
        UUID toolCallId = UUID.fromString("00000000-0000-0000-0000-000000000123");

        assertEquals(
                "{\"type\":\"tool_call_started\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"componentEvidence\",\"message\":\"Searching evidence\"}",
                objectMapper.writeValueAsString(StreamMessage.toolCallStarted(
                        toolCallId,
                        "componentEvidence",
                        "Searching evidence")));
        assertEquals(
                "{\"type\":\"tool_call_finished\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"componentEvidence\",\"status\":\"SUCCESS\",\"evidenceCount\":3}",
                objectMapper.writeValueAsString(StreamMessage.toolCallFinished(
                        toolCallId,
                        "componentEvidence",
                        "SUCCESS",
                        3)));
    }

    @Test
    void serializesDoneWithOptionalFinishReason() throws Exception {
        assertEquals(
                "{\"type\":\"done\",\"finishReason\":\"tool_calls\"}",
                objectMapper.writeValueAsString(StreamMessage.done("tool_calls")));
        assertEquals(
                "{\"type\":\"done\"}",
                objectMapper.writeValueAsString(StreamMessage.done()));
    }
}
