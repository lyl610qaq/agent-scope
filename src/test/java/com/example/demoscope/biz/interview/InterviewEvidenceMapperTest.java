package com.example.demoscope.biz.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InterviewEvidenceMapperTest {

    private final InterviewEvidenceMapper mapper =
            new InterviewEvidenceMapper();

    @Test
    void mapsKnowledgeChunksToRankedRagEvidence() {
        List<RawEvidence> result = mapper.map(List.of(
                new KnowledgeChunk(
                        "spring-reference",
                        "Spring transaction evidence"),
                new KnowledgeChunk("jvm-guide", "JVM evidence")));

        assertThat(result).hasSize(2);
        assertThat(result).extracting(RawEvidence::sourceType)
                .containsOnly(EvidenceSourceType.RAG);
        assertThat(result).extracting(RawEvidence::sourceRef)
                .containsExactly("spring-reference", "jvm-guide");
        assertThat(result).extracting(RawEvidence::sourceTitle)
                .containsExactly("spring-reference", "jvm-guide");
        assertThat(result).extracting(RawEvidence::retrievalRank)
                .containsExactly(1, 2);
        assertThat(result)
                .allMatch(item -> item.retrievalScore() == null)
                .allMatch(item -> "interview_pre_retrieval".equals(
                        item.metadata().get("origin")));
    }

    @Test
    void returnsImmutableEmptyList() {
        List<RawEvidence> result = mapper.map(List.of());

        assertThat(result).isEmpty();
        assertThatThrownBy(() -> result.add(null))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void doesNotModifyInputList() {
        List<KnowledgeChunk> input = new ArrayList<>(List.of(
                new KnowledgeChunk("doc-1", "first"),
                new KnowledgeChunk("doc-2", "second")));
        List<KnowledgeChunk> before = List.copyOf(input);

        mapper.map(input);

        assertThat(input).containsExactlyElementsOf(before);
    }
}
