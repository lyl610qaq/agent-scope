package com.example.demoscope.service.chat;

import com.example.demoscope.biz.chat.PromptContextBuilder;
import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ChatEvidenceTestFixtures {

    private ChatEvidenceTestFixtures() {
    }

    static PromptContextBuilder promptBuilder() {
        return new PromptContextBuilder(new EvidencePromptRenderer());
    }

    static EvidenceAnalysisResult analyzedEvidence(String content) {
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
        return new EvidenceAnalysisResult(
                UUID.randomUUID(),
                EvidenceAnalysisStatus.SUCCESS,
                "selected summary",
                List.of(),
                List.of(),
                List.of(),
                List.of(new EvidenceDecision(
                        selected,
                        0.9,
                        true,
                        "MODEL_SELECTED")),
                "qwen3:8b",
                5,
                null,
                null);
    }
}
