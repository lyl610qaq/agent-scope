package com.example.demoscope.biz.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.LongTermMemoryCategory;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PromptContextBuilderTest {

    private final PromptContextBuilder builder = new PromptContextBuilder(
            new EvidencePromptRenderer());

    @Test
    void rendersShortTermMemoryAndAnalyzedEvidenceOnly() {
        MemoryContext raw = new MemoryContext(
                List.of(new MemoryTurn(
                        "previous",
                        "answer",
                        Instant.EPOCH)),
                List.of(new LongTermMemory(
                        "memory-1",
                        "user-42",
                        LongTermMemoryCategory.PREFERENCE,
                        "raw-memory-must-not-leak",
                        "conversation-a",
                        0.9,
                        Instant.EPOCH,
                        Instant.EPOCH)),
                List.of(new KnowledgeChunk(
                        "raw.md",
                        "raw-rag-must-not-leak")));

        String prompt = builder.build(
                "You are helpful.",
                raw,
                resultSelecting("selected evidence"),
                "question");

        assertThat(prompt)
                .contains(
                        "System instructions",
                        "Short-term memory",
                        "User: previous",
                        "Assistant: answer",
                        "Evidence analysis",
                        "selected evidence")
                .doesNotContain(
                        "raw-memory-must-not-leak",
                        "raw-rag-must-not-leak")
                .endsWith("User question:\nquestion");
    }

    @Test
    void rendersEmptyAnalysisStatusWithoutRawRecall() {
        MemoryContext raw = new MemoryContext(
                List.of(),
                List.of(new LongTermMemory(
                        "memory-1",
                        "user-42",
                        LongTermMemoryCategory.STABLE_FACT,
                        "raw-memory-must-not-leak",
                        "conversation-a",
                        0.9,
                        Instant.EPOCH,
                        Instant.EPOCH)),
                List.of(new KnowledgeChunk(
                        "raw.md",
                        "raw-rag-must-not-leak")));
        EvidenceAnalysisResult empty = new EvidenceAnalysisResult(
                UUID.randomUUID(),
                EvidenceAnalysisStatus.EMPTY,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                0,
                null,
                null);

        String prompt = builder.build(
                "You are helpful.",
                raw,
                empty,
                "hello");

        assertThat(prompt)
                .contains("Evidence analysis", "EMPTY")
                .doesNotContain(
                        "Short-term memory",
                        "raw-memory-must-not-leak",
                        "raw-rag-must-not-leak");
    }

    private EvidenceAnalysisResult resultSelecting(String content) {
        EvidenceItem selected = new EvidenceItem(
                UUID.randomUUID(),
                EvidenceSourceType.RAG,
                "selected.md",
                "Selected",
                content,
                Map.of(),
                "a".repeat(64),
                1,
                null);
        EvidenceItem rejected = new EvidenceItem(
                UUID.randomUUID(),
                EvidenceSourceType.MEMORY,
                "memory-rejected",
                "Rejected",
                "rejected evidence must not leak",
                Map.of(),
                "b".repeat(64),
                1,
                null);
        return new EvidenceAnalysisResult(
                UUID.randomUUID(),
                EvidenceAnalysisStatus.SUCCESS,
                "selected summary",
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new EvidenceDecision(
                                selected,
                                0.9,
                                true,
                                "MODEL_SELECTED"),
                        new EvidenceDecision(
                                rejected,
                                0.1,
                                false,
                                "MODEL_REJECTED")),
                "qwen3:8b",
                8,
                null,
                null);
    }
}
