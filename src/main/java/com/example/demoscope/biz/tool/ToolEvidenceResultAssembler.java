package com.example.demoscope.biz.tool;

import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceConflict;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class ToolEvidenceResultAssembler {

    public List<ToolCallResult> assemble(
            List<ExecutedToolCall> calls,
            EvidenceAnalysisResult analysis) {
        List<ExecutedToolCall> copied = List.copyOf(
                Objects.requireNonNull(calls, "calls"));
        Objects.requireNonNull(analysis, "analysis");

        List<ToolCallResult> results = new ArrayList<>(copied.size());
        boolean summaryWritten = false;
        for (ExecutedToolCall executed : copied) {
            ToolCallResult original = executed.result();
            if (original.status() != ToolCallStatus.SUCCESS) {
                results.add(original);
                continue;
            }

            List<EvidenceItem> selected = selectedFor(
                    analysis,
                    executed.call().id());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put(
                    "analysisBatchId",
                    analysis.batchId().toString());
            payload.put("analysisStatus", analysis.status().name());
            payload.put(
                    "selectedEvidence",
                    selected.stream().map(this::evidencePayload).toList());
            if (!summaryWritten) {
                payload.put("analysis", analysisPayload(analysis));
                summaryWritten = true;
            }
            results.add(ToolCallResult.success(
                    original.toolName(),
                    payload,
                    selected.size()));
        }
        return List.copyOf(results);
    }

    private List<EvidenceItem> selectedFor(
            EvidenceAnalysisResult analysis,
            String toolCallId) {
        return analysis.selectedEvidence().stream()
                .filter(item -> toolCallId.equals(
                        item.metadata().get("originToolCallId")))
                .toList();
    }

    private Map<String, Object> analysisPayload(
            EvidenceAnalysisResult analysis) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", analysis.summary());
        payload.put(
                "keyFacts",
                analysis.keyFacts().stream()
                        .map(this::keyFactPayload)
                        .toList());
        payload.put(
                "conflicts",
                analysis.conflicts().stream()
                        .map(this::conflictPayload)
                        .toList());
        payload.put("gaps", analysis.gaps());
        payload.put(
                "failureCode",
                analysis.failureCode() == null
                        ? null
                        : analysis.failureCode().name());
        return payload;
    }

    private Map<String, Object> evidencePayload(EvidenceItem evidence) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evidenceId", evidence.id().toString());
        payload.put("sourceType", evidence.sourceType().name());
        payload.put("sourceRef", evidence.sourceRef());
        payload.put("sourceTitle", evidence.sourceTitle());
        payload.put("content", evidence.rawContent());
        payload.put("metadata", evidence.metadata());
        return payload;
    }

    private Map<String, Object> keyFactPayload(EvidenceKeyFact fact) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("statement", fact.statement());
        payload.put("evidenceIds", ids(fact.evidenceIds()));
        payload.put("confidence", fact.confidence());
        return payload;
    }

    private Map<String, Object> conflictPayload(EvidenceConflict conflict) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("topic", conflict.topic());
        payload.put("evidenceIds", ids(conflict.evidenceIds()));
        payload.put("resolution", conflict.resolution());
        payload.put("reason", conflict.reason());
        return payload;
    }

    private List<String> ids(List<UUID> ids) {
        return ids.stream().map(UUID::toString).toList();
    }
}
