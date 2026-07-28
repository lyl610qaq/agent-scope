package com.example.demoscope.biz.memory;

import com.example.demoscope.common.llm.ChatTextModel;
import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.domain.memory.LongTermMemoryCandidate;
import com.example.demoscope.domain.memory.LongTermMemoryCategory;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.biz.memory.ModelLongTermMemoryExtractor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class ModelLongTermMemoryExtractorTest {

    @Test
    void parsesStrictJsonCandidatesFromModel() {
        AtomicReference<String> receivedUserPrompt = new AtomicReference<>();
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        ChatTextModel model = (systemPrompt, userPrompt) -> {
            receivedUserPrompt.set(userPrompt);
            modelPurpose.set(ModelCallPurposeContextHolder.current());
            return """
                    [
                      {
                        "category": "preference",
                        "text": "user prefers concise answers",
                        "confidence": 0.92
                      }
                    ]
                    """;
        };
        ModelLongTermMemoryExtractor extractor = new ModelLongTermMemoryExtractor(
                model,
                new ObjectMapper());

        List<LongTermMemoryCandidate> candidates = extractor.extract(new MemoryTurn(
                "please keep answers concise",
                "sure",
                Instant.parse("2026-06-06T10:00:00Z")));

        assertEquals(1, candidates.size());
        assertEquals(LongTermMemoryCategory.PREFERENCE, candidates.get(0).category());
        assertEquals("user prefers concise answers", candidates.get(0).text());
        assertTrue(receivedUserPrompt.get().contains("please keep answers concise"));
        assertEquals(ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION, modelPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    @Test
    void returnsEmptyForMalformedOrUnknownModelOutput() {
        ObjectMapper objectMapper = new ObjectMapper();

        assertEquals(
                List.of(),
                new ModelLongTermMemoryExtractor(
                        (systemPrompt, userPrompt) -> "not-json",
                        objectMapper)
                        .extract(turn()));
        assertEquals(
                List.of(),
                new ModelLongTermMemoryExtractor(
                        (systemPrompt, userPrompt) -> """
                                [{"category":"private_secret","text":"secret","confidence":0.9}]
                                """,
                        objectMapper)
                        .extract(turn()));
    }

    @Test
    void restoresPurposeWhenModelFails() {
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        ModelLongTermMemoryExtractor extractor = new ModelLongTermMemoryExtractor(
                (systemPrompt, userPrompt) -> {
                    modelPurpose.set(ModelCallPurposeContextHolder.current());
                    throw new IllegalStateException("model unavailable");
                },
                new ObjectMapper());

        assertEquals(List.of(), extractor.extract(turn()));
        assertEquals(ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION, modelPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    private MemoryTurn turn() {
        return new MemoryTurn("hello", "hi", Instant.parse("2026-06-06T10:00:00Z"));
    }
}
