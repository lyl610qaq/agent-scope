package com.example.demoscope.config.tool;

import com.example.demoscope.biz.database.DatabaseQueryConfigRepository;
import com.example.demoscope.biz.database.DatabaseQueryExecutor;
import com.example.demoscope.biz.database.DatabaseQueryTool;
import com.example.demoscope.biz.evidence.ComponentEvidenceTool;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.evidence.EvidenceSearchRecorder;
import com.example.demoscope.biz.evidence.NoopEvidenceSearchRecorder;
import com.example.demoscope.biz.rag.RagKnowledgeTool;
import com.example.demoscope.biz.tool.ConfiguredEvidenceRequirementPolicy;
import com.example.demoscope.biz.tool.DefaultFunctionToolRegistry;
import com.example.demoscope.biz.tool.EvidenceRequirementPolicy;
import com.example.demoscope.biz.tool.FunctionToolRegistry;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.biz.tool.ToolCallingPromptPolicy;
import com.example.demoscope.biz.tool.ToolEvidenceBatchMapper;
import com.example.demoscope.biz.tool.ToolEvidenceResultAssembler;
import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.common.jdbc.JdbcComponentKnowledgeConfigRepository;
import com.example.demoscope.common.jdbc.JdbcDatabaseQueryConfigRepository;
import com.example.demoscope.common.jdbc.JdbcDatabaseQueryExecutor;
import com.example.demoscope.common.jdbc.JdbcEvidenceSearchRecorder;
import com.example.demoscope.common.jdbc.JdbcToolCallRecorder;
import com.example.demoscope.common.jdbc.JdbcToolSchemaInitializer;
import com.example.demoscope.common.llm.OpenAiChatCompletion;
import com.example.demoscope.common.llm.OpenAiChatCompletionClient;
import com.example.demoscope.common.llm.OpenAiChatMessage;
import com.example.demoscope.common.llm.StreamingChatTextModel;
import com.example.demoscope.common.tavily.DefaultTavilySearchClient;
import com.example.demoscope.common.tavily.TavilySearchClient;
import com.example.demoscope.common.tool.NoopToolCallRecorder;
import com.example.demoscope.common.tool.ToolCallRecorder;
import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.constant.tool.DefaultComponentKnowledgeConfigs;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcOperations;

@Configuration(proxyBeanMethods = false)
public class ToolCallingConfig {

    @Bean
    @ConditionalOnBean(JdbcOperations.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "true", matchIfMissing = true)
    JdbcToolSchemaInitializer jdbcToolSchemaInitializer(
            JdbcOperations jdbc,
            ObjectMapper objectMapper) {
        JdbcToolSchemaInitializer initializer =
                new JdbcToolSchemaInitializer(jdbc, objectMapper);
        initializer.initializeSchema();
        initializer.initializeDefaultComponentConfigs();
        initializer.initializeDefaultDatabaseQueryConfigs();
        return initializer;
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(OpenAiChatCompletionClient.class)
    OpenAiChatCompletionClient openAiChatCompletionClient(
            StreamingChatTextModel chatTextModel,
            @Value("${agentscope.tools.enabled:true}") boolean toolsEnabled) {
        if (chatTextModel instanceof OpenAiChatCompletionClient client) {
            return client;
        }
        if (!toolsEnabled) {
            return new StreamingChatTextModelOpenAiAdapter(chatTextModel);
        }
        throw new IllegalStateException(
                "StreamingChatTextModel must implement OpenAiChatCompletionClient "
                        + "to enable tool calling.");
    }

    @Bean
    @ConditionalOnMissingBean(ToolCallRecorder.class)
    ToolCallRecorder toolCallRecorder(
            Optional<JdbcOperations> jdbc,
            Clock clock) {
        return jdbc.<ToolCallRecorder>map(value -> new JdbcToolCallRecorder(value, clock))
                .orElseGet(NoopToolCallRecorder::new);
    }

    @Bean
    @ConditionalOnMissingBean(EvidenceSearchRecorder.class)
    EvidenceSearchRecorder evidenceSearchRecorder(
            Optional<JdbcOperations> jdbc,
            Clock clock) {
        return jdbc.<EvidenceSearchRecorder>map(value -> new JdbcEvidenceSearchRecorder(value, clock))
                .orElseGet(NoopEvidenceSearchRecorder::new);
    }

    @Bean
    @ConditionalOnMissingBean(ComponentKnowledgeConfigRepository.class)
    ComponentKnowledgeConfigRepository componentKnowledgeConfigRepository(
            Optional<JdbcOperations> jdbc,
            ObjectMapper objectMapper) {
        return jdbc.<ComponentKnowledgeConfigRepository>map(value ->
                        new JdbcComponentKnowledgeConfigRepository(value, objectMapper))
                .orElseGet(() -> DefaultComponentKnowledgeConfigs::values);
    }

    @Bean
    @ConditionalOnMissingBean(DatabaseQueryConfigRepository.class)
    @ConditionalOnBean(JdbcOperations.class)
    DatabaseQueryConfigRepository databaseQueryConfigRepository(
            JdbcOperations jdbc,
            ObjectMapper objectMapper) {
        return new JdbcDatabaseQueryConfigRepository(jdbc, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(DatabaseQueryExecutor.class)
    @ConditionalOnBean(JdbcOperations.class)
    DatabaseQueryExecutor databaseQueryExecutor(JdbcOperations jdbc) {
        return new JdbcDatabaseQueryExecutor(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean(TavilySearchClient.class)
    @ConditionalOnProperty(
            name = "agentscope.tools.enabled",
            havingValue = "true",
            matchIfMissing = true)
    @Conditional(TavilyApiKeyConfiguredCondition.class)
    TavilySearchClient tavilySearchClient(
            @Value("${agentscope.tavily.api-key:}") String apiKey,
            @Value("${agentscope.tavily.base-url:https://api.tavily.com}") String baseUrl,
            @Value("${agentscope.tavily.timeout:PT10S}") String timeout) {
        return new DefaultTavilySearchClient(apiKey, baseUrl, Duration.parse(timeout));
    }

    @Bean
    @ConditionalOnMissingBean(ComponentEvidenceTool.class)
    @ConditionalOnBean(TavilySearchClient.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "true", matchIfMissing = true)
    ComponentEvidenceTool componentEvidenceTool(
            ComponentKnowledgeConfigRepository repository,
            TavilySearchClient tavily,
            EvidenceSearchRecorder recorder,
            ObjectMapper objectMapper,
            @Value("${agentscope.tools.component.default-max-results:5}") int defaultMaxResults) {
        return new ComponentEvidenceTool(
                repository,
                tavily,
                recorder,
                objectMapper,
                defaultMaxResults);
    }

    @Bean
    @ConditionalOnMissingBean(RagKnowledgeTool.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "true", matchIfMissing = true)
    @ConditionalOnProperty(name = "agentscope.pgvector.enabled", havingValue = "true")
    RagKnowledgeTool ragKnowledgeTool(
            EmbeddingClient embeddingClient,
            KnowledgeRetriever knowledgeRetriever,
            ObjectMapper objectMapper,
            @Value("${agentscope.tools.rag.max-top-k:5}") int maxTopK) {
        return new RagKnowledgeTool(
                embeddingClient,
                knowledgeRetriever,
                objectMapper,
                maxTopK);
    }

    @Bean
    @ConditionalOnMissingBean(DatabaseQueryTool.class)
    @ConditionalOnBean(JdbcOperations.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "true", matchIfMissing = true)
    DatabaseQueryTool databaseQueryTool(
            DatabaseQueryConfigRepository repository,
            DatabaseQueryExecutor executor,
            ObjectMapper objectMapper,
            @Value("${agentscope.tools.database.default-limit:20}") int globalDefaultLimit) {
        return new DatabaseQueryTool(
                repository,
                executor,
                objectMapper,
                globalDefaultLimit);
    }

    @Bean
    @ConditionalOnMissingBean(FunctionToolRegistry.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "true", matchIfMissing = true)
    FunctionToolRegistry enabledFunctionToolRegistry(
            Optional<ComponentEvidenceTool> componentEvidenceTool,
            Optional<RagKnowledgeTool> ragKnowledgeTool,
            Optional<DatabaseQueryTool> databaseQueryTool) {
        List<FunctionTool> tools = Stream.of(
                        componentEvidenceTool,
                        ragKnowledgeTool,
                        databaseQueryTool)
                .flatMap(Optional::stream)
                .map(FunctionTool.class::cast)
                .toList();
        return new DefaultFunctionToolRegistry(tools);
    }

    @Bean
    @ConditionalOnMissingBean(FunctionToolRegistry.class)
    @ConditionalOnProperty(name = "agentscope.tools.enabled", havingValue = "false")
    FunctionToolRegistry disabledFunctionToolRegistry() {
        return new DefaultFunctionToolRegistry(List.of());
    }

    @Bean
    @ConditionalOnMissingBean(ToolCallingPromptPolicy.class)
    ToolCallingPromptPolicy toolCallingPromptPolicy() {
        return new ToolCallingPromptPolicy();
    }

    @Bean
    @ConditionalOnMissingBean(EvidenceRequirementPolicy.class)
    @ConditionalOnBean(ComponentEvidenceTool.class)
    @ConditionalOnProperty(
            name = "agentscope.tools.enabled",
            havingValue = "true",
            matchIfMissing = true)
    EvidenceRequirementPolicy configuredEvidenceRequirementPolicy(
            ComponentKnowledgeConfigRepository repository) {
        return new ConfiguredEvidenceRequirementPolicy(repository);
    }

    @Bean
    @ConditionalOnMissingBean(EvidenceRequirementPolicy.class)
    EvidenceRequirementPolicy fallbackEvidenceRequirementPolicy() {
        return EvidenceRequirementPolicy.none();
    }

    @Bean
    @ConditionalOnMissingBean(ToolEvidenceBatchMapper.class)
    ToolEvidenceBatchMapper toolEvidenceBatchMapper(
            ObjectMapper objectMapper) {
        return new ToolEvidenceBatchMapper(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ToolEvidenceResultAssembler.class)
    ToolEvidenceResultAssembler toolEvidenceResultAssembler() {
        return new ToolEvidenceResultAssembler();
    }

    @Bean
    @ConditionalOnMissingBean(ToolCallingModelService.class)
    ToolCallingModelService toolCallingModelService(
            OpenAiChatCompletionClient model,
            FunctionToolRegistry registry,
            ToolCallRecorder recorder,
            ToolCallingPromptPolicy promptPolicy,
            EvidenceRequirementPolicy evidenceRequirementPolicy,
            ObjectMapper objectMapper,
            Clock clock,
            EvidenceAnalysisPipeline evidenceAnalysisPipeline,
            ToolEvidenceBatchMapper toolEvidenceBatchMapper,
            ToolEvidenceResultAssembler toolEvidenceResultAssembler,
            @Value("${agentscope.tools.max-rounds:4}") int maxRounds) {
        return new ToolCallingModelService(
                model,
                registry,
                recorder,
                promptPolicy,
                evidenceRequirementPolicy,
                objectMapper,
                clock,
                maxRounds,
                evidenceAnalysisPipeline,
                toolEvidenceBatchMapper,
                toolEvidenceResultAssembler);
    }

    private static final class StreamingChatTextModelOpenAiAdapter
            implements OpenAiChatCompletionClient {

        private final StreamingChatTextModel model;

        private StreamingChatTextModelOpenAiAdapter(StreamingChatTextModel model) {
            this.model = model;
        }

        @Override
        public OpenAiChatCompletion complete(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools) {
            if (tools != null && !tools.isEmpty()) {
                throw new IllegalStateException(
                        "StreamingChatTextModel fallback cannot handle tool definitions.");
            }
            FlattenedMessages flattened = flatten(messages);
            return new OpenAiChatCompletion(
                    "streaming-chat-text-model",
                    model.generate(flattened.systemPrompt(), flattened.userPrompt()),
                    List.of());
        }

        @Override
        public OpenAiChatCompletion completeStream(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools,
                Consumer<String> onDelta) {
            if (tools != null && !tools.isEmpty()) {
                throw new IllegalStateException(
                        "StreamingChatTextModel fallback cannot handle tool definitions.");
            }
            FlattenedMessages flattened = flatten(messages);
            StringBuilder content = new StringBuilder();
            Consumer<String> safeOnDelta =
                    java.util.Objects.requireNonNull(onDelta, "onDelta");
            model.generateStream(
                    flattened.systemPrompt(),
                    flattened.userPrompt(),
                    delta -> {
                        String safeDelta =
                                java.util.Objects.requireNonNull(delta, "delta");
                        safeOnDelta.accept(safeDelta);
                        content.append(safeDelta);
                    });
            return new OpenAiChatCompletion(
                    "streaming-chat-text-model",
                    content.toString(),
                    List.of());
        }

        private FlattenedMessages flatten(List<OpenAiChatMessage> messages) {
            StringBuilder systemPrompt = new StringBuilder();
            StringBuilder userPrompt = new StringBuilder();
            for (OpenAiChatMessage message : messages) {
                if ("system".equals(message.role())) {
                    appendContent(systemPrompt, message.content());
                }
                else {
                    appendContent(userPrompt, message.content());
                }
            }
            return new FlattenedMessages(systemPrompt.toString(), userPrompt.toString());
        }

        private void appendContent(StringBuilder target, String content) {
            if (content == null || content.isBlank()) {
                return;
            }
            if (!target.isEmpty()) {
                target.append(System.lineSeparator()).append(System.lineSeparator());
            }
            target.append(content);
        }

        private record FlattenedMessages(String systemPrompt, String userPrompt) {
        }
    }
}
