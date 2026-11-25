package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.*;
import com.example.demoscope.biz.interview.*;
import com.example.demoscope.common.llm.*;
import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.domain.interview.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class InterviewQuestionTurnBizTest {
    @Test void mainRevisionDoesNotRememberUntilCommit() {
        var orchestrator = mock(InterviewAgentOrchestrator.class);
        var snapshot = snapshot(List.of());
        var context = new AgentPromptContext(snapshot, InterviewAgentTask.generateMainQuestion(snapshot, 1),
                null, null, List.of(), List.of(), QuestionReviewValidatorTest.evidence(List.of()), null);
        var output = InterviewAgentOutput.question(InterviewAgentName.JAVA_SKILL,
                new InterviewAiContracts.GeneratedQuestion("Explain {{template}}", List.of("JAVA"), List.of()), List.of());
        when(orchestrator.prepare(any(), any())).thenReturn(new InterviewAgentOrchestrator.PreparedAgentTurn(context, output));
        try (var executor = new QuestionReviewExecutor(2)) {
            var turn = turn(orchestrator, executor).prepareMain(snapshot, 1);
            assertThat(turn.value().question()).isEqualTo("Explain a thread safe counter");
            verify(orchestrator, never()).rememberPrepared(any(), any(), any());
            turn.afterCommit().accept(snapshot);
            verify(orchestrator, times(1)).rememberPrepared(any(), any(), eq(snapshot));
            turn.afterCommit().accept(snapshot);
            verify(orchestrator, times(1)).rememberPrepared(any(), any(), eq(snapshot));
        }
    }
    @Test void followUpRevisionDoesNotReevaluateAnswerAndHasItsOwnReferences() {
        var orchestrator = mock(InterviewAgentOrchestrator.class);
        var parent = question("Explain HashMap resizing");
        var snapshot = snapshot(List.of(parent));
        var context = new AgentPromptContext(snapshot, InterviewAgentTask.evaluateAnswer(snapshot, parent, "answer"),
                parent, "answer", List.of(), List.of(), QuestionReviewValidatorTest.evidence(List.of()), null);
        var evaluation = new InterviewAiContracts.AnswerEvaluation("internal evaluation", List.of("UNLISTED"),
                InterviewAnswer.Decision.FOLLOW_UP, "Explain {{template}}", "needs detail");
        when(orchestrator.prepare(any(), any())).thenReturn(new InterviewAgentOrchestrator.PreparedAgentTurn(
                context, InterviewAgentOutput.answerEvaluation(InterviewAgentName.INTERVIEWER, evaluation, List.of())));
        try (var executor = new QuestionReviewExecutor(2)) {
            var prepared = turn(orchestrator, executor).prepareAnswer(snapshot, parent, "answer", true);
            assertThat(prepared.value().internalEvaluation()).isEqualTo("internal evaluation");
            assertThat(prepared.value().abilityTags()).containsExactly("UNLISTED");
            assertThat(prepared.questionTags()).containsExactly("JAVA");
            assertThat(prepared.value().followUpQuestion()).isEqualTo("Explain a thread safe counter");
            assertThat(prepared.evidenceIds()).isEmpty();
            verify(orchestrator, times(1)).prepare(any(), any());
            verify(orchestrator, never()).rememberPrepared(any(), any(), any());
        }
    }
    private InterviewQuestionTurnBiz turn(InterviewAgentOrchestrator orchestrator, QuestionReviewExecutor executor) {
        var props = new QuestionReviewProperties();
        var reviewer = new QuestionReviewBiz(props, new QuestionRuleValidator(props),
                new QuestionSimilarity(t -> new float[]{1,0}, props),
                (r,d,e,s,b) -> QuestionReviewValidatorTest.assessment(d.question(), "FOUNDATION", List.of(), List.of()),
                new QuestionReviewValidator(props, i -> false));
        var generator = new QuestionReviewJsonClient((s,u,t) ->
                "{\"question\":\"Explain a thread safe counter\",\"skillTags\":[\"JAVA\"],\"evidenceIds\":[]}");
        return new InterviewQuestionTurnBiz(props, executor, orchestrator, reviewer, generator,
                (r,d,b) -> QuestionReviewValidatorTest.evidence(List.of()), new com.fasterxml.jackson.databind.ObjectMapper());
    }
}
