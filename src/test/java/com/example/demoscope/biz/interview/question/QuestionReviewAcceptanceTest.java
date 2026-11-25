package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.demoscope.biz.interview.*;
import com.example.demoscope.biz.memory.InterviewMemoryContextProvider;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.common.llm.*;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.controller.interview.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.*;
import com.example.demoscope.service.interview.*;
import com.example.demoscope.testsupport.interview.MutableInterviewRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.*;

class QuestionReviewAcceptanceTest {
    private static final String REJECTED = "Do you like Spring";
    private static final String APPROVED = "Explain a thread safe counter";
    private static final String FOLLOW_UP = "Explain the counter under concurrent updates";

    @Test void onlyCommittedReviewedTextCanReachWebSocketAndMemory() throws Exception {
        try (var h = new Harness(false, false)) {
            h.createWebSocket();
            assertThat(h.repository.findActiveByUserId("u").orElseThrow().currentQuestion().orElseThrow().text())
                    .isEqualTo(APPROVED);
            assertThat(h.frames).noneMatch(f -> f.contains(REJECTED));
            assertThat(h.frames).anyMatch(f -> f.contains("delta"));
            assertThat(h.frames).anyMatch(f -> f.contains("snapshot"));
            verify(h.writer, times(1)).write(argThat(s -> s.currentQuestion().orElseThrow().text().equals(APPROVED)), any());
            assertThat(h.evaluations).hasValue(0);
        }
    }
    @Test void rejectionProducesErrorWithoutDraftSnapshotOrMemory() throws Exception {
        try (var h = new Harness(true, false)) {
            h.createWebSocket();
            assertThat(h.repository.findActiveByUserId("u").orElseThrow().questions()).isEmpty();
            assertThat(h.frames).anyMatch(f -> f.contains("error"));
            assertThat(h.frames).noneMatch(f -> f.contains(REJECTED) || f.contains("delta") || f.contains("snapshot"));
            verifyNoInteractions(h.writer);
        }
    }
    @Test void followUpFailureKeepsOriginalWaitingQuestionAndDoesNotRememberCandidate() throws Exception {
        try (var h = new Harness(false, true)) {
            h.createWebSocket();
            var snapshot = h.repository.findActiveByUserId("u").orElseThrow();
            var parent = snapshot.currentQuestion().orElseThrow();
            h.frames.clear();
            h.handler.handleTextMessage(h.socket, new TextMessage(h.json.writeValueAsString(Map.of(
                    "action", "answer", "interviewId", snapshot.session().id().toString(),
                    "questionId", parent.id().toString(), "answer", "candidate answer", "token", "local-token"))));
            var latest = h.repository.findActiveByUserId("u").orElseThrow();
            assertThat(latest.answers()).isEmpty();
            assertThat(latest.currentQuestion().orElseThrow().id()).isEqualTo(parent.id());
            assertThat(latest.currentQuestion().orElseThrow().status()).isEqualTo(InterviewQuestion.Status.WAITING_FOR_ANSWER);
            assertThat(h.frames).noneMatch(f -> f.contains(FOLLOW_UP) || f.contains("delta"));
            assertThat(h.frames).anyMatch(f -> f.contains("error"));
            verify(h.writer, times(1)).write(any(), any());
            assertThat(h.evaluations).hasValue(1);
        }
    }
    @Test void lostCommitNeverWritesMemoryOrStreamsTheUncommittedApprovedQuestion() throws Exception {
        try (var h = new Harness(false, false)) {
            doReturn(false).when(h.repository).addMainQuestion(any(), anyString(), anyLong(), any(), any());
            h.createWebSocket();
            assertThat(h.frames).noneMatch(f -> f.contains(REJECTED) || f.contains(APPROVED));
            assertThat(h.repository.findActiveByUserId("u").orElseThrow().questions()).isEmpty();
            verifyNoInteractions(h.writer);
        }
    }

    private static final class Harness implements AutoCloseable {
        final ObjectMapper json = new ObjectMapper();
        final MutableInterviewRepository repository = spy(new MutableInterviewRepository());
        final InterviewMemoryWriter writer = mock(InterviewMemoryWriter.class);
        final QuestionReviewExecutor executor = new QuestionReviewExecutor(2);
        final List<String> frames = new ArrayList<>();
        final AtomicInteger evaluations = new AtomicInteger();
        final WebSocketSession socket = mock(WebSocketSession.class);
        final InterviewWebSocketHandler handler;

        Harness(boolean rejectAll, boolean rejectFollowUp) throws Exception {
            var router = mock(InterviewRouterAgent.class);
            when(router.route(any())).thenReturn(new RouterDecision(InterviewAgentName.JAVA_SKILL,
                    "technical task", 1.0, "mechanism", List.of()));
            var planner = mock(InterviewRagPlannerAgent.class);
            when(planner.plan(any())).thenReturn(new RagQueryPlan(List.of(new RagQueryPlan.Query(
                    "Java question", 1, List.of(), "question grounding", "technical_reference"))));
            var rag = mock(InterviewEvidenceProvider.class);
            when(rag.retrieve(any(RagQueryPlan.class), anyInt())).thenReturn(List.of());
            var evidence = mock(EvidenceAnalysisPipeline.class);
            when(evidence.analyze(any())).thenReturn(QuestionReviewValidatorTest.evidence(List.of()));
            var memories = mock(InterviewMemoryContextProvider.class);
            when(memories.shortTerm(any())).thenReturn(List.of());
            when(memories.longTerm(any())).thenReturn(List.of());
            var manager = mock(InterviewMemoryManagerAgent.class);
            when(manager.decide(any(), any())).thenReturn(new MemoryWriteDecision(List.of("committed"), List.of(), "after commit"));
            InterviewTargetAgent target = new InterviewTargetAgent() {
                public InterviewAgentName name() { return InterviewAgentName.JAVA_SKILL; }
                public InterviewAgentOutput run(AgentPromptContext context) {
                    if (context.task().type() == InterviewAgentTask.Type.GENERATE_MAIN_QUESTION) {
                        ToolCallContextHolder.current().eventSink().started("search_component_evidence", REJECTED);
                        return InterviewAgentOutput.question(name(),
                                new GeneratedQuestion(REJECTED, List.of("JAVA"), List.of()), List.of());
                    }
                    evaluations.incrementAndGet();
                    return InterviewAgentOutput.answerEvaluation(name(), new AnswerEvaluation("evaluation",
                            List.of("JAVA"), InterviewAnswer.Decision.FOLLOW_UP, FOLLOW_UP, "deepen"), List.of());
                }
            };
            var orchestrator = new InterviewAgentOrchestrator(router, planner, rag, evidence, new InterviewEvidenceMapper(),
                    memories, manager, writer, List.of(target), 6);
            var properties = new QuestionReviewProperties();
            QuestionReviewAgent agent = (r,d,e,s,b) -> {
                if (rejectAll || (rejectFollowUp && r.type() == InterviewQuestion.Type.FOLLOW_UP))
                    return new QuestionReviewAssessment(QuestionReviewResult.decision(QuestionReviewResult.Verdict.REJECT,
                            com.example.demoscope.constant.interview.QuestionReviewCode.REJECTED), "JAVA",
                            QuestionReviewAssessment.TaskType.EXPLAIN, List.of("counter"), d.question(),
                            QuestionReviewAssessment.EvidenceClass.FOUNDATION, List.of(), List.of(), false, true);
                var correct = QuestionReviewValidatorTest.assessment(d.question(), "FOUNDATION", List.of(), List.of());
                return d.question().equals(REJECTED)
                        ? new QuestionReviewAssessment(correct.result(), "PERSONAL_PREFERENCE", correct.taskType(),
                            List.of("preference"), d.question(), correct.evidenceClass(), List.of(), List.of(), false, true)
                        : correct;
            };
            var review = new QuestionReviewBiz(properties, new QuestionRuleValidator(properties),
                    new QuestionSimilarity(t -> new float[]{1,0}, properties), agent,
                    new QuestionReviewValidator(properties, i -> false));
            var generator = new QuestionReviewJsonClient((s,u,t) ->
                    "{\"question\":\"Explain a thread safe counter\",\"skillTags\":[\"JAVA\"],\"evidenceIds\":[]}");
            var turn = new InterviewQuestionTurnBiz(properties, executor, orchestrator, review, generator,
                    (r,d,b) -> QuestionReviewValidatorTest.evidence(List.of()), json);
            var service = new InterviewService(repository, turn, mock(InterviewReportGenerator.class),
                    Clock.systemUTC(), UUID::randomUUID, 5, 2);
            var provider = mock(InterviewUserProvider.class);
            when(provider.requireUserId(any(), any())).thenReturn("u");
            handler = new InterviewWebSocketHandler(new InterviewStreamingFacade(service, new InterviewStreamTextRenderer()),
                    provider, new InterviewResponseMapper(), json, Clock.systemUTC());
            when(socket.isOpen()).thenReturn(true);
            doAnswer(invocation -> { frames.add(((TextMessage) invocation.getArgument(0)).getPayload()); return null; })
                    .when(socket).sendMessage(any(WebSocketMessage.class));
        }
        void createWebSocket() throws Exception {
            handler.handleTextMessage(socket, new TextMessage(
                    "{\"action\":\"create\",\"direction\":\"JAVA_BACKEND\",\"difficulty\":\"MIDDLE\",\"token\":\"local-token\"}"));
        }
        public void close() { executor.close(); }
    }
}
