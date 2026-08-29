package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class EvidenceResultAssembler {

    private static final String MODEL_SELECTED = "MODEL_SELECTED";
    private static final String RULE_FALLBACK_SELECTED =
            "RULE_FALLBACK_SELECTED";
    private static final String RULE_FALLBACK_LIMIT =
            "RULE_FALLBACK_LIMIT";

    private final int maxSelectedItems;

    public EvidenceResultAssembler(int maxSelectedItems) {
        if (maxSelectedItems < 1) {
            throw new IllegalArgumentException(
                    "maxSelectedItems must be positive");
        }
        this.maxSelectedItems = maxSelectedItems;
    }

    public EvidenceAnalysisResult success(
            UUID batchId,
            List<EvidenceItem> allItems,
            Map<UUID, String> ruleRejections,
            ValidatedEvidenceAnalysis analysis,
            String modelName,
            long durationMs) {
        Objects.requireNonNull(analysis, "analysis");
        List<EvidenceDecision> decisions = new ArrayList<>();
        for (EvidenceItem item : List.copyOf(allItems)) {
            String ruleReason = ruleRejections.get(item.id());
            if (ruleReason != null) {
                decisions.add(new EvidenceDecision(
                        item,
                        null,
                        false,
                        ruleReason));
                continue;
            }
            Double score = analysis.relevanceScores().get(item.id());
            if (score == null) {
                throw new IllegalArgumentException(
                        "analysis is missing candidate evidence id");
            }
            boolean selected = analysis.selectedIds().contains(item.id());
            String reason = selected
                    ? MODEL_SELECTED
                    : analysis.rejectionReasons().get(item.id());
            if (reason == null) {
                throw new IllegalArgumentException(
                        "analysis is missing evidence decision");
            }
            decisions.add(new EvidenceDecision(
                    item,
                    score,
                    selected,
                    reason));
        }
        return new EvidenceAnalysisResult(
                batchId,
                EvidenceAnalysisStatus.SUCCESS,
                analysis.summary(),
                analysis.keyFacts(),
                analysis.conflicts(),
                analysis.gaps(),
                decisions,
                modelName,
                durationMs,
                null,
                null);
    }

    public EvidenceAnalysisResult degraded(
            UUID batchId,
            List<EvidenceItem> candidates,
            Map<UUID, String> ruleRejections,
            EvidenceAnalysisFailureCode failureCode,
            String errorMessage,
            long durationMs) {
        return degraded(
                batchId,
                candidates,
                candidates,
                ruleRejections,
                failureCode,
                errorMessage,
                durationMs);
    }

    public EvidenceAnalysisResult degraded(
            UUID batchId,
            List<EvidenceItem> allItems,
            List<EvidenceItem> candidates,
            Map<UUID, String> ruleRejections,
            EvidenceAnalysisFailureCode failureCode,
            String errorMessage,
            long durationMs) {
        Objects.requireNonNull(failureCode, "failureCode");
        List<EvidenceItem> copiedCandidates = List.copyOf(candidates);
        Set<UUID> candidateIds = new HashSet<>();
        Set<UUID> selectedIds = new HashSet<>();
        for (int index = 0; index < copiedCandidates.size(); index++) {
            EvidenceItem item = copiedCandidates.get(index);
            candidateIds.add(item.id());
            if (index < maxSelectedItems) {
                selectedIds.add(item.id());
            }
        }

        List<EvidenceDecision> decisions = new ArrayList<>();
        for (EvidenceItem item : List.copyOf(allItems)) {
            String ruleReason = ruleRejections.get(item.id());
            if (ruleReason != null) {
                decisions.add(new EvidenceDecision(
                        item,
                        null,
                        false,
                        ruleReason));
            } else if (selectedIds.contains(item.id())) {
                decisions.add(new EvidenceDecision(
                        item,
                        item.retrievalScore(),
                        true,
                        RULE_FALLBACK_SELECTED));
            } else if (candidateIds.contains(item.id())) {
                decisions.add(new EvidenceDecision(
                        item,
                        item.retrievalScore(),
                        false,
                        RULE_FALLBACK_LIMIT));
            } else {
                throw new IllegalArgumentException(
                        "allItems contains an item without a decision");
            }
        }
        return new EvidenceAnalysisResult(
                batchId,
                EvidenceAnalysisStatus.DEGRADED,
                "Evidence analysis degraded; rule fallback applied.",
                List.of(),
                List.of(),
                List.of(),
                decisions,
                null,
                durationMs,
                failureCode,
                sanitize(errorMessage));
    }

    public EvidenceAnalysisResult empty(
            UUID batchId,
            List<EvidenceItem> allItems,
            Map<UUID, String> ruleRejections,
            long durationMs) {
        List<EvidenceDecision> decisions = new ArrayList<>();
        for (EvidenceItem item : List.copyOf(allItems)) {
            String reason = ruleRejections.get(item.id());
            if (reason == null) {
                throw new IllegalArgumentException(
                        "empty result contains usable evidence");
            }
            decisions.add(new EvidenceDecision(
                    item,
                    null,
                    false,
                    reason));
        }
        return new EvidenceAnalysisResult(
                batchId,
                EvidenceAnalysisStatus.EMPTY,
                "No usable evidence was recalled.",
                List.of(),
                List.of(),
                List.of(),
                decisions,
                null,
                durationMs,
                null,
                null);
    }

    private String sanitize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String stripped = value.strip();
        return stripped.length() <= 256
                ? stripped
                : stripped.substring(0, 256);
    }
}
