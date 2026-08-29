package com.example.demoscope.biz.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.LongTermMemoryCategory;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatEvidenceMapperTest {

    private static final Instant NOW = Instant.parse(
            "2026-08-23T10:00:00Z");

    private final ChatEvidenceMapper mapper = new ChatEvidenceMapper();

    @Test
    void mapsLongTermMemoryAndKnowledgeWithoutShortTermOrInventedScores() {
        MemoryContext context = new MemoryContext(
                List.of(new MemoryTurn(
                        "short-term-secret",
                        "old answer",
                        NOW)),
                List.of(memory("memory-1", "concise answers")),
                List.of(new KnowledgeChunk(
                        "guide.md",
                        "Spring official knowledge")));

        List<RawEvidence> evidence = mapper.map(context);

        assertThat(evidence).hasSize(2);
        assertThat(evidence.get(0).sourceType())
                .isEqualTo(EvidenceSourceType.MEMORY);
        assertThat(evidence.get(0).sourceRef()).isEqualTo("memory-1");
        assertThat(evidence.get(0).sourceTitle())
                .isEqualTo("PREFERENCE");
        assertThat(evidence.get(0).metadata())
                .containsEntry("category", "PREFERENCE")
                .containsEntry(
                        "sourceConversationId",
                        "conversation-old")
                .containsEntry("confidence", 0.9)
                .containsEntry("createdAt", NOW.toString())
                .containsEntry("updatedAt", NOW.toString());
        assertThat(evidence.get(1).sourceType())
                .isEqualTo(EvidenceSourceType.RAG);
        assertThat(evidence.get(1).sourceRef()).isEqualTo("guide.md");
        assertThat(evidence.get(1).metadata())
                .containsEntry("source", "guide.md");
        assertThat(evidence)
                .allMatch(item -> item.retrievalScore() == null)
                .noneMatch(item -> item.rawContent()
                        .contains("short-term-secret"));
    }

    @Test
    void returnsEmptyEvidenceForEmptyContext() {
        assertThat(mapper.map(new MemoryContext(
                List.of(),
                List.of(),
                List.of()))).isEmpty();
    }

    @Test
    void keepsMemoryOrderAndRanksMemoriesIndependently() {
        List<RawEvidence> evidence = mapper.map(new MemoryContext(
                List.of(),
                List.of(
                        memory("memory-1", "first"),
                        memory("memory-2", "second")),
                List.of()));

        assertThat(evidence)
                .extracting(RawEvidence::sourceRef)
                .containsExactly("memory-1", "memory-2");
        assertThat(evidence)
                .extracting(RawEvidence::retrievalRank)
                .containsExactly(1, 2);
    }

    @Test
    void keepsKnowledgeOrderAndStartsKnowledgeRankAtOne() {
        List<RawEvidence> evidence = mapper.map(new MemoryContext(
                List.of(),
                List.of(memory("memory-1", "first")),
                List.of(
                        new KnowledgeChunk("a.md", "A"),
                        new KnowledgeChunk("b.md", "B"))));

        assertThat(evidence.subList(1, 3))
                .extracting(RawEvidence::sourceRef)
                .containsExactly("a.md", "b.md");
        assertThat(evidence.subList(1, 3))
                .extracting(RawEvidence::retrievalRank)
                .containsExactly(1, 2);
    }

    private LongTermMemory memory(String id, String text) {
        return new LongTermMemory(
                id,
                "user-1",
                LongTermMemoryCategory.PREFERENCE,
                text,
                "conversation-old",
                0.9,
                NOW,
                NOW);
    }
}
