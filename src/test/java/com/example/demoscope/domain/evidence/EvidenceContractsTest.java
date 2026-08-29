package com.example.demoscope.domain.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvidenceContractsTest {

    @Test
    void copiesMetadataAndDecisionCollections() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("url", "https://docs.example.test");
        EvidenceItem item = new EvidenceItem(
                UUID.randomUUID(),
                EvidenceSourceType.RAG,
                "guide.md",
                "Guide",
                "content",
                metadata,
                "a".repeat(64),
                1,
                0.91);
        metadata.put("secret", "must-not-appear");

        List<EvidenceDecision> decisions = new ArrayList<>();
        decisions.add(new EvidenceDecision(
                item,
                0.95,
                true,
                "MODEL_SELECTED"));
        EvidenceAnalysisResult result = new EvidenceAnalysisResult(
                UUID.randomUUID(),
                EvidenceAnalysisStatus.SUCCESS,
                "summary",
                List.of(),
                List.of(),
                List.of(),
                decisions,
                "qwen3:8b",
                12,
                null,
                null);
        decisions.clear();

        assertThat(item.metadata()).containsOnlyKeys("url");
        assertThat(result.decisions()).hasSize(1);
        assertThatThrownBy(() -> result.decisions().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsInvalidScoresAndBlankDecisionReason() {
        EvidenceItem item = new EvidenceItem(
                UUID.randomUUID(),
                EvidenceSourceType.RAG,
                null,
                null,
                "content",
                Map.of(),
                "b".repeat(64),
                null,
                null);

        assertThatThrownBy(() -> new EvidenceDecision(
                item,
                1.01,
                true,
                "selected"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EvidenceDecision(
                item,
                null,
                false,
                " "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
