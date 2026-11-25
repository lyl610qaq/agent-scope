package com.example.demoscope.config.interview;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.evidence.ComponentEvidenceTool;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.biz.interview.AgenticInterviewReportGenerator;
import com.example.demoscope.biz.interview.DefaultInterviewUserProvider;
import com.example.demoscope.biz.interview.InterviewAgentOrchestrator;
import com.example.demoscope.biz.interview.InterviewEvidenceMapper;
import com.example.demoscope.biz.interview.InterviewMemoryManagerAgent;
import com.example.demoscope.biz.interview.InterviewRagPlannerAgent;
import com.example.demoscope.biz.interview.InterviewRouterAgent;
import com.example.demoscope.biz.interview.InterviewTargetAgent;
import com.example.demoscope.biz.interview.InterviewTargetPromptBuilder;
import com.example.demoscope.biz.interview.InterviewUserProvider;
import com.example.demoscope.biz.interview.ModelInterviewMemoryManagerAgent;
import com.example.demoscope.biz.interview.ModelInterviewRagPlannerAgent;
import com.example.demoscope.biz.interview.ModelInterviewRouterAgent;
import com.example.demoscope.biz.interview.ModelInterviewerAgent;
import com.example.demoscope.biz.interview.ModelJavaSkillAgent;
import com.example.demoscope.biz.interview.ModelProjectAgent;
import com.example.demoscope.biz.interview.ModelScoreAgent;
import com.example.demoscope.biz.interview.ModelScoreReviewAgent;
import com.example.demoscope.biz.interview.ScoreDraftGenerator;
import com.example.demoscope.biz.interview.ScoreReviewAgent;
import com.example.demoscope.biz.interview.ScoreReviewBiz;
import com.example.demoscope.biz.interview.question.InterviewQuestionTurnBiz;
import com.example.demoscope.biz.interview.question.ModelQuestionReviewAgent;
import com.example.demoscope.biz.interview.question.QuestionReviewBiz;
import com.example.demoscope.biz.interview.question.QuestionReviewEvidenceSupplier;
import com.example.demoscope.biz.interview.question.QuestionReviewValidator;
import com.example.demoscope.biz.interview.question.QuestionRuleValidator;
import com.example.demoscope.biz.interview.question.QuestionSimilarity;
import com.example.demoscope.biz.memory.DefaultInterviewMemoryWriter;
import com.example.demoscope.biz.memory.InterviewMemoryContextProvider;
import com.example.demoscope.biz.memory.LongTermMemoryPolicy;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.biz.tool.ToolEvidenceBatchMapper;
import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.common.jdbc.JdbcInterviewRepository;
import com.example.demoscope.common.llm.AgentScopeChatTextModel;
import com.example.demoscope.common.llm.InterviewAiJsonClient;
import com.example.demoscope.common.llm.QuestionReviewBudgetContext;
import com.example.demoscope.common.llm.QuestionReviewExecutor;
import com.example.demoscope.common.llm.QuestionReviewJsonClient;
import com.example.demoscope.config.auth.AuthProperties;
import com.example.demoscope.config.memory.ShortTermMemoryProperties;
import com.example.demoscope.constant.tool.DefaultComponentKnowledgeConfigs;
import com.example.demoscope.domain.interview.InterviewMemoryWriter;
import com.example.demoscope.domain.interview.InterviewQuestionTurn;
import com.example.demoscope.domain.interview.InterviewReportGenerator;
import com.example.demoscope.domain.interview.InterviewRepository;
import com.example.demoscope.domain.memory.LongTermMemoryRepository;
import com.example.demoscope.domain.memory.ShortTermMemoryStore;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.example.demoscope.service.interview.InterviewService;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
        QuestionReviewProperties.class,
        ShortTermMemoryProperties.class,
        AuthProperties.class
})
@ConditionalOnProperty(
        name = "agentscope.interview.enabled",
        havingValue = "true")
public class InterviewConfig {

    @Bean
    InterviewUserProvider interviewUserProvider(
            CurrentUserProvider currentUserProvider,
            AuthProperties authProperties) {
        return new DefaultInterviewUserProvider(
                currentUserProvider,
                authProperties.getAnonymousUserId(),
                authProperties.isEnabled());
    }

    @Bean
    InterviewRepository interviewRepository(
            JdbcOperations jdbc,
            TransactionOperations transactions,
            ObjectMapper objectMapper) {
        return new JdbcInterviewRepository(jdbc, transactions, objectMapper);
    }

    @Bean
    InterviewEvidenceProvider interviewEvidenceProvider(
            EmbeddingClient embeddingClient,
            KnowledgeRetriever knowledgeRetriever) {
        return new InterviewEvidenceProvider(
                embeddingClient,
                knowledgeRetriever);
    }

    @Bean
    InterviewAiJsonClient interviewAiJsonClient(
            ToolCallingModelService toolCallingModelService,
            ObjectMapper objectMapper) {
        return new InterviewAiJsonClient(toolCallingModelService, objectMapper);
    }

    @Bean
    InterviewRouterAgent interviewRouterAgent(InterviewAiJsonClient aiClient) {
        return new ModelInterviewRouterAgent(aiClient);
    }

    @Bean
    InterviewRagPlannerAgent interviewRagPlannerAgent(
            InterviewAiJsonClient aiClient) {
        return new ModelInterviewRagPlannerAgent(aiClient);
    }

    @Bean
    InterviewMemoryManagerAgent interviewMemoryManagerAgent(
            InterviewAiJsonClient aiClient) {
        return new ModelInterviewMemoryManagerAgent(aiClient);
    }

    @Bean
    InterviewEvidenceMapper interviewEvidenceMapper() {
        return new InterviewEvidenceMapper();
    }

    @Bean
    InterviewTargetPromptBuilder interviewTargetPromptBuilder(
            EvidencePromptRenderer renderer) {
        return new InterviewTargetPromptBuilder(renderer);
    }

    @Bean("interviewerAgent")
    InterviewTargetAgent interviewerAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        return new ModelInterviewerAgent(aiClient, promptBuilder);
    }

    @Bean("projectAgent")
    InterviewTargetAgent projectAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        return new ModelProjectAgent(aiClient, promptBuilder);
    }

    @Bean("javaSkillAgent")
    InterviewTargetAgent javaSkillAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        return new ModelJavaSkillAgent(aiClient, promptBuilder);
    }

    @Bean("scoreAgent")
    InterviewTargetAgent scoreAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        return new ModelScoreAgent(aiClient, promptBuilder);
    }

    @Bean
    ScoreReviewAgent scoreReviewAgent(InterviewAiJsonClient aiClient) {
        return new ModelScoreReviewAgent(aiClient);
    }

    @Bean
    InterviewMemoryContextProvider interviewMemoryContextProvider(
            ShortTermMemoryStore shortTermMemoryStore,
            LongTermMemoryRepository longTermMemoryRepository,
            EmbeddingClient embeddingClient,
            Clock clock,
            ShortTermMemoryProperties properties) {
        return new InterviewMemoryContextProvider(
                shortTermMemoryStore,
                longTermMemoryRepository,
                embeddingClient,
                clock,
                properties.getMaxTurns());
    }

    @Bean
    InterviewMemoryWriter interviewMemoryWriter(
            ShortTermMemoryStore shortTermMemoryStore,
            LongTermMemoryRepository longTermMemoryRepository,
            LongTermMemoryPolicy longTermMemoryPolicy,
            Clock clock) {
        return new DefaultInterviewMemoryWriter(
                shortTermMemoryStore,
                longTermMemoryRepository,
                longTermMemoryPolicy,
                clock);
    }

    @Bean
    InterviewAgentOrchestrator interviewAgentOrchestrator(
            InterviewRouterAgent routerAgent,
            InterviewRagPlannerAgent plannerAgent,
            InterviewEvidenceProvider evidenceProvider,
            EvidenceAnalysisPipeline evidenceAnalysisPipeline,
            InterviewEvidenceMapper evidenceMapper,
            InterviewMemoryContextProvider memoryContextProvider,
            InterviewMemoryManagerAgent memoryManagerAgent,
            InterviewMemoryWriter memoryWriter,
            List<InterviewTargetAgent> targetAgents,
            @Value("${agentscope.interview.agent.max-evidence:6}")
            int maxEvidence) {
        return new InterviewAgentOrchestrator(
                routerAgent,
                plannerAgent,
                evidenceProvider,
                evidenceAnalysisPipeline,
                evidenceMapper,
                memoryContextProvider,
                memoryManagerAgent,
                memoryWriter,
                targetAgents,
                maxEvidence);
    }

    @Bean(destroyMethod = "close")
    QuestionReviewExecutor questionReviewExecutor() {
        return new QuestionReviewExecutor(4);
    }

    @Bean
    QuestionReviewJsonClient questionReviewJsonClient(
            AgentScopeChatTextModel model) {
        return new QuestionReviewJsonClient(model::generate);
    }

    @Bean
    QuestionReviewEvidenceSupplier questionReviewEvidenceSupplier(
            java.util.Optional<ComponentEvidenceTool> tool,
            java.util.Optional<ComponentKnowledgeConfigRepository> configs,
            InterviewEvidenceProvider rag, InterviewEvidenceMapper mapper,
            EvidenceAnalysisPipeline pipeline, ObjectMapper json) {
        return new QuestionReviewEvidenceSupplier(tool,
                configs.orElseGet(() -> DefaultComponentKnowledgeConfigs::values),
                rag, mapper, pipeline, new ToolEvidenceBatchMapper(json), json);
    }

    @Bean
    QuestionReviewBiz questionReviewBiz(
            QuestionReviewProperties properties, EmbeddingClient embedding,
            QuestionReviewJsonClient model, ObjectMapper json,
            QuestionReviewEvidenceSupplier evidence) {
        properties.validate();
        return new QuestionReviewBiz(properties,
                new QuestionRuleValidator(properties),
                new QuestionSimilarity(text -> {
                    QuestionReviewBudgetContext.check();
                    var vector = embedding.embed(text);
                    QuestionReviewBudgetContext.check();
                    return vector;
                }, properties),
                new ModelQuestionReviewAgent(model, json, properties),
                new QuestionReviewValidator(properties, evidence::isAuthoritative));
    }

    @Bean
    InterviewQuestionTurn interviewQuestionTurn(
            QuestionReviewProperties properties, QuestionReviewExecutor executor,
            InterviewAgentOrchestrator orchestrator,
            QuestionReviewBiz review,
            QuestionReviewJsonClient model,
            QuestionReviewEvidenceSupplier evidence, ObjectMapper json) {
        return new InterviewQuestionTurnBiz(
                properties, executor, orchestrator, review, model, evidence, json);
    }

    @Bean
    ScoreDraftGenerator scoreDraftGenerator(
            InterviewAgentOrchestrator orchestrator) {
        AgenticInterviewReportGenerator generator =
                new AgenticInterviewReportGenerator(orchestrator);
        return generator::generate;
    }

    @Bean
    InterviewReportGenerator interviewReportGenerator(
            ScoreDraftGenerator scoreDraftGenerator,
            ScoreReviewAgent scoreReviewAgent,
            @Value("${agentscope.interview.score-review.max-attempts:2}")
            int maxAttempts) {
        return new ScoreReviewBiz(
                scoreDraftGenerator,
                scoreReviewAgent,
                maxAttempts);
    }

    @Bean
    InterviewService interviewService(
            InterviewRepository repository,
            InterviewQuestionTurn questionTurn,
            InterviewReportGenerator reportGenerator,
            Clock clock,
            @Value("${agentscope.interview.max-main-questions:5}")
            int maxMainQuestions,
            @Value("${agentscope.interview.max-follow-ups:2}")
            int maxFollowUps) {
        return new InterviewService(
                repository,
                questionTurn,
                reportGenerator,
                clock,
                UUID::randomUUID,
                maxMainQuestions,
                maxFollowUps);
    }
}
