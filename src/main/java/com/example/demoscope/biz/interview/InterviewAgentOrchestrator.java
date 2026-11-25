package com.example.demoscope.biz.interview;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.memory.InterviewMemoryContextProvider;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.common.llm.QuestionReviewBudgetContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.interview.InterviewAiContracts;
import com.example.demoscope.domain.interview.InterviewMemoryWriter;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.rag.KnowledgeChunk;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InterviewAgentOrchestrator {

    private static final Logger log =
            LoggerFactory.getLogger(InterviewAgentOrchestrator.class);

    private final InterviewRouterAgent routerAgent;
    private final InterviewRagPlannerAgent plannerAgent;
    private final InterviewEvidenceProvider evidenceProvider;
    private final EvidenceAnalysisPipeline evidenceAnalysisPipeline;
    private final InterviewEvidenceMapper evidenceMapper;
    private final InterviewMemoryContextProvider memoryContextProvider;
    private final InterviewMemoryManagerAgent memoryManagerAgent;
    private final InterviewMemoryWriter memoryWriter;
    private final Map<InterviewAgentName, InterviewTargetAgent> targetAgents;
    private final int maxEvidence;

    public InterviewAgentOrchestrator(
            InterviewRouterAgent routerAgent,
            InterviewRagPlannerAgent plannerAgent,
            InterviewEvidenceProvider evidenceProvider,
            EvidenceAnalysisPipeline evidenceAnalysisPipeline,
            InterviewEvidenceMapper evidenceMapper,
            InterviewMemoryContextProvider memoryContextProvider,
            InterviewMemoryManagerAgent memoryManagerAgent,
            InterviewMemoryWriter memoryWriter,
            List<InterviewTargetAgent> targetAgents,
            int maxEvidence) {
        this.routerAgent = routerAgent;
        this.plannerAgent = plannerAgent;
        this.evidenceProvider = evidenceProvider;
        this.evidenceAnalysisPipeline = evidenceAnalysisPipeline;
        this.evidenceMapper = evidenceMapper;
        this.memoryContextProvider = memoryContextProvider;
        this.memoryManagerAgent = memoryManagerAgent;
        this.memoryWriter = memoryWriter;
        this.targetAgents = targetAgents.stream()
                .collect(Collectors.toUnmodifiableMap(
                        InterviewTargetAgent::name,
                        Function.identity()));
        this.maxEvidence = Math.max(1, maxEvidence);
    }

    public InterviewAiContracts.GeneratedQuestion generateQuestion(
            InterviewSnapshot snapshot,
            int mainQuestionNumber) {
        InterviewAgentOutput output = run(
                snapshot,
                InterviewAgentTask.generateMainQuestion(
                        snapshot,
                        mainQuestionNumber));
        return output.generatedQuestion();
    }

    public InterviewAiContracts.AnswerEvaluation evaluateAnswer(
            InterviewSnapshot snapshot,
            InterviewQuestion question,
            String candidateAnswer) {
        InterviewAgentOutput output = run(
                snapshot,
                InterviewAgentTask.evaluateAnswer(
                        snapshot,
                        question,
                        candidateAnswer));
        return output.answerEvaluation();
    }

    public InterviewAiContracts.ReportDraft generateReport(
            InterviewSnapshot snapshot) {
        return generateReport(snapshot, null);
    }

    public InterviewAiContracts.ReportDraft generateReport(
            InterviewSnapshot snapshot,
            String reviewFeedback) {
        InterviewAgentOutput output = run(
                snapshot,
                InterviewAgentTask.generateReport(snapshot, reviewFeedback));
        return output.reportDraft();
    }

    private InterviewAgentOutput run(
            InterviewSnapshot snapshot,
            InterviewAgentTask task) {
        var prepared = prepare(snapshot, task);
        remember(prepared.context(), prepared.output());
        return prepared.output();
    }

    public record PreparedAgentTurn(AgentPromptContext context, InterviewAgentOutput output) {}

    public PreparedAgentTurn prepare(InterviewSnapshot snapshot, InterviewAgentTask task) {
        QuestionReviewBudgetContext.check();
        AgentPromptContext baseContext = new AgentPromptContext(
                snapshot,
                task,
                task.currentQuestion(),
                task.candidateAnswer(),
                safeShortTerm(snapshot),
                safeLongTerm(snapshot),
                null,
                null);
        RouterDecision decision = route(baseContext, task);
        QuestionReviewBudgetContext.check();
        AgentPromptContext routedContext =
                baseContext.withRouterDecision(decision);
        List<KnowledgeChunk> evidence = retrieveEvidence(
                snapshot,
                routedContext,
                task);
        QuestionReviewBudgetContext.check();
        EvidenceAnalysisResult analysis = evidenceAnalysisPipeline.analyze(
                new EvidenceAnalysisCommand(
                        snapshot.session().userId(),
                        snapshot.session().id().toString(),
                        "INTERVIEW",
                        snapshot.session().id().toString(),
                        0,
                        analysisQuery(snapshot, task),
                        evidenceMapper.map(evidence),
                        ToolCallContextHolder.current().eventSink()));
        AgentPromptContext targetContext =
                routedContext.withEvidenceAnalysis(analysis);
        InterviewTargetAgent target = targetAgents.get(decision.nextAgent());
        if (target == null) {
            throw new IllegalStateException(
                    "No interview target agent registered: "
                            + decision.nextAgent());
        }
        QuestionReviewBudgetContext.check();
        InterviewAgentOutput output = task.type() == InterviewAgentTask.Type.GENERATE_MAIN_QUESTION
                ? QuestionReviewBudgetContext.draft(() -> target.run(targetContext))
                : target.run(targetContext);
        QuestionReviewBudgetContext.check();
        return new PreparedAgentTurn(targetContext.withEvidenceAnalysis(
                QuestionReviewBudgetContext.augment(analysis)), output);
    }

    public void rememberPrepared(AgentPromptContext context, InterviewAgentOutput output,
            InterviewSnapshot committed) {
        var updated = new AgentPromptContext(committed, context.task(), context.currentQuestion(),
                context.candidateAnswer(), context.shortTermMemory(), context.longTermMemory(),
                context.evidenceAnalysis(), context.routerDecision());
        remember(updated, output);
    }

    private RouterDecision route(
            AgentPromptContext context,
            InterviewAgentTask task) {
        QuestionReviewBudgetContext.check();
        try {
            RouterDecision decision = routerAgent.route(context);
            if (task.allowedAgents().contains(decision.nextAgent())) {
                return decision;
            }
            log.warn("Interview router selected disallowed agent");
        } catch (RuntimeException exception) {
            QuestionReviewBudgetContext.check();
            log.warn("Interview router failed");
        }
        return new RouterDecision(
                task.defaultAgent(),
                "fallback to default agent",
                0.0,
                "default interview flow",
                List.of());
    }

    private List<KnowledgeChunk> retrieveEvidence(
            InterviewSnapshot snapshot,
            AgentPromptContext context,
            InterviewAgentTask task) {
        QuestionReviewBudgetContext.check();
        try {
            RagQueryPlan plan = plannerAgent.plan(context);
            QuestionReviewBudgetContext.check();
            return evidenceProvider.retrieve(plan, maxEvidence);
        } catch (RuntimeException exception) {
            QuestionReviewBudgetContext.check();
            log.warn("Interview RAG planner failed");
            try {
                return evidenceProvider.retrieve(fallbackQuery(snapshot, task));
            } catch (RuntimeException retrievalException) {
                log.warn("Interview fallback evidence retrieval failed");
                return List.of();
            }
        }
    }

    private void remember(
            AgentPromptContext context,
            InterviewAgentOutput output) {
        try {
            MemoryWriteDecision decision =
                    memoryManagerAgent.decide(context, output);
            QuestionReviewBudgetContext.check();
            memoryWriter.write(context.snapshot(), decision);
        } catch (RuntimeException exception) {
            log.warn("Interview memory manager failed");
        }
    }

    private List<MemoryTurn> safeShortTerm(InterviewSnapshot snapshot) {
        QuestionReviewBudgetContext.check();
        try {
            return memoryContextProvider.shortTerm(snapshot);
        } catch (RuntimeException exception) {
            QuestionReviewBudgetContext.check();
            log.warn("Interview short-term memory context failed");
            return List.of();
        }
    }

    private List<LongTermMemory> safeLongTerm(InterviewSnapshot snapshot) {
        QuestionReviewBudgetContext.check();
        try {
            return memoryContextProvider.longTerm(snapshot);
        } catch (RuntimeException exception) {
            QuestionReviewBudgetContext.check();
            log.warn("Interview long-term memory context failed");
            return List.of();
        }
    }

    private String fallbackQuery(
            InterviewSnapshot snapshot,
            InterviewAgentTask task) {
        Objects.requireNonNull(snapshot, "snapshot");
        return switch (task.type()) {
            case GENERATE_MAIN_QUESTION -> "Java backend "
                    + snapshot.session().difficulty()
                    + " interview question "
                    + task.mainQuestionNumber();
            case EVALUATE_ANSWER -> task.currentQuestion().text()
                    + " "
                    + task.candidateAnswer();
            case GENERATE_REPORT -> "Java backend interview scoring transcript";
        };
    }

    private String analysisQuery(
            InterviewSnapshot snapshot,
            InterviewAgentTask task) {
        return switch (task.type()) {
            case GENERATE_MAIN_QUESTION -> "Analyze recalled evidence for "
                    + "Java backend interview question generation. "
                    + "direction=" + snapshot.session().direction()
                    + ", difficulty=" + snapshot.session().difficulty()
                    + ", mainQuestionNumber="
                    + task.mainQuestionNumber();
            case EVALUATE_ANSWER -> "Analyze recalled evidence for answer "
                    + "evaluation.\nQuestion: "
                    + task.currentQuestion().text()
                    + "\nCandidate answer: "
                    + task.candidateAnswer();
            case GENERATE_REPORT -> "Analyze recalled evidence for Java "
                    + "backend interview scoring.\nTranscript:\n"
                    + InterviewTranscriptRenderer.transcript(snapshot);
        };
    }
}
