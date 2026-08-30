package com.example.demoscope.biz.interview;

import com.example.demoscope.biz.interview.AgentPromptContext;
import com.example.demoscope.biz.interview.InterviewAgentName;
import com.example.demoscope.biz.interview.InterviewAgentOrchestrator;
import com.example.demoscope.biz.interview.InterviewAgentOutput;
import com.example.demoscope.biz.interview.InterviewMemoryManagerAgent;
import com.example.demoscope.biz.interview.InterviewRagPlannerAgent;
import com.example.demoscope.biz.interview.InterviewRouterAgent;
import com.example.demoscope.biz.interview.InterviewTargetAgent;
import com.example.demoscope.biz.interview.MemoryWriteDecision;
import com.example.demoscope.biz.interview.RagQueryPlan;
import com.example.demoscope.biz.interview.RouterDecision;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.biz.memory.InterviewMemoryContextProvider;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPromptBuilder;
import com.example.demoscope.biz.evidence.EvidenceAnalysisResponseValidator;
import com.example.demoscope.biz.evidence.EvidenceNormalizer;
import com.example.demoscope.biz.evidence.EvidenceResultAssembler;
import com.example.demoscope.biz.evidence.RuleBasedEvidenceFilter;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisSettings;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.example.demoscope.domain.interview.InterviewMemoryWriter;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.domain.interview.InterviewAiContracts;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.domain.rag.SemanticQuery;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.LongTermMemoryCandidate;
import com.example.demoscope.domain.memory.LongTermMemoryRepository;
import com.example.demoscope.testsupport.memory.EmptyShortTermMemoryStore;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

class InterviewAgentOrchestratorTest {

    private FakeRouter router;
    private FakePlanner planner;
    private FakeEvidenceProvider evidenceProvider;
    private FakeMemoryProvider memoryProvider;
    private FakeMemoryManager memoryManager;
    private FakeMemoryWriter memoryWriter;
    private RecordingEvidenceModel analysisModel;
    private RecordingEvidenceRecorder analysisRecorder;
    private Map<InterviewAgentName, FakeTarget> targets;
    private InterviewAgentOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        router = new FakeRouter();
        planner = new FakePlanner();
        evidenceProvider = new FakeEvidenceProvider();
        memoryProvider = new FakeMemoryProvider();
        memoryManager = new FakeMemoryManager();
        memoryWriter = new FakeMemoryWriter();
        ObjectMapper objectMapper = new ObjectMapper();
        analysisModel = new RecordingEvidenceModel(objectMapper);
        analysisRecorder = new RecordingEvidenceRecorder();
        EvidenceAnalysisSettings settings = new EvidenceAnalysisSettings(
                true,
                20,
                3000,
                8,
                0.55);
        EvidenceAnalysisPipeline analysisPipeline =
                new EvidenceAnalysisPipeline(
                        analysisModel,
                        analysisRecorder,
                        new EvidenceNormalizer(UUID::randomUUID),
                        new RuleBasedEvidenceFilter(),
                        new EvidenceAnalysisPromptBuilder(
                                objectMapper,
                                settings.maxItemCharacters()),
                        new EvidenceAnalysisResponseValidator(
                                objectMapper,
                                settings.minRelevanceScore(),
                                settings.maxSelectedItems()),
                        new EvidenceResultAssembler(
                                settings.maxSelectedItems()),
                        settings,
                        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                        UUID::randomUUID);
        targets = new EnumMap<>(InterviewAgentName.class);
        for (InterviewAgentName name : InterviewAgentName.values()) {
            targets.put(name, new FakeTarget(name));
        }
        orchestrator = new InterviewAgentOrchestrator(
                router,
                planner,
                evidenceProvider,
                analysisPipeline,
                new InterviewEvidenceMapper(),
                memoryProvider,
                memoryManager,
                memoryWriter,
                List.copyOf(targets.values()),
                6);
    }

    @Test
    void routesQuestionTaskToSelectedTargetWithPlannedEvidenceAndMemoryWrite() {
        router.nextAgent = InterviewAgentName.PROJECT;
        targets.get(InterviewAgentName.PROJECT).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.PROJECT,
                        generated("Project question"),
                        List.of("doc-1")));

        InterviewAiContracts.GeneratedQuestion question =
                orchestrator.generateQuestion(snapshot(), 1);

        assertEquals("Project question", question.question());
        assertEquals(InterviewAgentName.PROJECT, targets.get(InterviewAgentName.PROJECT).lastContext.routerDecision().nextAgent());
        assertEquals(List.of("doc-1"), targets.get(InterviewAgentName.PROJECT).lastContext.evidenceAnalysis().selectedEvidence().stream()
                .map(item -> item.sourceRef())
                .toList());
        assertEquals(1, analysisModel.requests.size());
        assertEquals(
                EvidenceAnalysisStatus.SUCCESS,
                targets.get(InterviewAgentName.PROJECT)
                        .lastContext.evidenceAnalysis().status());
        assertEquals(1, memoryWriter.writes.size());
    }

    @Test
    void usesInterviewBusinessMetadataAndRoundZero() {
        InterviewSnapshot snapshot = snapshot();
        InterviewQuestion question = snapshot.questions().get(0);
        router.nextAgent = InterviewAgentName.INTERVIEWER;
        targets.get(InterviewAgentName.INTERVIEWER).outputs.add(
                InterviewAgentOutput.answerEvaluation(
                        InterviewAgentName.INTERVIEWER,
                        evaluation(),
                        List.of("doc-1")));

        orchestrator.evaluateAnswer(snapshot, question, "candidate answer");

        EvidenceAnalysisRecord record = analysisRecorder.records.get(0);
        assertEquals("user-42", record.command().userId());
        assertEquals("INTERVIEW", record.command().businessType());
        assertEquals(
                snapshot.session().id().toString(),
                record.command().businessId());
        assertEquals(0, record.command().agentRound());
        assertTrue(record.command().queryText().contains("Explain HashMap"));
        assertTrue(record.command().queryText().contains("candidate answer"));
    }

    @Test
    void forwardsCurrentRequestEventSinkToEvidenceAnalysis() {
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Question"),
                        List.of("doc-1")));
        List<String> events = new ArrayList<>();
        ToolCallEventSink eventSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
            }

            @Override
            public void finished(
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
            }

            @Override
            public void started(
                    UUID batchId,
                    int round,
                    int sourceCount,
                    int itemCount) {
                events.add(
                        "started:" + round + ":" + sourceCount + ":" + itemCount);
            }

            @Override
            public void completed(
                    UUID batchId,
                    int selectedCount,
                    int conflictCount,
                    long durationMs) {
                events.add(
                        "completed:" + selectedCount + ":" + conflictCount);
            }
        };

        ToolCallContextHolder.runWithContext(
                new ToolCallContext(
                        "user-42",
                        "conversation-1",
                        "INTERVIEW",
                        "business-1",
                        eventSink),
                () -> orchestrator.generateQuestion(snapshot(), 1));

        assertEquals(
                List.of("started:0:1:1", "completed:1:0"),
                events);
    }

    @Test
    void emptyRecallProducesEmptyAnalysisAudit() {
        evidenceProvider.empty = true;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Question"),
                        List.of()));

        orchestrator.generateQuestion(snapshot(), 1);

        assertEquals(0, analysisModel.requests.size());
        assertEquals(
                EvidenceAnalysisStatus.EMPTY,
                analysisRecorder.records.get(0).result().status());
        assertEquals(
                EvidenceAnalysisStatus.EMPTY,
                targets.get(InterviewAgentName.JAVA_SKILL)
                        .lastContext.evidenceAnalysis().status());
    }

    @Test
    void analysisFailureDegradesBeforeTargetAgent() {
        analysisModel.fail = true;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Fallback question"),
                        List.of()));

        orchestrator.generateQuestion(snapshot(), 1);

        assertEquals(
                EvidenceAnalysisStatus.DEGRADED,
                targets.get(InterviewAgentName.JAVA_SKILL)
                        .lastContext.evidenceAnalysis().status());
        assertEquals(
                EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                targets.get(InterviewAgentName.JAVA_SKILL)
                        .lastContext.evidenceAnalysis().failureCode());
    }

    @Test
    void routerFailureFallsBackToTaskDefaultAgent() {
        router.fail = true;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Java question"),
                        List.of()));

        InterviewAiContracts.GeneratedQuestion question =
                orchestrator.generateQuestion(snapshot(), 1);

        assertEquals("Java question", question.question());
        assertEquals(1, targets.get(InterviewAgentName.JAVA_SKILL).calls);
    }

    @Test
    void illegalRouterTargetFallsBackToTaskDefaultAgent() {
        router.nextAgent = InterviewAgentName.SCORE;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Java question"),
                        List.of()));

        orchestrator.generateQuestion(snapshot(), 1);

        assertEquals(1, targets.get(InterviewAgentName.JAVA_SKILL).calls);
        assertEquals(0, targets.get(InterviewAgentName.SCORE).calls);
    }

    @Test
    void plannerFailureUsesFallbackEvidenceRetrieval() {
        planner.fail = true;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Fallback evidence question"),
                        List.of()));

        orchestrator.generateQuestion(snapshot(), 1);

        assertEquals(1, evidenceProvider.stringQueries.size());
        assertEquals(0, evidenceProvider.plannedCalls);
    }

    @Test
    void targetFailurePropagatesAndDoesNotWriteMemory() {
        targets.get(InterviewAgentName.JAVA_SKILL).fail = true;

        assertThrows(
                IllegalStateException.class,
                () -> orchestrator.generateQuestion(snapshot(), 1));
        assertEquals(0, memoryWriter.writes.size());
        assertEquals(1, analysisRecorder.records.size());
    }

    @Test
    void memoryManagerFailureDoesNotBlockSuccessfulTarget() {
        memoryManager.fail = true;
        targets.get(InterviewAgentName.JAVA_SKILL).outputs.add(
                InterviewAgentOutput.question(
                        InterviewAgentName.JAVA_SKILL,
                        generated("Question"),
                        List.of()));

        InterviewAiContracts.GeneratedQuestion question =
                orchestrator.generateQuestion(snapshot(), 1);

        assertEquals("Question", question.question());
        assertEquals(0, memoryWriter.writes.size());
    }

    @Test
    void reportTaskAllowsOnlyScoreAgent() {
        router.nextAgent = InterviewAgentName.PROJECT;
        targets.get(InterviewAgentName.SCORE).outputs.add(
                InterviewAgentOutput.report(
                        InterviewAgentName.SCORE,
                        report(),
                        List.of()));

        InterviewAiContracts.ReportDraft report =
                orchestrator.generateReport(snapshot());

        assertEquals(80, report.overallScore());
        assertEquals(1, targets.get(InterviewAgentName.SCORE).calls);
        assertEquals(0, targets.get(InterviewAgentName.PROJECT).calls);
    }

    private InterviewAiContracts.GeneratedQuestion generated(String text) {
        return new InterviewAiContracts.GeneratedQuestion(
                text,
                List.of("JAVA"),
                List.of());
    }

    private InterviewAiContracts.ReportDraft report() {
        return new InterviewAiContracts.ReportDraft(
                80,
                new InterviewAiContracts.ScoreBreakdown(80, 80, 80, 80, 80, 80),
                List.of("clear"),
                List.of("depth"),
                List.of("practice"));
    }

    private InterviewAiContracts.AnswerEvaluation evaluation() {
        return new InterviewAiContracts.AnswerEvaluation(
                "good answer",
                List.of("JAVA"),
                com.example.demoscope.domain.interview.InterviewAnswer.Decision
                        .NEXT_MAIN_QUESTION,
                null,
                "complete");
    }

    private InterviewSnapshot snapshot() {
        UUID interviewId = UUID.fromString(
                "00000000-0000-0000-0000-000000000901");
        UUID questionId = UUID.fromString(
                "00000000-0000-0000-0000-000000000902");
        InterviewQuestion question = InterviewQuestion.main(
                questionId,
                interviewId,
                1,
                "Explain HashMap",
                List.of("JAVA"),
                List.of(),
                Instant.EPOCH);
        InterviewSession session = new InterviewSession(
                interviewId,
                "user-42",
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                InterviewSession.Status.IN_PROGRESS,
                1,
                questionId,
                0,
                1,
                Instant.EPOCH,
                Instant.EPOCH,
                null);
        return new InterviewSnapshot(session, List.of(question), List.of(), null);
    }

    private static final class FakeRouter implements InterviewRouterAgent {

        private InterviewAgentName nextAgent = InterviewAgentName.JAVA_SKILL;
        private boolean fail;

        @Override
        public RouterDecision route(AgentPromptContext context) {
            if (fail) {
                throw new IllegalStateException("router failed");
            }
            return new RouterDecision(
                    nextAgent,
                    "route",
                    0.8,
                    "focus",
                    List.of());
        }
    }

    private static final class FakePlanner implements InterviewRagPlannerAgent {

        private boolean fail;

        @Override
        public RagQueryPlan plan(AgentPromptContext context) {
            if (fail) {
                throw new IllegalStateException("planner failed");
            }
            return new RagQueryPlan(List.of(
                    new RagQueryPlan.Query(
                            "planned query",
                            1,
                            List.of("java"),
                            "purpose",
                            "reference")));
        }
    }

    private static final class FakeEvidenceProvider
            extends InterviewEvidenceProvider {

        private int plannedCalls;
        private final List<String> stringQueries = new ArrayList<>();
        private boolean empty;

        private FakeEvidenceProvider() {
            super(input -> new float[] {0.1f}, query -> List.of());
        }

        @Override
        public List<KnowledgeChunk> retrieve(RagQueryPlan plan, int maxEvidence) {
            plannedCalls++;
            return empty
                    ? List.of()
                    : List.of(new KnowledgeChunk("doc-1", "evidence"));
        }

        @Override
        public List<KnowledgeChunk> retrieve(String query) {
            stringQueries.add(query);
            return List.of(new KnowledgeChunk("fallback", "evidence"));
        }
    }

    private static final class FakeMemoryProvider
            extends InterviewMemoryContextProvider {

        private FakeMemoryProvider() {
            super(
                    new EmptyShortTermMemoryStore(),
                    new LongTermMemoryRepository() {
                        @Override
                        public List<LongTermMemory> findRelevant(
                                String userId,
                                SemanticQuery query) {
                            return List.of();
                        }

                        @Override
                        public void save(
                                String userId,
                                String conversationId,
                                LongTermMemoryCandidate candidate) {
                        }
                    },
                    input -> new float[] {0.1f},
                    java.time.Clock.systemUTC(),
                    3);
        }
    }

    private static final class FakeMemoryManager
            implements InterviewMemoryManagerAgent {

        private boolean fail;

        @Override
        public MemoryWriteDecision decide(
                AgentPromptContext context,
                InterviewAgentOutput output) {
            if (fail) {
                throw new IllegalStateException("memory failed");
            }
            return new MemoryWriteDecision(
                    List.of("short"),
                    List.of(),
                    "reason");
        }
    }

    private static final class FakeMemoryWriter implements InterviewMemoryWriter {

        private final List<MemoryWriteDecision> writes = new ArrayList<>();

        @Override
        public void write(InterviewSnapshot snapshot, MemoryWriteDecision decision) {
            writes.add(decision);
        }
    }

    private static final class FakeTarget implements InterviewTargetAgent {

        private final InterviewAgentName name;
        private final Queue<InterviewAgentOutput> outputs = new ArrayDeque<>();
        private boolean fail;
        private int calls;
        private AgentPromptContext lastContext;

        private FakeTarget(InterviewAgentName name) {
            this.name = name;
        }

        @Override
        public InterviewAgentName name() {
            return name;
        }

        @Override
        public InterviewAgentOutput run(AgentPromptContext context) {
            calls++;
            lastContext = context;
            if (fail) {
                throw new IllegalStateException("target failed");
            }
            return outputs.remove();
        }
    }

    private static final class RecordingEvidenceRecorder
            implements EvidenceAnalysisRecorder {

        private final List<EvidenceAnalysisRecord> records =
                new ArrayList<>();

        @Override
        public void record(EvidenceAnalysisRecord record) {
            records.add(record);
        }
    }

    private static final class RecordingEvidenceModel
            implements EvidenceAnalysisModel {

        private final ObjectMapper objectMapper;
        private final List<EvidenceModelRequest> requests =
                new ArrayList<>();
        private boolean fail;

        private RecordingEvidenceModel(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        @Override
        public EvidenceModelResponse analyze(EvidenceModelRequest request) {
            requests.add(request);
            if (fail) {
                throw new EvidenceAnalysisModelException(
                        EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                        "timed out");
            }
            ObjectNode root = objectMapper.createObjectNode();
            root.put("summary", "summary");
            root.putArray("keyFacts");
            root.putArray("conflicts");
            root.putArray("gaps");
            var assessments = root.putArray("evidenceAssessments");
            var selected = root.putArray("selectedEvidenceIds");
            var rejected = root.putArray("rejectedEvidence");
            for (int index = 0; index < request.evidence().size(); index++) {
                UUID id = request.evidence().get(index).id();
                ObjectNode assessment = assessments.addObject();
                assessment.put("evidenceId", id.toString());
                assessment.put("relevanceScore", index == 0 ? 0.9 : 0.1);
                if (index == 0) {
                    selected.add(id.toString());
                } else {
                    ObjectNode rejection = rejected.addObject();
                    rejection.put("evidenceId", id.toString());
                    rejection.put("reason", "MODEL_NOT_RELEVANT");
                }
            }
            return new EvidenceModelResponse(
                    "qwen3:8b",
                    "response-1",
                    root.toString(),
                    10,
                    5,
                    15,
                    "{}");
        }
    }
}
