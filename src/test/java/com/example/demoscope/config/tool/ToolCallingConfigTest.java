package com.example.demoscope.config.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.demoscope.biz.database.DatabaseQueryTool;
import com.example.demoscope.biz.evidence.ComponentEvidenceTool;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.rag.RagKnowledgeTool;
import com.example.demoscope.biz.tool.EvidenceRequirementPolicy;
import com.example.demoscope.biz.tool.FunctionToolRegistry;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.biz.tool.ToolEvidenceBatchMapper;
import com.example.demoscope.biz.tool.ToolEvidenceResultAssembler;
import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.common.jdbc.JdbcToolSchemaInitializer;
import com.example.demoscope.common.llm.OpenAiChatCompletion;
import com.example.demoscope.common.llm.OpenAiChatCompletionClient;
import com.example.demoscope.common.llm.OpenAiChatMessage;
import com.example.demoscope.common.llm.StreamingChatTextModel;
import com.example.demoscope.common.tavily.TavilySearchClient;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;

class ToolCallingConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(Infrastructure.class, ToolCallingConfig.class);

    @Test
    void enabledToolsWithoutTavilyKeyDoNotForceComponentEvidence() {
        contextRunner
                .withPropertyValues(
                        "agentscope.tools.enabled=true",
                        "agentscope.tavily.api-key=")
                .run(context -> {
                    assertThat(context).hasSingleBean(FunctionToolRegistry.class);
                    assertThat(context).hasSingleBean(ToolCallingModelService.class);
                    assertThat(context).hasSingleBean(
                            ToolEvidenceBatchMapper.class);
                    assertThat(context).hasSingleBean(
                            ToolEvidenceResultAssembler.class);
                    assertThat(context.getBean(OpenAiChatCompletionClient.class))
                            .isSameAs(context.getBean(StreamingChatTextModel.class));

                    FunctionToolRegistry registry =
                            context.getBean(FunctionToolRegistry.class);
                    assertThat(registry.definitions()).isEmpty();
                    assertThat(context).doesNotHaveBean(ComponentEvidenceTool.class);
                    assertThat(context).doesNotHaveBean(TavilySearchClient.class);
                    assertThat(context).doesNotHaveBean(RagKnowledgeTool.class);
                    assertThat(context).doesNotHaveBean(DatabaseQueryTool.class);
                    assertThat(context.getBean(ComponentKnowledgeConfigRepository.class)
                                    .findAllEnabled())
                            .hasSize(17);

                    ToolCallingModelService service =
                            context.getBean(ToolCallingModelService.class);
                    assertThat(service.generate(
                                    "system",
                                    "java spring transactions",
                                    ToolCallContext.unknown()))
                            .isEqualTo("ok");
                });
    }

    @Test
    void configuredTavilyKeyEnablesComponentEvidence() {
        contextRunner
                .withPropertyValues(
                        "agentscope.tools.enabled=true",
                        "agentscope.tavily.api-key=test-key")
                .run(context -> {
                    assertThat(context).hasSingleBean(TavilySearchClient.class);
                    assertThat(context).hasSingleBean(ComponentEvidenceTool.class);
                    assertThat(context.getBean(FunctionToolRegistry.class).definitions())
                            .extracting(FunctionToolDefinition::name)
                            .containsExactly("search_component_evidence");

                    EvidenceRequirementPolicy policy =
                            context.getBean(EvidenceRequirementPolicy.class);
                    assertThat(policy.requirementFor("java spring transactions"))
                            .isPresent();
                });
    }

    @Test
    void jdbcToolsInitializeSchemaAndDefaultComponentConfigs() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        Infrastructure.class,
                        JdbcInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=true")
                .run(context -> {
                    JdbcOperations jdbc = context.getBean(JdbcOperations.class);

                    verify(jdbc).execute(contains("create table if not exists ai_component_knowledge_config"));
                    verify(jdbc).execute(contains("create table if not exists ai_database_query_config"));
                    verify(jdbc).execute(contains("create table if not exists tool_call_records"));
                    verify(jdbc).execute(contains("create table if not exists ai_evidence_search_records"));
                    verify(jdbc).execute(contains("tool_call_records_user_time_idx"));
                    verify(jdbc).execute(contains("ai_evidence_search_records_tool_call_idx"));
                    verify(jdbc, atLeastOnce())
                            .update(
                                    contains("insert into ai_component_knowledge_config"),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any());
                    verify(jdbc, atLeastOnce())
                            .update(
                                    contains("insert into ai_database_query_config"),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any(),
                                    any());
                });
    }

    @Test
    void disabledToolsStartWithPlainModelAndNoKnowledgeDependencies() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        CoreInfrastructure.class,
                        PlainModelInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=false")
                .run(context -> {
                    FunctionToolRegistry registry =
                            context.getBean(FunctionToolRegistry.class);

                    assertThat(registry.definitions()).isEmpty();
                    assertThat(context).doesNotHaveBean(ComponentEvidenceTool.class);
                    assertThat(context).doesNotHaveBean(RagKnowledgeTool.class);
                    assertThat(context).doesNotHaveBean(DatabaseQueryTool.class);
                    assertThat(context).doesNotHaveBean(TavilySearchClient.class);
                    assertThat(context).hasSingleBean(ToolCallingModelService.class);

                    ToolCallingModelService service =
                            context.getBean(ToolCallingModelService.class);
                    assertThat(service.generate(
                                    "system text",
                                    "user text",
                                    ToolCallContext.unknown()))
                            .contains("plain:")
                            .contains("system text")
                            .contains("user text")
                            .doesNotContain("工具调用规则");
                });
    }

    @Test
    void disabledToolsDoNotInitializeJdbcToolSchema() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        Infrastructure.class,
                        JdbcInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(JdbcToolSchemaInitializer.class);
                    verifyNoInteractions(context.getBean(JdbcOperations.class));
                });
    }

    @Test
    void enablesRagToolOnlyWhenPgvectorIsEnabledAndDependenciesExist() {
        contextRunner
                .withPropertyValues(
                        "agentscope.tools.enabled=true",
                        "agentscope.pgvector.enabled=true",
                        "agentscope.tavily.api-key=test-key")
                .run(context -> {
                    assertThat(context).hasSingleBean(ComponentEvidenceTool.class);
                    assertThat(context).hasSingleBean(RagKnowledgeTool.class);
                    assertThat(context).doesNotHaveBean(DatabaseQueryTool.class);
                    assertThat(context.getBean(FunctionToolRegistry.class).definitions())
                            .extracting(FunctionToolDefinition::name)
                            .containsExactly(
                                    "search_component_evidence",
                                    "query_rag_knowledge");
                });
    }

    @Test
    void disabledToolsAdapterStreamsAndAggregatesDeltasWithoutTools() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        CoreInfrastructure.class,
                        PlainModelInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=false")
                .run(context -> {
                    OpenAiChatCompletionClient client =
                            context.getBean(OpenAiChatCompletionClient.class);
                    List<String> deltas = new ArrayList<>();

                    OpenAiChatCompletion completion = client.completeStream(
                            List.of(
                                    OpenAiChatMessage.system("system text"),
                                    OpenAiChatMessage.user("user text")),
                            List.of(),
                            deltas::add);

                    assertThat(deltas).containsExactly("plain:system text|user text");
                    assertThat(completion.responseId())
                            .isEqualTo("streaming-chat-text-model");
                    assertThat(completion.content())
                            .isEqualTo("plain:system text|user text");
                    assertThat(completion.toolCalls()).isEmpty();
                });
    }

    @Test
    void disabledToolsAdapterRejectsStreamingToolDefinitions() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        CoreInfrastructure.class,
                        PlainModelInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=false")
                .run(context -> {
                    OpenAiChatCompletionClient client =
                            context.getBean(OpenAiChatCompletionClient.class);

                    assertThatThrownBy(() -> client.completeStream(
                            List.of(OpenAiChatMessage.user("user text")),
                            List.of(new FunctionToolDefinition(
                                    "query_database",
                                    "test",
                                    java.util.Map.of("type", "object"))),
                            ignored -> { }))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessage(
                                    "StreamingChatTextModel fallback cannot handle "
                                            + "tool definitions.");
                });
    }

    @Test
    void enabledToolsFailFastWhenModelCannotUseOpenAiToolCalling() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        CoreInfrastructure.class,
                        PlainModelInfrastructure.class,
                        KnowledgeInfrastructure.class,
                        ToolCallingConfig.class)
                .withPropertyValues("agentscope.tools.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseMessage(
                                    "StreamingChatTextModel must implement OpenAiChatCompletionClient "
                                            + "to enable tool calling.");
                });
    }

    @Test
    void toolCallingModelServiceUsesOpenAiChatCompletionClientAdapter() {
        contextRunner.run(context -> {
            OpenAiChatCompletionClient client =
                    context.getBean(OpenAiChatCompletionClient.class);

            assertThat(client).isSameAs(context.getBean(StreamingChatTextModel.class));
            assertThatCode(() -> context.getBean(ToolCallingModelService.class))
                    .doesNotThrowAnyException();
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CoreInfrastructure {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().registerModule(new JavaTimeModule());
        }

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        EvidenceAnalysisPipeline evidenceAnalysisPipeline() {
            return mock(EvidenceAnalysisPipeline.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Infrastructure {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().registerModule(new JavaTimeModule());
        }

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        EvidenceAnalysisPipeline evidenceAnalysisPipeline() {
            return mock(EvidenceAnalysisPipeline.class);
        }

        @Bean
        StreamingChatTextModel streamingChatTextModel() {
            return new FakeStreamingChatTextModel();
        }

        @Bean
        EmbeddingClient embeddingClient() {
            return input -> new float[] {0.1f};
        }

        @Bean
        KnowledgeRetriever knowledgeRetriever() {
            return query -> List.of();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PlainModelInfrastructure {

        @Bean
        StreamingChatTextModel streamingChatTextModel() {
            return new PlainStreamingChatTextModel();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class KnowledgeInfrastructure {

        @Bean
        EmbeddingClient embeddingClient() {
            return input -> new float[] {0.1f};
        }

        @Bean
        KnowledgeRetriever knowledgeRetriever() {
            return query -> List.of();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class JdbcInfrastructure {

        @Bean
        JdbcOperations jdbcOperations() {
            return mock(JdbcOperations.class);
        }
    }

    private static final class FakeStreamingChatTextModel
            implements StreamingChatTextModel, OpenAiChatCompletionClient {

        @Override
        public void generateStream(
                String systemPrompt,
                String userPrompt,
                Consumer<String> onDelta) {
            onDelta.accept("ok");
        }

        @Override
        public OpenAiChatCompletion complete(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools) {
            return new OpenAiChatCompletion("response-1", "ok", List.of());
        }

        @Override
        public OpenAiChatCompletion completeStream(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools,
                Consumer<String> onDelta) {
            onDelta.accept("ok");
            return new OpenAiChatCompletion("response-1", "ok", List.of());
        }
    }

    private static final class PlainStreamingChatTextModel
            implements StreamingChatTextModel {

        @Override
        public void generateStream(
                String systemPrompt,
                String userPrompt,
                Consumer<String> onDelta) {
            onDelta.accept("plain:" + systemPrompt + "|" + userPrompt);
        }
    }
}
