package com.example.demoscope.biz.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.interview.InterviewAnswer;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InterviewTargetPromptBuilderTest {

    private final InterviewTargetPromptBuilder builder =
            new InterviewTargetPromptBuilder(new EvidencePromptRenderer());

    @Test
    void targetPromptContainsAnalysisAndOnlySelectedRawEvidence() {
        String prompt = builder.targetPrompt(context(
                InterviewAgentTask.generateMainQuestion(snapshot(), 2),
                analysis(
                        EvidenceAnalysisStatus.SUCCESS,
                        "selected evidence",
                        "rejected evidence",
                        null)));

        assertThat(prompt)
                .contains(
                        "Evidence analysis:",
                        "selected evidence",
                        "Transcript:",
                        "GENERATE_MAIN_QUESTION")
                .doesNotContain("rejected evidence");
    }

    @Test
    void scorePromptPreservesReviewFeedbackAndUsesAnalyzedEvidence() {
        String prompt = builder.scorePrompt(context(
                InterviewAgentTask.generateReport(
                        snapshot(),
                        "review feedback"),
                analysis(
                        EvidenceAnalysisStatus.SUCCESS,
                        "selected evidence",
                        "rejected evidence",
                        null)));

        assertThat(prompt)
                .contains(
                        "Score review feedback:",
                        "review feedback",
                        "Evidence analysis:",
                        "selected evidence")
                .doesNotContain("rejected evidence");
    }

    @Test
    void degradedPromptShowsFailureAndRuleSelectedEvidence() {
        String prompt = builder.targetPrompt(context(
                InterviewAgentTask.evaluateAnswer(
                        snapshot(),
                        snapshot().questions().get(0),
                        "candidate answer"),
                analysis(
                        EvidenceAnalysisStatus.DEGRADED,
                        "fallback evidence",
                        "rejected evidence",
                        EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT)));

        assertThat(prompt)
                .contains(
                        "analysisDegraded=true",
                        "OLLAMA_TIMEOUT",
                        "fallback evidence")
                .doesNotContain("rejected evidence");
    }

    private AgentPromptContext context(
            InterviewAgentTask task,
            EvidenceAnalysisResult analysis) {
        return new AgentPromptContext(
                snapshot(),
                task,
                snapshot().questions().get(0),
                "candidate answer",
                List.of(),
                List.of(),
                analysis,
                new RouterDecision(
                        task.defaultAgent(),
                        "route",
                        1.0,
                        "collections",
                        List.of()));
    }

    private EvidenceAnalysisResult analysis(
            EvidenceAnalysisStatus status,
            String selectedContent,
            String rejectedContent,
            EvidenceAnalysisFailureCode failureCode) {
        EvidenceItem selected = evidence(
                "00000000-0000-0000-0000-000000000711",
                "selected",
                selectedContent,
                'a');
        EvidenceItem rejected = evidence(
                "00000000-0000-0000-0000-000000000712",
                "rejected",
                rejectedContent,
                'b');
        return new EvidenceAnalysisResult(
                UUID.randomUUID(),
                status,
                status == EvidenceAnalysisStatus.SUCCESS
                        ? "summary"
                        : "",
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new EvidenceDecision(
                                selected,
                                0.9,
                                true,
                                status == EvidenceAnalysisStatus.SUCCESS
                                        ? "MODEL_SELECTED"
                                        : "RULE_FALLBACK_SELECTED"),
                        new EvidenceDecision(
                                rejected,
                                0.1,
                                false,
                                "NOT_RELEVANT")),
                status == EvidenceAnalysisStatus.SUCCESS
                        ? "qwen3:8b"
                        : null,
                5,
                failureCode,
                failureCode == null ? null : "analysis failed");
    }

    private EvidenceItem evidence(
            String id,
            String ref,
            String content,
            char hash) {
        return new EvidenceItem(
                UUID.fromString(id),
                EvidenceSourceType.RAG,
                ref,
                ref,
                content,
                Map.of("origin", "interview_pre_retrieval"),
                String.valueOf(hash).repeat(64),
                1,
                null);
    }

    private InterviewSnapshot snapshot() {
        UUID interviewId = UUID.fromString(
                "00000000-0000-0000-0000-000000000701");
        UUID questionId = UUID.fromString(
                "00000000-0000-0000-0000-000000000702");
        InterviewQuestion question = InterviewQuestion.main(
                questionId,
                interviewId,
                1,
                "Explain HashMap",
                List.of("JAVA"),
                List.of("doc-1"),
                Instant.EPOCH);
        InterviewSession session = new InterviewSession(
                interviewId,
                "user-42",
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                InterviewSession.Status.SCORING_PENDING,
                1,
                questionId,
                1,
                1,
                Instant.EPOCH,
                Instant.EPOCH,
                null);
        InterviewAnswer answer = new InterviewAnswer(
                UUID.fromString(
                        "00000000-0000-0000-0000-000000000703"),
                interviewId,
                questionId,
                "candidate answer",
                "internal evaluation",
                List.of("JAVA"),
                InterviewAnswer.Decision.NEXT_MAIN_QUESTION,
                "complete",
                Instant.EPOCH);
        return new InterviewSnapshot(
                session,
                List.of(question),
                List.of(answer),
                null);
    }
}
