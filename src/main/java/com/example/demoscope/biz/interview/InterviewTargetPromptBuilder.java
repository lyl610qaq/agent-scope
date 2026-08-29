package com.example.demoscope.biz.interview;

import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import java.util.Objects;

public final class InterviewTargetPromptBuilder {

    private final EvidencePromptRenderer evidencePromptRenderer;

    public InterviewTargetPromptBuilder(
            EvidencePromptRenderer evidencePromptRenderer) {
        this.evidencePromptRenderer = Objects.requireNonNull(
                evidencePromptRenderer,
                "evidencePromptRenderer");
    }

    public String targetPrompt(AgentPromptContext context) {
        EvidenceAnalysisResult analysis = requireAnalysis(context);
        return """
                Task: %s
                Direction: %s
                Difficulty: %s
                Main question number: %d
                Current question: %s
                Candidate answer: %s
                Router focus: %s
                Evidence analysis:
                %s
                Transcript:
                %s
                """.formatted(
                context.task().type(),
                context.snapshot().session().direction(),
                context.snapshot().session().difficulty(),
                context.task().mainQuestionNumber(),
                context.currentQuestion() == null
                        ? ""
                        : context.currentQuestion().text(),
                context.candidateAnswer() == null
                        ? ""
                        : context.candidateAnswer(),
                routerFocus(context),
                evidencePromptRenderer.render(analysis),
                InterviewTranscriptRenderer.transcript(context.snapshot()));
    }

    public String scorePrompt(AgentPromptContext context) {
        EvidenceAnalysisResult analysis = requireAnalysis(context);
        String reviewFeedback = context.task().reviewFeedback() == null
                ? "None"
                : context.task().reviewFeedback();
        return """
                Direction: %s
                Difficulty: %s
                Router focus: %s
                Score review feedback:
                %s
                Evidence analysis:
                %s
                Transcript:
                %s
                """.formatted(
                context.snapshot().session().direction(),
                context.snapshot().session().difficulty(),
                routerFocus(context),
                reviewFeedback,
                evidencePromptRenderer.render(analysis),
                InterviewTranscriptRenderer.transcript(context.snapshot()));
    }

    private EvidenceAnalysisResult requireAnalysis(
            AgentPromptContext context) {
        Objects.requireNonNull(context, "context");
        return Objects.requireNonNull(
                context.evidenceAnalysis(),
                "evidenceAnalysis");
    }

    private String routerFocus(AgentPromptContext context) {
        return context.routerDecision() == null
                ? ""
                : context.routerDecision().suggestedFocus();
    }
}
