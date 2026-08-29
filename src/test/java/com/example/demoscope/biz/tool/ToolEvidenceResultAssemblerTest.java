package com.example.demoscope.biz.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.common.llm.OpenAiToolCall;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ToolEvidenceResultAssemblerTest {

    private final ToolEvidenceResultAssembler assembler =
            new ToolEvidenceResultAssembler();

    @Test
    void returnsOneResultPerCallAndWritesBatchSummaryOnlyOnce() {
        ExecutedToolCall rag = executed(
                "call-rag",
                "query_rag_knowledge",
                success("query_rag_knowledge", "raw rag payload"));
        ExecutedToolCall database = executed(
                "call-db",
                "query_database",
                success("query_database", "raw database payload"));
        EvidenceItem ragEvidence = evidence(
                "00000000-0000-0000-0000-000000000811",
                "call-rag",
                EvidenceSourceType.RAG,
                "guide.md",
                "selected rag");
        EvidenceItem databaseEvidence = evidence(
                "00000000-0000-0000-0000-000000000812",
                "call-db",
                EvidenceSourceType.DATABASE,
                "active_users#1",
                "selected row");
        EvidenceAnalysisResult analysis = analysis(
                EvidenceAnalysisStatus.SUCCESS,
                List.of(ragEvidence, databaseEvidence),
                null);

        List<ToolCallResult> results = assembler.assemble(
                List.of(rag, database),
                analysis);

        assertThat(results).hasSize(2);
        assertThat(results.get(0).payload())
                .containsEntry(
                        "analysisBatchId",
                        analysis.batchId().toString())
                .containsKeys(
                        "analysisStatus",
                        "analysis",
                        "selectedEvidence");
        assertThat(results.get(1).payload())
                .doesNotContainKey("analysis")
                .containsKey("selectedEvidence");
        assertThat(results.get(0).payload().toString())
                .contains("call-rag", "selected rag")
                .doesNotContain("raw rag payload");
        assertThat(results.get(1).payload().toString())
                .contains("call-db", "selected row")
                .doesNotContain("raw database payload");
        assertThat(results)
                .extracting(ToolCallResult::evidenceCount)
                .containsExactly(1, 1);
    }

    @Test
    void preservesFailedAndClarificationResultsWithoutInventingEvidence() {
        ToolCallResult failed = ToolCallResult.failed(
                "query_database",
                "unavailable");
        ToolCallResult clarification = ToolCallResult.needClarification(
                "query_database",
                "provide filter");

        List<ToolCallResult> results = assembler.assemble(
                List.of(
                        executed("call-1", "query_database", failed),
                        executed(
                                "call-2",
                                "query_database",
                                clarification)),
                analysis(EvidenceAnalysisStatus.EMPTY, List.of(), null));

        assertThat(results).containsExactly(failed, clarification);
    }

    @Test
    void excludesRejectedAndUnownedEvidenceFromSuccessfulPayloads() {
        ExecutedToolCall rag = executed(
                "call-rag",
                "query_rag_knowledge",
                success("query_rag_knowledge", "unfiltered secret"));
        EvidenceItem rejected = evidence(
                "00000000-0000-0000-0000-000000000813",
                "call-rag",
                EvidenceSourceType.RAG,
                "rejected.md",
                "rejected secret");
        EvidenceItem otherCall = evidence(
                "00000000-0000-0000-0000-000000000814",
                "other-call",
                EvidenceSourceType.RAG,
                "other.md",
                "other selected");
        EvidenceAnalysisResult analysis = new EvidenceAnalysisResult(
                UUID.randomUUID(),
                EvidenceAnalysisStatus.SUCCESS,
                "summary",
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new EvidenceDecision(
                                rejected,
                                0.1,
                                false,
                                "MODEL_NOT_RELEVANT"),
                        new EvidenceDecision(
                                otherCall,
                                0.9,
                                true,
                                "MODEL_SELECTED")),
                "qwen3:8b",
                5,
                null,
                null);

        ToolCallResult result = assembler.assemble(
                List.of(rag),
                analysis).get(0);

        assertThat(result.evidenceCount()).isZero();
        assertThat(result.payload().toString())
                .doesNotContain(
                        "unfiltered secret",
                        "rejected secret",
                        "other selected");
    }

    @Test
    void includesDegradedFailureCodeAndFallbackEvidence() {
        ExecutedToolCall web = executed(
                "call-web",
                "search_component_evidence",
                success("search_component_evidence", "raw web payload"));
        EvidenceItem fallback = evidence(
                "00000000-0000-0000-0000-000000000815",
                "call-web",
                EvidenceSourceType.TAVILY,
                "https://docs.example.test",
                "fallback evidence");
        EvidenceAnalysisResult analysis = analysis(
                EvidenceAnalysisStatus.DEGRADED,
                List.of(fallback),
                EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT);

        ToolCallResult result = assembler.assemble(
                List.of(web),
                analysis).get(0);

        assertThat(result.payload())
                .containsEntry("analysisStatus", "DEGRADED");
        assertThat(result.payload().get("analysis").toString())
                .contains("OLLAMA_TIMEOUT");
        assertThat(result.payload().get("selectedEvidence").toString())
                .contains("fallback evidence");
    }

    private ToolCallResult success(String toolName, String rawContent) {
        return ToolCallResult.success(
                toolName,
                Map.of("raw", rawContent),
                1);
    }

    private ExecutedToolCall executed(
            String id,
            String toolName,
            ToolCallResult result) {
        return new ExecutedToolCall(
                new OpenAiToolCall(id, toolName, "{}"),
                result);
    }

    private EvidenceAnalysisResult analysis(
            EvidenceAnalysisStatus status,
            List<EvidenceItem> selected,
            EvidenceAnalysisFailureCode failureCode) {
        List<EvidenceDecision> decisions = selected.stream()
                .map(item -> new EvidenceDecision(
                        item,
                        0.9,
                        true,
                        status == EvidenceAnalysisStatus.DEGRADED
                                ? "RULE_FALLBACK_SELECTED"
                                : "MODEL_SELECTED"))
                .toList();
        List<EvidenceKeyFact> facts = selected.isEmpty()
                ? List.of()
                : List.of(new EvidenceKeyFact(
                        "fact",
                        List.of(selected.get(0).id()),
                        0.9));
        return new EvidenceAnalysisResult(
                UUID.fromString(
                        "00000000-0000-0000-0000-000000000810"),
                status,
                status == EvidenceAnalysisStatus.EMPTY ? "" : "summary",
                facts,
                List.of(),
                List.of("gap"),
                decisions,
                status == EvidenceAnalysisStatus.SUCCESS
                        ? "qwen3:8b"
                        : null,
                5,
                failureCode,
                failureCode == null ? null : "analysis failed");
    }

    private EvidenceItem evidence(
            String id,
            String callId,
            EvidenceSourceType sourceType,
            String sourceRef,
            String content) {
        return new EvidenceItem(
                UUID.fromString(id),
                sourceType,
                sourceRef,
                sourceRef,
                content,
                Map.of(
                        "originToolCallId",
                        callId,
                        "toolName",
                        "tool"),
                "a".repeat(64),
                1,
                0.9);
    }
}
