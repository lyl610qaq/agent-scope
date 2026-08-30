package com.example.demoscope.controller.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StreamMessageTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void serializesDeltaAndDoneMessagesWithoutNullFields() throws Exception {
        assertEquals(
                "{\"type\":\"delta\",\"content\":\"hello\"}",
                objectMapper.writeValueAsString(StreamMessage.delta("hello")));
        assertEquals(
                "{\"type\":\"done\"}",
                objectMapper.writeValueAsString(StreamMessage.done()));
    }

    @Test
    void serializesStartSnapshotAndErrorMessages() throws Exception {
        assertEquals(
                "{\"type\":\"start\",\"action\":\"chat\"}",
                objectMapper.writeValueAsString(StreamMessage.start("chat")));
        assertEquals(
                "{\"type\":\"snapshot\",\"data\":{\"answer\":\"ok\"}}",
                objectMapper.writeValueAsString(
                        StreamMessage.snapshot(new Snapshot("ok"))));
        assertEquals(
                "{\"type\":\"error\",\"message\":\"failed\"}",
                objectMapper.writeValueAsString(StreamMessage.error("failed")));
        assertEquals(
                "{\"type\":\"error\",\"message\":\"invalid authentication token\",\"status\":\"UNAUTHORIZED\"}",
                objectMapper.writeValueAsString(StreamMessage.error(
                        "UNAUTHORIZED",
                        "invalid authentication token")));
    }

    @Test
    void serializesEvidenceAnalysisMessagesWithoutEvidenceContent()
            throws Exception {
        UUID batchId = UUID.fromString(
                "00000000-0000-0000-0000-000000000701");

        JsonNode started = json(StreamMessage.evidenceAnalysisStarted(
                batchId,
                2,
                3,
                7));
        assertEquals("evidence_analysis_started", started.get("type").asText());
        assertEquals(batchId.toString(), started.get("batchId").asText());
        assertEquals(2, started.get("round").asInt());
        assertEquals(3, started.get("sourceCount").asInt());
        assertEquals(7, started.get("itemCount").asInt());

        JsonNode completed = json(StreamMessage.evidenceAnalysisCompleted(
                batchId,
                2,
                4,
                1,
                35));
        assertEquals(4, completed.get("selectedCount").asInt());
        assertEquals(1, completed.get("conflictCount").asInt());
        assertEquals(35, completed.get("durationMs").asLong());

        JsonNode degraded = json(StreamMessage.evidenceAnalysisDegraded(
                batchId,
                2,
                "OLLAMA_TIMEOUT",
                4,
                15000));
        assertEquals("OLLAMA_TIMEOUT", degraded.get("reason").asText());
        assertEquals(4, degraded.get("selectedCount").asInt());

        for (JsonNode message : new JsonNode[] {
                started,
                completed,
                degraded
        }) {
            assertFalse(message.has("content"));
            assertFalse(message.has("data"));
            assertFalse(message.has("rawContent"));
            assertFalse(message.has("modelResponse"));
        }
    }

    @Test
    void rejectsInvalidEvidenceAnalysisMessageValues() {
        UUID batchId = UUID.randomUUID();

        assertThrows(
                IllegalArgumentException.class,
                () -> StreamMessage.evidenceAnalysisStarted(
                        batchId,
                        -1,
                        0,
                        0));
        assertThrows(
                IllegalArgumentException.class,
                () -> StreamMessage.evidenceAnalysisCompleted(
                        batchId,
                        0,
                        -1,
                        0,
                        0));
        assertThrows(
                IllegalArgumentException.class,
                () -> StreamMessage.evidenceAnalysisDegraded(
                        batchId,
                        0,
                        " ",
                        0,
                        0));
    }

    private JsonNode json(StreamMessage message) throws Exception {
        return objectMapper.readTree(objectMapper.writeValueAsString(message));
    }

    private record Snapshot(String answer) {
    }
}
