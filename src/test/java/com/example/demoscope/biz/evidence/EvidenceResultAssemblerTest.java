package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvidenceResultAssemblerTest {

    @Test
    void successfulResultIncludesModelAndRuleDecisionsForEveryItem() {
        EvidenceItem selected = evidence("a", "selected");
        EvidenceItem rejected = evidence("b", "rejected");
        EvidenceItem blank = evidence("c", " ");
        ValidatedEvidenceAnalysis analysis = new ValidatedEvidenceAnalysis(
                "summary",
                List.of(new EvidenceKeyFact(
                        "fact",
                        List.of(selected.id()),
                        0.9)),
                List.of(),
                List.of("gap"),
                scores(selected, 0.9, rejected, 0.2),
                new LinkedHashSet<>(List.of(selected.id())),
                Map.of(rejected.id(), "MODEL_NOT_RELEVANT"));

        EvidenceAnalysisResult result = new EvidenceResultAssembler(2)
                .success(
                        UUID.randomUUID(),
                        List.of(selected, rejected, blank),
                        Map.of(blank.id(), "BLANK_CONTENT"),
                        analysis,
                        "qwen3:8b",
                        12);

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.SUCCESS);
        assertThat(result.modelName()).isEqualTo("qwen3:8b");
        assertThat(result.decisions()).hasSize(3);
        assertThat(result.decisions())
                .extracting(EvidenceDecision::reason)
                .containsExactly(
                        "MODEL_SELECTED",
                        "MODEL_NOT_RELEVANT",
                        "BLANK_CONTENT");
    }

    @Test
    void degradedResultSelectsOnlyRuleCandidatesAndKeepsRuleRejections() {
        EvidenceItem first = evidence("a", "first");
        EvidenceItem second = evidence("b", "second");
        EvidenceItem blank = evidence("c", " ");
        EvidenceResultAssembler assembler = new EvidenceResultAssembler(1);

        EvidenceAnalysisResult result = assembler.degraded(
                UUID.randomUUID(),
                List.of(first, second, blank),
                List.of(first, second),
                Map.of(blank.id(), "BLANK_CONTENT"),
                EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                "analysis timed out",
                15);

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.DEGRADED);
        assertThat(result.selectedEvidence()).containsExactly(first);
        assertThat(result.decisions())
                .extracting(EvidenceDecision::reason)
                .containsExactly(
                        "RULE_FALLBACK_SELECTED",
                        "RULE_FALLBACK_LIMIT",
                        "BLANK_CONTENT");
        assertThat(result.failureCode())
                .isEqualTo(EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT);
    }

    @Test
    void emptyResultStillAuditsEveryRejectedItem() {
        EvidenceItem blank = evidence("blank", " ");

        EvidenceAnalysisResult result = new EvidenceResultAssembler(2)
                .empty(
                        UUID.randomUUID(),
                        List.of(blank),
                        Map.of(blank.id(), "BLANK_CONTENT"),
                        2);

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.EMPTY);
        assertThat(result.decisions()).singleElement()
                .satisfies(decision -> {
                    assertThat(decision.selected()).isFalse();
                    assertThat(decision.reason()).isEqualTo("BLANK_CONTENT");
                });
    }

    private Map<UUID, Double> scores(
            EvidenceItem first,
            double firstScore,
            EvidenceItem second,
            double secondScore) {
        Map<UUID, Double> result = new LinkedHashMap<>();
        result.put(first.id(), firstScore);
        result.put(second.id(), secondScore);
        return result;
    }

    private EvidenceItem evidence(String ref, String content) {
        char hashCharacter = ref.charAt(0);
        return new EvidenceItem(
                UUID.randomUUID(),
                EvidenceSourceType.RAG,
                ref,
                ref,
                content,
                Map.of(),
                String.valueOf(hashCharacter).repeat(64),
                null,
                null);
    }
}
