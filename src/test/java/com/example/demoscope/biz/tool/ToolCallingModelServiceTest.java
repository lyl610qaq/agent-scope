package com.example.demoscope.biz.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPromptBuilder;
import com.example.demoscope.biz.evidence.EvidenceAnalysisResponseValidator;
import com.example.demoscope.biz.evidence.EvidenceNormalizer;
import com.example.demoscope.biz.evidence.EvidenceResultAssembler;
import com.example.demoscope.biz.evidence.RuleBasedEvidenceFilter;
import com.example.demoscope.common.llm.OpenAiChatCompletion;
import com.example.demoscope.common.llm.OpenAiChatCompletionClient;
import com.example.demoscope.common.llm.OpenAiChatMessage;
import com.example.demoscope.common.llm.OpenAiToolCall;
import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.SensitiveJsonSanitizer;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallRecord;
import com.example.demoscope.common.tool.ToolCallRecorder;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisSettings;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ToolCallingModelServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-07-07T01:02:03Z"),
            ZoneOffset.UTC);
    private static final String LIMIT_MESSAGE =
            "当前无法在限定工具调用轮次内确认答案，请补充组件、业务范围或查询条件。";
    private static final String CONTROL_CHARACTERS =
            "\u0000\u001b\u0085\u2028\u2029";

    private static final String STRUCTURED_LOG_VALUE_PATTERN =
            "(?:\"(?:\\\\.|[^\"\\\\])*\"|[^ ]+)";
    private static final Pattern STARTED_LOG_PATTERN = Pattern.compile(
            "TOOL_CALL_STARTED id=([0-9a-f-]{36}) businessType=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") conversationId=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") tool=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") arguments=(.*)");
    private static final Pattern FINISHED_LOG_PATTERN = Pattern.compile(
            "TOOL_CALL_FINISHED id=([0-9a-f-]{36}) businessType=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") conversationId=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") tool=("
                    + STRUCTURED_LOG_VALUE_PATTERN
                    + ") status=([^ ]+) "
                    + "durationMs=([0-9]+) evidenceCount=([0-9]+) "
                    + "result=(.*) error=(.*)");

    @Test
    void executesToolLoopAndReturnsFinalAnswerFromSecondModelCall() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "HashMap 来自第二轮模型回答。",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of("sourceUrl", "https://example.test/hashmap"),
                        1));
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        String answer = service.generate(
                "你是技术助手。",
                "HashMap 扩容规则是什么？",
                context(events));

        assertThat(answer).isEqualTo("HashMap 来自第二轮模型回答。");
        assertThat(events).containsExactly(
                "started:query_rag_knowledge:正在调用 query_rag_knowledge",
                "finished:query_rag_knowledge:SUCCESS:1");

        assertThat(model.completeCalls).hasSize(2);
        List<OpenAiChatMessage> firstMessages = model.completeCalls.get(0);
        assertThat(firstMessages)
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user");
        assertThat(firstMessages.get(0).content())
                .contains("你是技术助手。")
                .contains("你可以调用后端工具获取证据")
                .contains("最终回答必须列出来源 URL、知识库来源或数据库查询依据");

        List<OpenAiChatMessage> secondMessages = model.completeCalls.get(1);
        assertThat(secondMessages)
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool");
        assertThat(secondMessages.get(2).toolCalls())
                .containsExactly(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"));
        OpenAiChatMessage toolMessage = secondMessages.get(3);
        assertThat(toolMessage.toolCallId()).isEqualTo("call-1");
        assertThat(toolMessage.name()).isEqualTo("query_rag_knowledge");
        assertThat(readTree(toolMessage.content()).path("status").asText())
                .isEqualTo("SUCCESS");

        assertThat(tool.seenRawJson).isEqualTo("{\"query\":\"HashMap\"}");
        assertThat(tool.seenJson.path("query").asText()).isEqualTo("HashMap");
        assertThat(tool.seenContext.toolCallId()).isNotNull();

        assertThat(recorder.records).hasSize(1);
        ToolCallRecord record = recorder.records.get(0);
        assertThat(record.id()).isEqualTo(tool.seenContext.toolCallId());
        assertThat(record.toolName()).isEqualTo("query_rag_knowledge");
        assertThat(record.businessType()).isEqualTo("INTERVIEW");
        assertThat(record.userId()).isEqualTo("user-1");
        assertThat(record.conversationId()).isEqualTo("conversation-1");
        assertThat(record.businessId()).isEqualTo("biz-1");
        assertThat(record.rawArgumentsJson()).isEqualTo("{\"query\":\"HashMap\"}");
        assertThat(record.rawResultJson()).contains("\"status\":\"SUCCESS\"");
        assertThat(record.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(record.createdAt()).isEqualTo(CLOCK.instant());
    }

    @Test
    void analyzesAllToolResultsOncePerRoundBeforeNextModelCall() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                "draft",
                List.of(
                        new OpenAiToolCall(
                                "call-rag",
                                "query_rag_knowledge",
                                "{\"query\":\"HashMap\"}"),
                        new OpenAiToolCall(
                                "call-db",
                                "query_database",
                                "{\"queryCode\":\"active_users\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "final answer",
                List.of()));
        RecordingEvidenceRecorder analysisRecorder =
                new RecordingEvidenceRecorder();
        ToolCallingModelService service = serviceWithEvidenceAnalysis(
                model,
                new FakeRegistry(List.of(
                        RecordingTool.success(
                                "query_rag_knowledge",
                                ragToolResult()),
                        RecordingTool.success(
                                "query_database",
                                databaseToolResult()))),
                new RecordingRecorder(),
                analysisRecorder,
                4);
        List<String> analysisEvents = new ArrayList<>();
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
                analysisEvents.add(
                        "started:" + round + ":" + sourceCount + ":" + itemCount);
            }

            @Override
            public void completed(
                    UUID batchId,
                    int selectedCount,
                    int conflictCount,
                    long durationMs) {
                analysisEvents.add(
                        "completed:" + selectedCount + ":" + conflictCount);
            }
        };

        String answer = service.generate(
                "system",
                "prompt context",
                "actual user question",
                new ToolCallContext(
                        "user-1",
                        "conversation-1",
                        "INTERVIEW",
                        "biz-1",
                        eventSink));

        assertThat(answer).isEqualTo("final answer");
        assertThat(analysisRecorder.records).singleElement().satisfies(record -> {
            assertThat(record.command().agentRound()).isEqualTo(1);
            assertThat(record.command().queryText())
                    .isEqualTo("actual user question");
            assertThat(record.command().rawEvidence()).hasSize(2);
            assertThat(record.command().businessType())
                    .isEqualTo("INTERVIEW");
        });
        assertThat(model.completeCalls.get(1))
                .extracting(OpenAiChatMessage::role)
                .containsExactly(
                        "system",
                        "user",
                        "assistant",
                        "tool",
                        "tool");
        assertThat(model.completeCalls.get(1).get(3).content())
                .contains("analysisBatchId", "rag evidence");
        assertThat(model.completeCalls.get(1).get(4).content())
                .contains("analysisBatchId", "Ada");
        assertThat(analysisEvents).containsExactly(
                "started:1:2:2",
                "completed:2:0");
    }

    @Test
    void streamBuffersToolRoundDraftAndEmitsOnlyFinalAnswer() {
        FakeModel model = new FakeModel();
        model.enqueueStream(new OpenAiChatCompletion(
                        "response-1",
                        "unverified draft",
                        List.of(new OpenAiToolCall(
                                "call-rag",
                                "query_rag_knowledge",
                                "{\"query\":\"HashMap\"}"))),
                "unverified ",
                "draft");
        model.enqueueStream(new OpenAiChatCompletion(
                        "response-2",
                        "verified final",
                        List.of()),
                "verified ",
                "final");
        RecordingEvidenceRecorder analysisRecorder =
                new RecordingEvidenceRecorder();
        ToolCallingModelService service = serviceWithEvidenceAnalysis(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ragToolResult()))),
                new RecordingRecorder(),
                analysisRecorder,
                4);
        List<String> deltas = new ArrayList<>();

        String answer = service.generateStream(
                "system",
                "prompt context",
                "actual user question",
                ToolCallContext.unknown(),
                deltas::add);

        assertThat(answer).isEqualTo("verified final");
        assertThat(deltas).containsExactly("verified ", "final");
        assertThat(deltas).noneMatch(value -> value.contains("draft"));
        assertThat(analysisRecorder.records).hasSize(1);
    }

    @Test
    void recordsEmptyAnalysisBatchWhenEveryToolFails() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-db",
                        "query_database",
                        "{}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "fallback answer",
                List.of()));
        RecordingEvidenceRecorder analysisRecorder =
                new RecordingEvidenceRecorder();
        ToolCallingModelService service = serviceWithEvidenceAnalysis(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_database",
                        ToolCallResult.failed(
                                "query_database",
                                "unavailable")))),
                new RecordingRecorder(),
                analysisRecorder,
                4);

        String answer = service.generate(
                "system",
                "prompt",
                "question",
                ToolCallContext.unknown());

        assertThat(answer).isEqualTo("fallback answer");
        assertThat(analysisRecorder.records).singleElement().satisfies(record ->
                assertThat(record.result().status()).isEqualTo(
                        EvidenceAnalysisStatus.EMPTY));
        assertThat(readTree(model.completeCalls.get(1).get(3).content())
                .path("status").asText()).isEqualTo("FAILED");
    }

    @Test
    void normalizesUntrustedBusinessMetadataBeforeEvidenceAudit() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-rag",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "answer",
                List.of()));
        RecordingEvidenceRecorder analysisRecorder =
                new RecordingEvidenceRecorder();
        ToolCallingModelService service = serviceWithEvidenceAnalysis(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ragToolResult()))),
                new RecordingRecorder(),
                analysisRecorder,
                4);

        service.generate(
                "system",
                "prompt",
                "question",
                new ToolCallContext(
                        "user-1",
                        "conversation-1",
                        "CHAT\r\nsecret",
                        "business id with spaces",
                        ToolCallEventSink.noop()));

        assertThat(analysisRecorder.records).singleElement().satisfies(record -> {
            assertThat(record.command().businessType()).isEqualTo("UNKNOWN");
            assertThat(record.command().businessId()).isEqualTo("[REDACTED]");
        });
    }

    @Test
    void returnsClarificationWhenMaxRoundsAreExhausted() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                "不要使用这段猜测",
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ToolCallResult.success("query_rag_knowledge", Map.of("ok", true), 1)))),
                new RecordingRecorder(),
                1);

        String answer = service.generate("system", "user", ToolCallContext.unknown());

        assertThat(answer).isEqualTo(LIMIT_MESSAGE);
        assertThat(answer).doesNotContain("猜测");
        assertThat(model.completeCalls).hasSize(1);
    }

    @Test
    void streamsFinalAnswerAfterNativeStreamingToolLoop() {
        FakeModel model = new FakeModel();
        model.enqueueStream(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueStream(new OpenAiChatCompletion(
                "response-2",
                "这段最终内容来自原生流式响应",
                List.of()),
                "这段最终内容",
                "来自原生流式响应");
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ToolCallResult.success("query_rag_knowledge", Map.of("ok", true), 1)))),
                new RecordingRecorder(),
                4);
        List<String> deltas = new ArrayList<>();

        String answer = service.generateStream(
                "system",
                "user",
                ToolCallContext.unknown(),
                deltas::add);

        assertThat(answer).isEqualTo("这段最终内容来自原生流式响应");
        assertThat(deltas).containsExactly("这段最终内容", "来自原生流式响应");
        assertThat(model.completeCalls).isEmpty();
        assertThat(model.streamCalls).hasSize(2);
    }

    @Test
    void streamsImmediatelyWhenEvidenceIsNotRequired() {
        FakeModel model = new FakeModel();
        model.enqueueStream(new OpenAiChatCompletion(
                "response-1",
                "无需证据的流式回答。",
                List.of()),
                "无需证据的",
                "流式回答。");
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of()),
                new RecordingRecorder(),
                4);
        List<String> deltas = new ArrayList<>();

        String answer = service.generateStream(
                "system",
                "user",
                ToolCallContext.unknown(),
                deltas::add);

        assertThat(answer).isEqualTo("无需证据的流式回答。");
        assertThat(deltas).containsExactly("无需证据的", "流式回答。");
        assertThat(model.completeCalls).isEmpty();
        assertThat(model.streamCalls).hasSize(1);
    }

    @Test
    void withholdsDraftUntilMatchingComponentEvidenceSucceeds() {
        FakeModel model = new FakeModel();
        model.enqueueStream(new OpenAiChatCompletion(
                        "response-1",
                        "这是一段没有证据的猜测。",
                        List.of()),
                "这是一段",
                "没有证据的猜测。");
        model.enqueueStream(new OpenAiChatCompletion(
                "response-2",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "search_component_evidence",
                        "{\"question\":\"Spring Boot 自动配置\",\"component\":\"spring-boot\"}"))));
        model.enqueueStream(new OpenAiChatCompletion(
                        "response-3",
                        "这是有一手证据的回答。",
                        List.of()),
                "这是有一手证据",
                "的回答。");
        RecordingTool evidenceTool = RecordingTool.success(
                "search_component_evidence",
                ToolCallResult.success(
                        "search_component_evidence",
                        Map.of("componentCode", "spring-boot"),
                        2));
        EvidenceRequirementPolicy policy = ignored ->
                java.util.Optional.of(new EvidenceRequirement(List.of("spring-boot")));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(evidenceTool)),
                new RecordingRecorder(),
                policy,
                4);
        List<String> deltas = new ArrayList<>();

        String answer = service.generateStream(
                "system",
                "Spring Boot 自动配置为什么生效？",
                ToolCallContext.unknown(),
                deltas::add);

        assertThat(answer).isEqualTo("这是有一手证据的回答。");
        assertThat(deltas).containsExactly("这是有一手证据", "的回答。");
        assertThat(deltas).noneMatch(delta -> delta.contains("猜测"));
        assertThat(model.completeCalls).isEmpty();
        assertThat(model.streamCalls).hasSize(3);
        assertThat(model.streamCalls.get(1))
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user", "assistant", "user");
        assertThat(model.streamCalls.get(1).get(3).content())
                .contains("search_component_evidence")
                .contains("一手证据");
        assertThat(model.streamCalls.get(2))
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user", "assistant", "user", "assistant", "tool");
    }

    @Test
    void emitsClarificationInsteadOfBufferedDraftWhenEvidenceRoundsAreExhausted() {
        FakeModel model = new FakeModel();
        model.enqueueStream(new OpenAiChatCompletion(
                        "response-1",
                        "没有证据的猜测。",
                        List.of()),
                "没有证据的猜测。");
        EvidenceRequirementPolicy policy = ignored ->
                java.util.Optional.of(new EvidenceRequirement(Set.of("spring-boot")));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of()),
                new RecordingRecorder(),
                policy,
                1);
        List<String> deltas = new ArrayList<>();

        String answer = service.generateStream(
                "system",
                "Spring Boot 自动配置为什么生效？",
                ToolCallContext.unknown(),
                deltas::add);

        assertThat(answer).isEqualTo(LIMIT_MESSAGE);
        assertThat(deltas).containsExactly(LIMIT_MESSAGE);
        assertThat(deltas).noneMatch(delta -> delta.contains("猜测"));
        assertThat(model.completeCalls).isEmpty();
        assertThat(model.streamCalls).hasSize(1);
    }

    @Test
    void malformedToolArgumentsDoNotEmitToolEventsOrInvokeTool() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\""))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "模型根据失败结果继续回答。",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success("query_rag_knowledge", Map.of("unused", true), 1));
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        String answer = service.generate("system", "user", context(events));

        assertThat(answer).isEqualTo("模型根据失败结果继续回答。");
        assertThat(events).isEmpty();
        assertThat(tool.seenContext).isNull();
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.toolName()).isEqualTo("query_rag_knowledge");
            assertThat(record.status()).isEqualTo(ToolCallStatus.FAILED);
        });
        assertThat(readTree(model.completeCalls.get(1).get(3).content()).path("status").asText())
                .isEqualTo("FAILED");
    }

    @Test
    void recordsFailuresAndFeedsFailedResultsBackWithoutInterruptingLoop() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(
                        new OpenAiToolCall(
                                "call-1",
                                "bad_args_tool",
                                "{\"password\":\"p@ssw0rd\""),
                        new OpenAiToolCall(
                                "call-2",
                                "throwing_tool",
                                "{\"apiKey\":\"secret-key\",\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "失败信息已回填，继续由模型总结。",
                List.of()));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(
                        RecordingTool.success(
                                "bad_args_tool",
                                ToolCallResult.success("bad_args_tool", Map.of("unused", true), 1)),
                        RecordingTool.throwing(
                                "throwing_tool",
                                new IllegalStateException("Authorization: Bearer secret-token")))),
                recorder,
                4);

        String answer = service.generate(
                "system",
                "user",
                ToolCallContext.unknown());

        assertThat(answer).isEqualTo("失败信息已回填，继续由模型总结。");
        assertThat(recorder.records)
                .extracting(ToolCallRecord::status)
                .containsExactly(ToolCallStatus.FAILED, ToolCallStatus.FAILED);
        assertThat(recorder.records.get(0).rawArgumentsJson())
                .doesNotContain("p@ssw0rd")
                .isEqualTo("[TRUNCATED]");
        assertThat(recorder.records.get(0).errorMessage())
                .doesNotContain("p@ssw0rd");
        assertThat(recorder.records.get(1).rawArgumentsJson())
                .doesNotContain("secret-key")
                .contains("[REDACTED]");
        assertThat(recorder.records.get(1).errorMessage())
                .doesNotContain("secret-token")
                .contains("[REDACTED]");

        List<OpenAiChatMessage> secondMessages = model.completeCalls.get(1);
        assertThat(secondMessages)
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool", "tool");
        assertThat(readTree(secondMessages.get(3).content()).path("status").asText())
                .isEqualTo("FAILED");
        assertThat(readTree(secondMessages.get(4).content()).path("status").asText())
                .isEqualTo("FAILED");
    }

    @Test
    void recorderFailureDoesNotInterruptToolLoopAndStillFinishesEvent() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "审计失败不影响最终回答。",
                List.of()));
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ToolCallResult.success(
                                "query_rag_knowledge",
                                Map.of("sourceUrl", "https://example.test/hashmap"),
                                1)))),
                new ThrowingRecorder(),
                4);

        String answer = service.generate("system", "user", context(events));

        assertThat(answer).isEqualTo("审计失败不影响最终回答。");
        assertThat(events).containsExactly(
                "started:query_rag_knowledge:正在调用 query_rag_knowledge",
                "finished:query_rag_knowledge:SUCCESS:1");
        List<OpenAiChatMessage> secondMessages = model.completeCalls.get(1);
        assertThat(secondMessages)
                .extracting(OpenAiChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool");
        assertThat(readTree(secondMessages.get(3).content()).path("status").asText())
                .isEqualTo("SUCCESS");
    }

    @Test
    void eventSinkFailureDoesNotInterruptToolLoop() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "事件发送失败不影响最终回答。",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of("sourceUrl", "https://example.test/hashmap"),
                        1));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);
        ToolCallEventSink throwingSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                throw new IllegalStateException("websocket disconnected");
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                throw new IllegalStateException("websocket disconnected");
            }
        };

        String answer = service.generate(
                "system",
                "user",
                new ToolCallContext(
                        "user-1",
                        "conversation-1",
                        "CHAT",
                        null,
                        throwingSink));

        assertThat(answer).isEqualTo("事件发送失败不影响最终回答。");
        assertThat(tool.seenContext).isNotNull();
        assertThat(recorder.records).singleElement().satisfies(record ->
                assertThat(record.status()).isEqualTo(ToolCallStatus.SUCCESS));
        List<OpenAiChatMessage> secondMessages = model.completeCalls.get(1);
        assertThat(readTree(secondMessages.get(3).content()).path("status").asText())
                .isEqualTo("SUCCESS");
    }

    @Test
    void uncheckedIoFromEventSinkEscapesAndDoesNotRecordToolCall() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success("query_rag_knowledge", Map.of("ok", true), 1));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);
        IOException cause = new IOException(
                "websocket closed Authorization: Bearer websocket-secret "
                        + "with sk-live-websocket-secret");
        UncheckedIOException failure = new UncheckedIOException(cause);
        List<String> events = new ArrayList<>();
        ToolCallEventSink throwingSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                events.add("started");
                throw failure;
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                events.add("finished");
            }
        };

        try (ToolLogCapture logs = new ToolLogCapture()) {
            assertThatThrownBy(() -> service.generate(
                    "system",
                    "user",
                    new ToolCallContext(
                            "user-1",
                            "conversation-1",
                            "CHAT",
                            null,
                            throwingSink)))
                    .isSameAs(failure)
                    .hasCause(cause);

            assertThat(logs.infoMessages()).hasSize(2);
            Matcher started = matcher(
                    STARTED_LOG_PATTERN,
                    logs.infoMessages().get(0));
            Matcher finished = matcher(
                    FINISHED_LOG_PATTERN,
                    logs.infoMessages().get(1));
            assertThat(started.group(1)).isEqualTo(finished.group(1));
            assertThat(started.group(2)).isEqualTo("CHAT");
            assertThat(started.group(3)).isEqualTo("conversation-1");
            assertThat(started.group(4)).isEqualTo("query_rag_knowledge");
            assertThat(finished.group(2)).isEqualTo("CHAT");
            assertThat(finished.group(3)).isEqualTo("conversation-1");
            assertThat(finished.group(4)).isEqualTo("query_rag_knowledge");
            assertThat(finished.group(5)).isEqualTo("FAILED");
            assertThat(Long.parseLong(finished.group(6))).isNotNegative();
            assertThat(Integer.parseInt(finished.group(7))).isZero();
            assertThat(finished.group(8))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "websocket-secret",
                            "sk-live-websocket-secret");
            assertThat(finished.group(9))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "websocket-secret",
                            "sk-live-websocket-secret");
        }

        assertThat(tool.seenContext).isNull();
        assertThat(recorder.records).isEmpty();
        assertThat(events).containsExactly("started");
        assertThat(model.completeCalls).hasSize(1);
    }

    @Test
    void finishedLogAppenderFailureDoesNotReplaceUncheckedIoFromEventSink() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success("query_rag_knowledge", Map.of("ok", true), 1));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);
        IOException cause = new IOException("websocket closed");
        UncheckedIOException failure = new UncheckedIOException(cause);
        List<String> events = new ArrayList<>();

        try (ToolLogCapture logs = new ToolLogCapture()) {
            ThrowingAppender throwingAppender = new ThrowingAppender(
                    "Authorization: Bearer appender-secret "
                            + "with sk-live-appender-secret");
            throwingAppender.start();
            ToolCallEventSink throwingSink = new ToolCallEventSink() {
                @Override
                public void started(String toolName, String message) {
                    events.add("started");
                    logs.logger().addAppender(throwingAppender);
                    throw failure;
                }

                @Override
                public void finished(
                        String toolName,
                        ToolCallStatus status,
                        int evidenceCount) {
                    events.add("finished");
                }
            };

            try {
                assertThatThrownBy(() -> service.generate(
                        "system",
                        "user",
                        new ToolCallContext(
                                "user-1",
                                "conversation-1",
                                "CHAT",
                                null,
                                throwingSink)))
                        .isSameAs(failure)
                        .hasCause(cause);

                assertThat(throwingAppender.invocationCount())
                        .isGreaterThanOrEqualTo(1);
                assertThat(logs.toolCallMessages()).hasSize(2);
                assertThat(logs.messages())
                        .noneMatch(message -> message.contains("appender-secret"));
            } finally {
                logs.logger().detachAppender(throwingAppender);
                throwingAppender.stop();
            }
        }

        assertThat(tool.seenContext).isNull();
        assertThat(recorder.records).isEmpty();
        assertThat(events).containsExactly("started");
        assertThat(model.completeCalls).hasSize(1);
    }

    @Test
    void emitsToolCallIdWithStartedAndFinishedEvents() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "带事件编号的回答。",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success("query_rag_knowledge", Map.of("ok", true), 1));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                new RecordingRecorder(),
                4);
        List<String> events = new ArrayList<>();
        ToolCallEventSink eventSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                events.add("legacy-started");
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                events.add("legacy-finished");
            }

            @Override
            public void started(UUID toolCallId, String toolName, String message) {
                events.add("started:" + toolCallId + ":" + toolName);
            }

            @Override
            public void finished(
                    UUID toolCallId,
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
                events.add("finished:" + toolCallId + ":" + toolName + ":" + status);
            }
        };

        String answer = service.generate(
                "system",
                "user",
                new ToolCallContext("user-1", "conversation-1", "CHAT", null, eventSink));

        assertThat(answer).isEqualTo("带事件编号的回答。");
        UUID toolCallId = tool.seenContext.toolCallId();
        assertThat(events).containsExactly(
                "started:" + toolCallId + ":query_rag_knowledge",
                "finished:" + toolCallId + ":query_rag_knowledge:SUCCESS");
    }

    @Test
    void removesUnmappedSensitiveToolResultBeforeSendingItBackToModel() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "模型只看到去敏工具结果。",
                List.of()));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(RecordingTool.success(
                        "query_rag_knowledge",
                        ToolCallResult.success(
                                "query_rag_knowledge",
                                Map.of(
                                        "answer", "HashMap",
                                        "apiKey", "tool-secret-key",
                                        "nested", Map.of("token", "tool-secret-token")),
                                1)))),
                recorder,
                4);

        String answer = service.generate("system", "user", ToolCallContext.unknown());

        assertThat(answer).isEqualTo("模型只看到去敏工具结果。");
        String toolContent = model.completeCalls.get(1).get(3).content();
        assertThat(toolContent)
                .contains("analysisBatchId", "selectedEvidence")
                .doesNotContain("\"answer\"")
                .doesNotContain("\"apiKey\"")
                .doesNotContain("\"nested\"")
                .doesNotContain("tool-secret-key")
                .doesNotContain("tool-secret-token");
        assertThat(recorder.records).singleElement().satisfies(record ->
                assertThat(record.rawResultJson())
                        .contains("[REDACTED]")
                        .doesNotContain("tool-secret-key")
                        .doesNotContain("tool-secret-token"));
    }

    @Test
    void logsRedactedStartedAndSuccessfulFinishedPair() {
        String longValue = "x".repeat(200_000);
        String arguments = "{\"password\":\"argument-password\","
                + "\"query\":\"HashMap\",\"note\":\"" + longValue + "\"}";
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        arguments))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "logged answer",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of(
                                "apiKey", "result-api-key",
                                "token", "result-token",
                                "authorization", "Bearer result-bearer",
                                "note", "use sk-live-secret"),
                        2));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    new ToolCallContext(
                            "must-not-be-logged",
                            "conversation-1",
                            "INTERVIEW",
                            null,
                            ToolCallEventSink.noop()));

            assertThat(answer).isEqualTo("logged answer");
            assertThat(tool.seenContext).isNotNull();
            assertThat(recorder.records).hasSize(1);
            assertThat(logs.toolCallMessages()).hasSize(2);

            Matcher started = matcher(
                    STARTED_LOG_PATTERN,
                    logs.toolCallMessages().get(0));
            Matcher finished = matcher(
                    FINISHED_LOG_PATTERN,
                    logs.toolCallMessages().get(1));
            assertThat(started.group(1)).isEqualTo(finished.group(1));
            assertThat(UUID.fromString(started.group(1)))
                    .isEqualTo(tool.seenContext.toolCallId());
            assertThat(started.group(2)).isEqualTo("INTERVIEW");
            assertThat(started.group(3)).isEqualTo("conversation-1");
            assertThat(started.group(4)).isEqualTo("query_rag_knowledge");
            assertThat(started.group(5))
                    .contains("[REDACTED]")
                    .contains("[TRUNCATED]")
                    .doesNotContain("argument-password");
            assertThat(finished.group(2)).isEqualTo("INTERVIEW");
            assertThat(finished.group(3)).isEqualTo("conversation-1");
            assertThat(finished.group(4)).isEqualTo("query_rag_knowledge");
            assertThat(finished.group(5)).isEqualTo("SUCCESS");
            assertThat(Long.parseLong(finished.group(6))).isNotNegative();
            assertThat(Integer.parseInt(finished.group(7))).isEqualTo(2);
            assertThat(finished.group(8))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "result-api-key",
                            "result-token",
                            "result-bearer",
                            "sk-live-secret");
            assertThat(finished.group(9)).isEqualTo("none");
            assertThat(logs.toolCallMessages())
                    .allSatisfy(message -> assertThat(message)
                            .doesNotContain("must-not-be-logged", "\r", "\n"));
        }
    }

    @Test
    void logsFailedFinishedPairsForInvalidThrowingAndUnknownTools() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(
                        new OpenAiToolCall(
                                "call-1",
                                "bad_args_tool",
                                "{\"password\":\"invalid-password\""),
                        new OpenAiToolCall(
                                "call-2",
                                "throwing_tool",
                                "{\"query\":\"HashMap\"}"),
                        new OpenAiToolCall(
                                "call-3",
                                "unknown_tool",
                                "{\"token\":\"unknown-token\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "failure answer",
                List.of()));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(
                        RecordingTool.success(
                                "bad_args_tool",
                                ToolCallResult.success(
                                        "bad_args_tool",
                                        Map.of("unused", true),
                                        1)),
                        RecordingTool.throwing(
                                "throwing_tool",
                                new IllegalStateException(
                                        "Authorization: Bearer runtime-secret "
                                                + "with sk-live-runtime-secret")))),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    ToolCallContext.unknown());

            assertThat(answer).isEqualTo("failure answer");
            assertThat(recorder.records)
                    .extracting(ToolCallRecord::status)
                    .containsExactly(
                            ToolCallStatus.FAILED,
                            ToolCallStatus.FAILED,
                            ToolCallStatus.FAILED);
            assertThat(logs.toolCallMessages()).hasSize(6);

            for (int index = 0; index < 3; index++) {
                Matcher started = matcher(
                        STARTED_LOG_PATTERN,
                        logs.toolCallMessages().get(index * 2));
                Matcher finished = matcher(
                        FINISHED_LOG_PATTERN,
                        logs.toolCallMessages().get(index * 2 + 1));
                assertThat(started.group(1)).isEqualTo(finished.group(1));
                assertThat(started.group(2)).isEqualTo("UNKNOWN");
                assertThat(started.group(3)).isEqualTo("UNKNOWN");
                assertThat(finished.group(2)).isEqualTo("UNKNOWN");
                assertThat(finished.group(3)).isEqualTo("UNKNOWN");
                assertThat(finished.group(5)).isEqualTo("FAILED");
                assertThat(Long.parseLong(finished.group(6))).isNotNegative();
                assertThat(Integer.parseInt(finished.group(7))).isZero();
            }

            assertThat(logs.toolCallMessages().get(0))
                    .contains("[TRUNCATED]")
                    .doesNotContain("invalid-password");
            assertThat(logs.toolCallMessages().get(3))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "runtime-secret",
                            "sk-live-runtime-secret");
            assertThat(logs.toolCallMessages().get(4))
                    .contains("[REDACTED]")
                    .doesNotContain("unknown-token");
            assertThat(logs.toolCallMessages())
                    .allSatisfy(message -> assertThat(message)
                            .doesNotContain("\r", "\n"));
        }
    }

    @Test
    void redactsLongUnclosedSensitiveRuntimeFailureAcrossServiceOutputs() {
        String sensitivePrefix = "password=\"prefix TOPSECRET";
        String failureMessage = sensitivePrefix
                + "x".repeat(
                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH
                                - sensitivePrefix.length());
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "throwing_tool",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "answer after long sensitive failure",
                List.of()));
        RecordingTool tool = RecordingTool.throwing(
                "throwing_tool",
                new IllegalStateException(failureMessage));
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    context(events));

            assertThat(answer).isEqualTo("answer after long sensitive failure");
            assertThat(tool.seenContext).isNotNull();
            assertThat(model.completeCalls).hasSize(2);
            assertThat(events).hasSize(2);
            assertThat(events.get(0)).startsWith("started:throwing_tool:");
            assertThat(events.get(1)).isEqualTo(
                    "finished:throwing_tool:FAILED:0");
            assertThat(logs.toolCallMessages()).hasSize(2);
            assertThat(logs.messages()).allSatisfy(message ->
                    assertThat(message).doesNotContain("TOPSECRET"));
            assertThat(logs.toolCallMessages().get(1))
                    .contains("[REDACTED]");

            assertThat(recorder.records).singleElement().satisfies(record -> {
                assertThat(record.status()).isEqualTo(ToolCallStatus.FAILED);
                assertThat(record.rawArgumentsJson()).doesNotContain("TOPSECRET");
                assertThat(record.rawResultJson())
                        .contains("[REDACTED]")
                        .doesNotContain("TOPSECRET");
                assertThat(record.errorMessage())
                        .contains("[REDACTED]")
                        .doesNotContain("TOPSECRET");
            });
            assertThat(model.completeCalls.get(1).get(3).content())
                    .contains("[REDACTED]")
                    .doesNotContain("TOPSECRET");
        }
    }

    @Test
    void redactsEscapedQuotedRuntimeFailureAcrossServiceOutputs() {
        String escapedQuote = "\\".repeat(3) + "\"";
        String failureMessage = "tool failed "
                + escapedQuote
                + "password"
                + escapedQuote
                + ":"
                + escapedQuote
                + "SECRET_A,SECRET_B;{SECRET_C}[value]"
                + escapedQuote;
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "throwing_tool",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "answer after escaped sensitive failure",
                List.of()));
        RecordingTool tool = RecordingTool.throwing(
                "throwing_tool",
                new IllegalStateException(failureMessage));
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    context(events));

            assertThat(answer).isEqualTo(
                    "answer after escaped sensitive failure");
            assertThat(logs.toolCallMessages()).hasSize(2);
            assertThat(logs.infoMessages()).allSatisfy(message ->
                    assertThat(message).doesNotContain(
                            "SECRET_A",
                            "SECRET_B",
                            "SECRET_C"));
            FinishedLogPayload finished =
                    finishedLogPayload(logs.toolCallMessages().get(1));
            assertThat(finished.result())
                    .contains("[REDACTED]")
                    .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
            assertThat(finished.error())
                    .contains("[REDACTED]")
                    .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
        }

        assertThat(tool.seenContext).isNotNull();
        assertThat(model.completeCalls).hasSize(2);
        assertThat(events)
                .hasSize(2)
                .last()
                .isEqualTo("finished:throwing_tool:FAILED:0");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(record.rawResultJson())
                    .contains("[REDACTED]")
                    .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
            assertThat(record.errorMessage())
                    .contains("[REDACTED]")
                    .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
        });
        assertThat(model.completeCalls.get(1).get(3).content())
                .contains("[REDACTED]")
                .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
    }

    @Test
    void redactsEscapedQuotedUncheckedIoWhilePreservingInterruptionEffects() {
        String escapedQuote = "\\".repeat(3) + "\"";
        String failureMessage = "socket failed "
                + escapedQuote
                + "password"
                + escapedQuote
                + ":"
                + escapedQuote
                + "SECRET_A,SECRET_B;{SECRET_C}[value]"
                + escapedQuote;
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "throwing_tool",
                        "{\"query\":\"HashMap\"}"))));
        IOException cause = new IOException(failureMessage);
        UncheckedIOException failure = new UncheckedIOException(cause);
        RecordingTool tool = RecordingTool.throwing(
                "throwing_tool",
                failure);
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            assertThatThrownBy(() -> service.generate(
                    "system",
                    "user",
                    context(events)))
                    .isSameAs(failure)
                    .hasCause(cause);

            assertThat(logs.infoMessages()).hasSize(2);
            Matcher started = matcher(
                    STARTED_LOG_PATTERN,
                    logs.infoMessages().get(0));
            Matcher finished = matcher(
                    FINISHED_LOG_PATTERN,
                    logs.infoMessages().get(1));
            assertThat(started.group(1)).isEqualTo(finished.group(1));
            assertThat(finished.group(5)).isEqualTo("FAILED");
            assertThat(finished.group(8))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "SECRET_A",
                            "SECRET_B",
                            "SECRET_C");
            assertThat(finished.group(9))
                    .contains("[REDACTED]")
                    .doesNotContain(
                            "SECRET_A",
                            "SECRET_B",
                            "SECRET_C");
            assertThat(logs.infoMessages()).allSatisfy(message ->
                    assertThat(message).doesNotContain(
                            "SECRET_A",
                            "SECRET_B",
                            "SECRET_C"));
        }

        assertThat(tool.seenContext).isNotNull();
        assertThat(recorder.records).isEmpty();
        assertThat(events).singleElement().satisfies(event ->
                assertThat(event).startsWith("started:throwing_tool:"));
        assertThat(model.completeCalls).hasSize(1);
    }

    @Test
    void encodesControlCharactersAndBoundsEveryLoggedPayload() {
        String malformedArguments =
                CONTROL_CHARACTERS
                        + "\n".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);
        String failureMessage =
                "tool failed " + CONTROL_CHARACTERS
                        + " Authorization: Bearer runtime-secret";
        String recorderFailureMessage =
                "sk-live-recorder-secret " + CONTROL_CHARACTERS
                        + "\n".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(
                        new OpenAiToolCall(
                                "call-1",
                                "bad_args_tool",
                                malformedArguments),
                        new OpenAiToolCall(
                                "call-2",
                                "throwing_tool",
                                "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "safe answer",
                List.of()));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(
                        RecordingTool.success(
                                "bad_args_tool",
                                ToolCallResult.success(
                                        "bad_args_tool",
                                        Map.of("unused", true),
                                        1)),
                        RecordingTool.throwing(
                                "throwing_tool",
                                new IllegalStateException(failureMessage)))),
                new ThrowingRecorder(recorderFailureMessage),
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    ToolCallContext.unknown());

            assertThat(answer).isEqualTo("safe answer");
            assertThat(logs.toolCallMessages()).hasSize(4);

            String arguments = startedArguments(
                    logs.toolCallMessages().get(0));
            assertLogPayloadSafeAndBounded(arguments);
            assertThat(arguments).isEqualTo("[TRUNCATED]");

            FinishedLogPayload finished = finishedLogPayload(
                    logs.toolCallMessages().get(3));
            assertLogPayloadSafeAndBounded(finished.result());
            assertLogPayloadSafeAndBounded(finished.error());
            assertEncodedControlCharacters(finished.error());
            assertThat(finished.result()).contains("[REDACTED]");
            assertThat(finished.error())
                    .contains("[REDACTED]")
                    .doesNotContain("runtime-secret");

            List<String> warningPayloads = logs.messages().stream()
                    .filter(message -> message.startsWith(
                            "Failed to record tool call audit: "))
                    .map(message -> message.substring(
                            "Failed to record tool call audit: ".length()))
                    .toList();
            assertThat(warningPayloads).hasSize(2);
            assertThat(warningPayloads).allSatisfy(payload -> {
                assertLogPayloadSafeAndBounded(payload);
                assertEncodedControlCharacters(payload);
                assertThat(payload)
                        .contains("[REDACTED]", "[TRUNCATED]")
                        .doesNotContain("sk-live-recorder-secret");
            });
        }
    }

    @Test
    void encodesDynamicScalarFieldsWithoutBreakingLogBoundaries() {
        String businessType =
                "BUSINESS" + CONTROL_CHARACTERS
                        + "\r\nTYPE = sk-live-business-secret";
        String conversationId =
                "sk-live-conversation-secret "
                        + "part = value\r\n".repeat(20_000);
        String toolName =
                "query" + CONTROL_CHARACTERS
                        + "\r\ntool = sk-live-tool-secret";
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        toolName,
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "encoded answer",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                toolName,
                ToolCallResult.success(
                        toolName,
                        Map.of("ok", true),
                        1));
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                new RecordingRecorder(),
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            String answer = service.generate(
                    "system",
                    "user",
                    new ToolCallContext(
                            "user-1",
                            conversationId,
                            businessType,
                            null,
                            ToolCallEventSink.noop()));

            assertThat(answer).isEqualTo("encoded answer");
            assertThat(logs.toolCallMessages()).hasSize(2);
            assertThat(logs.toolCallMessages())
                    .allSatisfy(message -> {
                        assertLogTextSafe(message);
                        assertThat(message).doesNotContain(
                                "sk-live-business-secret",
                                "sk-live-conversation-secret",
                                "sk-live-tool-secret");
                    });

            DynamicLogFields started = dynamicLogFields(
                    logs.toolCallMessages().get(0),
                    "TOOL_CALL_STARTED",
                    " arguments=");
            DynamicLogFields finished = dynamicLogFields(
                    logs.toolCallMessages().get(1),
                    "TOOL_CALL_FINISHED",
                    " status=");
            assertThat(started.id()).isEqualTo(finished.id());
            assertThat(started.businessType()).isEqualTo(finished.businessType());
            assertThat(started.conversationId()).isEqualTo(finished.conversationId());
            assertThat(started.toolName()).isEqualTo(finished.toolName());
            assertThat(decodeStructuredLogValue(started.businessType()))
                    .isEqualTo(
                            "BUSINESS" + CONTROL_CHARACTERS
                                    + "\r\nTYPE = [REDACTED]");
            assertThat(decodeStructuredLogValue(started.conversationId()))
                    .startsWith("[REDACTED] part = value\r\n")
                    .endsWith("[TRUNCATED]");
            assertThat(decodeStructuredLogValue(started.toolName()))
                    .isEqualTo(
                            "query" + CONTROL_CHARACTERS
                                    + "\r\ntool = [REDACTED]");
            assertThat(started.businessType()).startsWith("\"").endsWith("\"");
            assertThat(started.conversationId())
                    .startsWith("\"")
                    .endsWith("\"")
                    .hasSizeLessThanOrEqualTo(
                            SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);
            assertThat(started.toolName()).startsWith("\"").endsWith("\"");
        }
    }

    @Test
    void skipsLogPayloadWorkWhenInfoLoggingIsDisabled() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "answer without info logging",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of(
                                "content",
                                "x".repeat(
                                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH)),
                        1));
        RecordingRecorder recorder = new RecordingRecorder();
        CountingObjectMapper objectMapper = new CountingObjectMapper();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = new ToolCallingModelService(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                new ToolCallingPromptPolicy(),
                EvidenceRequirementPolicy.none(),
                objectMapper,
                CLOCK,
                4,
                disabledEvidenceAnalysisPipeline(),
                new ToolEvidenceBatchMapper(objectMapper),
                new ToolEvidenceResultAssembler());

        try (ToolLogCapture logs = new ToolLogCapture(Level.WARN)) {
            String answer = service.generate(
                    "system",
                    "user",
                    context(events));

            assertThat(answer).isEqualTo("answer without info logging");
            assertThat(tool.seenContext).isNotNull();
            assertThat(recorder.records).hasSize(1);
            assertThat(events).hasSize(2);
            assertThat(model.completeCalls).hasSize(2);
            assertThat(logs.toolCallMessages()).isEmpty();
            assertThat(objectMapper.toolCallResultSerializationCount())
                    .as("only recorder and model feedback serialize the result")
                    .isEqualTo(2);
            assertThat(objectMapper.jsonParseCount())
                    .as("only tool argument execution uses ObjectMapper parsing")
                    .isEqualTo(1);
        }
    }

    @Test
    void skipsInterruptedLogPayloadWorkWhenInfoLoggingIsDisabled() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of("ok", true),
                        1));
        RecordingRecorder recorder = new RecordingRecorder();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);
        IOException cause = new IOException("websocket closed");
        MessageCountingUncheckedIOException failure =
                new MessageCountingUncheckedIOException(cause);
        List<String> events = new ArrayList<>();
        ToolCallEventSink throwingSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                events.add("started");
                throw failure;
            }

            @Override
            public void finished(
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
                events.add("finished");
            }
        };

        try (ToolLogCapture logs = new ToolLogCapture(Level.WARN)) {
            assertThatThrownBy(() -> service.generate(
                    "system",
                    "user",
                    new ToolCallContext(
                            "user-1",
                            "conversation-1",
                            "CHAT",
                            null,
                            throwingSink)))
                    .isSameAs(failure)
                    .hasCause(cause);

            assertThat(logs.messages()).isEmpty();
        }

        assertThat(failure.messageReadCount())
                .as("disabled INFO logging does not inspect interruption payload")
                .isZero();
        assertThat(tool.seenContext).isNull();
        assertThat(recorder.records).isEmpty();
        assertThat(events).containsExactly("started");
        assertThat(model.completeCalls).hasSize(1);
    }

    @Test
    void appenderFailureDoesNotInterruptToolLoopRecorderOrEvents() {
        FakeModel model = new FakeModel();
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-1",
                null,
                List.of(new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"))));
        model.enqueueComplete(new OpenAiChatCompletion(
                "response-2",
                "answer despite logging failure",
                List.of()));
        RecordingTool tool = RecordingTool.success(
                "query_rag_knowledge",
                ToolCallResult.success(
                        "query_rag_knowledge",
                        Map.of("ok", true),
                        1));
        RecordingRecorder recorder = new RecordingRecorder();
        List<String> events = new ArrayList<>();
        ToolCallingModelService service = service(
                model,
                new FakeRegistry(List.of(tool)),
                recorder,
                4);

        try (ToolLogCapture logs = new ToolLogCapture()) {
            ThrowingAppender throwingAppender = new ThrowingAppender(
                    "Authorization: Bearer appender-secret with sk-live-appender-secret");
            throwingAppender.start();
            logs.logger().addAppender(throwingAppender);
            try {
                String answer = service.generate(
                        "system",
                        "user",
                        context(events));

                assertThat(answer).isEqualTo("answer despite logging failure");
                assertThat(tool.seenContext).isNotNull();
                assertThat(recorder.records).hasSize(1);
                assertThat(events).hasSize(2);
                assertThat(events.get(0)).startsWith("started:query_rag_knowledge:");
                assertThat(events.get(1)).isEqualTo(
                        "finished:query_rag_knowledge:SUCCESS:1");
                assertThat(throwingAppender.invocationCount()).isGreaterThanOrEqualTo(2);
                assertThat(logs.messages())
                        .filteredOn(message -> message.startsWith(
                                "TOOL_CALL_LOG_FAILED "))
                        .hasSize(2)
                        .allSatisfy(message -> assertThat(message)
                                .contains("[REDACTED]")
                                .doesNotContain("appender-secret"));
                assertThat(logs.messages())
                        .noneMatch(message -> message.contains("appender-secret"));
            } finally {
                logs.logger().detachAppender(throwingAppender);
                throwingAppender.stop();
            }
        }
    }

    private static ToolCallingModelService service(
            FakeModel model,
            FunctionToolRegistry registry,
            ToolCallRecorder recorder,
            int maxRounds) {
        return service(
                model,
                registry,
                recorder,
                EvidenceRequirementPolicy.none(),
                maxRounds);
    }

    private static ToolCallingModelService service(
            FakeModel model,
            FunctionToolRegistry registry,
            ToolCallRecorder recorder,
            EvidenceRequirementPolicy evidenceRequirementPolicy,
            int maxRounds) {
        return new ToolCallingModelService(
                model,
                registry,
                recorder,
                new ToolCallingPromptPolicy(),
                evidenceRequirementPolicy,
                OBJECT_MAPPER,
                CLOCK,
                maxRounds,
                disabledEvidenceAnalysisPipeline(),
                new ToolEvidenceBatchMapper(OBJECT_MAPPER),
                new ToolEvidenceResultAssembler());
    }

    private static EvidenceAnalysisPipeline
            disabledEvidenceAnalysisPipeline() {
        return evidenceAnalysisPipeline(
                request -> {
                    throw new AssertionError("disabled model must not run");
                },
                record -> {
                },
                false);
    }

    private static ToolCallingModelService serviceWithEvidenceAnalysis(
            FakeModel model,
            FunctionToolRegistry registry,
            ToolCallRecorder recorder,
            RecordingEvidenceRecorder analysisRecorder,
            int maxRounds) {
        return new ToolCallingModelService(
                model,
                registry,
                recorder,
                new ToolCallingPromptPolicy(),
                EvidenceRequirementPolicy.none(),
                OBJECT_MAPPER,
                CLOCK,
                maxRounds,
                evidenceAnalysisPipeline(
                        new SelectingEvidenceModel(),
                        analysisRecorder,
                        true),
                new ToolEvidenceBatchMapper(OBJECT_MAPPER),
                new ToolEvidenceResultAssembler());
    }

    private static EvidenceAnalysisPipeline evidenceAnalysisPipeline(
            EvidenceAnalysisModel model,
            EvidenceAnalysisRecorder recorder,
            boolean enabled) {
        EvidenceAnalysisSettings settings = new EvidenceAnalysisSettings(
                enabled,
                20,
                3000,
                8,
                0.55);
        return new EvidenceAnalysisPipeline(
                model,
                recorder,
                new EvidenceNormalizer(UUID::randomUUID),
                new RuleBasedEvidenceFilter(),
                new EvidenceAnalysisPromptBuilder(
                        OBJECT_MAPPER,
                        settings.maxItemCharacters()),
                new EvidenceAnalysisResponseValidator(
                        OBJECT_MAPPER,
                        settings.minRelevanceScore(),
                        settings.maxSelectedItems()),
                new EvidenceResultAssembler(settings.maxSelectedItems()),
                settings,
                CLOCK,
                UUID::randomUUID);
    }

    private static ToolCallResult ragToolResult() {
        return ToolCallResult.success(
                "query_rag_knowledge",
                Map.of("chunks", List.of(Map.of(
                        "source", "guide.md",
                        "content", "rag evidence"))),
                1);
    }

    private static ToolCallResult databaseToolResult() {
        return ToolCallResult.success(
                "query_database",
                Map.of(
                        "queryCode", "active_users",
                        "fields", List.of("name"),
                        "rows", List.of(Map.of("name", "Ada"))),
                1);
    }

    private static ToolCallContext context(List<String> events) {
        ToolCallEventSink eventSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                events.add("started:" + toolName + ":" + message);
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                events.add("finished:" + toolName + ":" + status + ":" + evidenceCount);
            }
        };
        return new ToolCallContext(
                "user-1",
                "conversation-1",
                "INTERVIEW",
                "biz-1",
                eventSink);
    }

    private static JsonNode readTree(String json) {
        try {
            return OBJECT_MAPPER.readTree(json);
        }
        catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static String startedArguments(String message) {
        String marker = " arguments=";
        int startIndex = message.indexOf(marker);
        assertThat(startIndex).isNotNegative();
        return message.substring(startIndex + marker.length());
    }

    private static FinishedLogPayload finishedLogPayload(String message) {
        String resultMarker = " result=";
        String errorMarker = " error=";
        int resultStart = message.indexOf(resultMarker);
        int errorStart = message.lastIndexOf(errorMarker);
        assertThat(resultStart).isNotNegative();
        assertThat(errorStart).isGreaterThan(resultStart);
        return new FinishedLogPayload(
                message.substring(
                        resultStart + resultMarker.length(),
                        errorStart),
                message.substring(errorStart + errorMarker.length()));
    }

    private static void assertEncodedControlCharacters(String value) {
        assertThat(value).contains(
                "\\u0000",
                "\\u001B",
                "\\u0085",
                "\\u2028",
                "\\u2029");
    }

    private static void assertLogPayloadSafeAndBounded(String value) {
        assertLogTextSafe(value);
        assertThat(value.length())
                .isLessThanOrEqualTo(
                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);
    }

    private static void assertLogTextSafe(String value) {
        boolean safe = value.codePoints().noneMatch(codePoint ->
                Character.isISOControl(codePoint)
                        || codePoint == 0x0085
                        || codePoint == 0x2028
                        || codePoint == 0x2029);
        assertThat(safe).as("log text contains no raw control characters").isTrue();
    }

    private static Matcher matcher(Pattern pattern, String message) {
        Matcher matcher = pattern.matcher(message);
        assertThat(matcher.matches())
                .as("log line matches %s", pattern)
                .isTrue();
        return matcher;
    }

    private static String decodeStructuredLogValue(String value) {
        if (!value.startsWith("\"")) {
            return value;
        }
        return readTree(value).asText();
    }

    private static DynamicLogFields dynamicLogFields(
            String message,
            String event,
            String suffix) {
        String prefix = event + " id=";
        assertThat(message).startsWith(prefix);
        int businessTypeMarker = message.indexOf(" businessType=", prefix.length());
        assertThat(businessTypeMarker).isGreaterThan(prefix.length());
        UUID id = UUID.fromString(message.substring(prefix.length(), businessTypeMarker));

        LogField businessType = readLogField(
                message,
                businessTypeMarker + " businessType=".length());
        assertThat(message.startsWith(
                " conversationId=",
                businessType.endIndex())).isTrue();
        LogField conversationId = readLogField(
                message,
                businessType.endIndex() + " conversationId=".length());
        assertThat(message.startsWith(
                " tool=",
                conversationId.endIndex())).isTrue();
        LogField toolName = readLogField(
                message,
                conversationId.endIndex() + " tool=".length());
        assertThat(message.startsWith(
                suffix,
                toolName.endIndex())).isTrue();
        return new DynamicLogFields(
                id,
                businessType.value(),
                conversationId.value(),
                toolName.value());
    }

    private static LogField readLogField(String message, int startIndex) {
        if (message.charAt(startIndex) != '"') {
            int endIndex = message.indexOf(' ', startIndex);
            return new LogField(
                    message.substring(startIndex, endIndex),
                    endIndex);
        }

        boolean escaped = false;
        for (int index = startIndex + 1; index < message.length(); index++) {
            char character = message.charAt(index);
            if (escaped) {
                escaped = false;
            }
            else if (character == '\\') {
                escaped = true;
            }
            else if (character == '"') {
                return new LogField(
                        message.substring(startIndex, index + 1),
                        index + 1);
            }
        }
        throw new AssertionError("unterminated structured log value");
    }

    private record DynamicLogFields(
            UUID id,
            String businessType,
            String conversationId,
            String toolName) {
    }

    private record LogField(String value, int endIndex) {
    }

    private record FinishedLogPayload(String result, String error) {
    }

    private static final class MessageCountingUncheckedIOException
            extends UncheckedIOException {

        private int messageReadCount;

        private MessageCountingUncheckedIOException(IOException cause) {
            super(cause);
        }

        int messageReadCount() {
            return messageReadCount;
        }

        @Override
        public String getMessage() {
            messageReadCount++;
            return super.getMessage();
        }
    }

    private static final class CountingObjectMapper extends ObjectMapper {

        private int toolCallResultSerializationCount;
        private int jsonParseCount;

        int toolCallResultSerializationCount() {
            return toolCallResultSerializationCount;
        }

        int jsonParseCount() {
            return jsonParseCount;
        }

        @Override
        public String writeValueAsString(Object value)
                throws JsonProcessingException {
            if (value instanceof ToolCallResult) {
                toolCallResultSerializationCount++;
            }
            return super.writeValueAsString(value);
        }

        @Override
        public JsonNode readTree(String content)
                throws JsonProcessingException {
            jsonParseCount++;
            return super.readTree(content);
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

    private static final class SelectingEvidenceModel
            implements EvidenceAnalysisModel {

        @Override
        public EvidenceModelResponse analyze(EvidenceModelRequest request) {
            ObjectNode root = OBJECT_MAPPER.createObjectNode();
            root.put("summary", "tool evidence summary");
            root.putArray("keyFacts");
            root.putArray("conflicts");
            root.putArray("gaps");
            var assessments = root.putArray("evidenceAssessments");
            var selected = root.putArray("selectedEvidenceIds");
            root.putArray("rejectedEvidence");
            for (var evidence : request.evidence()) {
                ObjectNode assessment = assessments.addObject();
                assessment.put("evidenceId", evidence.id().toString());
                assessment.put("relevanceScore", 0.9);
                selected.add(evidence.id().toString());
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

    private static final class FakeModel implements OpenAiChatCompletionClient {

        private final Queue<OpenAiChatCompletion> completions = new ArrayDeque<>();
        private final Queue<StreamResponse> streamResponses = new ArrayDeque<>();
        private final List<List<OpenAiChatMessage>> completeCalls = new ArrayList<>();
        private final List<List<OpenAiChatMessage>> streamCalls = new ArrayList<>();

        void enqueueComplete(OpenAiChatCompletion completion) {
            completions.add(completion);
        }

        void enqueueStream(OpenAiChatCompletion completion, String... deltas) {
            streamResponses.add(new StreamResponse(completion, List.of(deltas)));
        }

        @Override
        public OpenAiChatCompletion complete(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools) {
            completeCalls.add(List.copyOf(messages));
            return completions.remove();
        }

        @Override
        public OpenAiChatCompletion completeStream(
                List<OpenAiChatMessage> messages,
                List<FunctionToolDefinition> tools,
                Consumer<String> onDelta) {
            streamCalls.add(List.copyOf(messages));
            StreamResponse response = streamResponses.remove();
            response.deltas().forEach(onDelta);
            return response.completion();
        }
    }

    private record StreamResponse(
            OpenAiChatCompletion completion,
            List<String> deltas) {
    }

    private static final class FakeRegistry implements FunctionToolRegistry {

        private final Map<String, FunctionTool> tools = new LinkedHashMap<>();
        private final List<FunctionToolDefinition> definitions;

        FakeRegistry(List<FunctionTool> tools) {
            tools.forEach(tool -> this.tools.put(tool.name(), tool));
            this.definitions = tools.stream()
                    .map(FunctionTool::definition)
                    .toList();
        }

        @Override
        public FunctionTool findRequired(String name) {
            FunctionTool tool = tools.get(name);
            if (tool == null) {
                throw new IllegalArgumentException("unknown function tool: " + name);
            }
            return tool;
        }

        @Override
        public List<FunctionToolDefinition> definitions() {
            return definitions;
        }
    }

    private static final class RecordingTool implements FunctionTool {

        private final FunctionToolDefinition definition;
        private final ToolCallResult result;
        private final RuntimeException exception;
        private String seenRawJson;
        private JsonNode seenJson;
        private ToolCallContext seenContext;

        private RecordingTool(
                String name,
                ToolCallResult result,
                RuntimeException exception) {
            this.definition = new FunctionToolDefinition(name, "test", Map.of("type", "object"));
            this.result = result;
            this.exception = exception;
        }

        static RecordingTool success(String name, ToolCallResult result) {
            return new RecordingTool(name, result, null);
        }

        static RecordingTool throwing(String name, RuntimeException exception) {
            return new RecordingTool(name, null, exception);
        }

        @Override
        public FunctionToolDefinition definition() {
            return definition;
        }

        @Override
        public ToolCallResult execute(
                ToolCallArguments arguments,
                ToolCallContext context) {
            seenRawJson = arguments.rawJson();
            seenJson = arguments.json();
            seenContext = context;
            if (exception != null) {
                throw exception;
            }
            return result;
        }
    }

    private static final class RecordingRecorder implements ToolCallRecorder {

        private final List<ToolCallRecord> records = new ArrayList<>();

        @Override
        public void record(ToolCallRecord record) {
            records.add(record);
        }
    }

    private static final class ThrowingRecorder implements ToolCallRecorder {

        private final String message;

        private ThrowingRecorder() {
            this("audit database unavailable");
        }

        private ThrowingRecorder(String message) {
            this.message = message;
        }

        @Override
        public void record(ToolCallRecord record) {
            throw new IllegalStateException(message);
        }
    }

    private static final class ToolLogCapture implements AutoCloseable {

        private final Logger logger =
                (Logger) LoggerFactory.getLogger(ToolCallingModelService.class);
        private final Level previousLevel = logger.getLevel();
        private final boolean previousAdditive = logger.isAdditive();
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        private ToolLogCapture() {
            this(Level.INFO);
        }

        private ToolLogCapture(Level level) {
            logger.setLevel(level);
            logger.setAdditive(false);
            appender.start();
            logger.addAppender(appender);
        }

        Logger logger() {
            return logger;
        }

        List<String> messages() {
            return appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
        }

        List<String> infoMessages() {
            return appender.list.stream()
                    .filter(event -> event.getLevel() == Level.INFO)
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
        }

        List<String> toolCallMessages() {
            return messages().stream()
                    .filter(message -> message.startsWith("TOOL_CALL_STARTED ")
                            || message.startsWith("TOOL_CALL_FINISHED "))
                    .toList();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            appender.stop();
            logger.setLevel(previousLevel);
            logger.setAdditive(previousAdditive);
        }
    }

    private static final class ThrowingAppender
            extends AppenderBase<ILoggingEvent> {

        private final String message;
        private int invocationCount;

        private ThrowingAppender(String message) {
            this.message = message;
        }

        int invocationCount() {
            return invocationCount;
        }

        @Override
        public void doAppend(ILoggingEvent eventObject) {
            invocationCount++;
            throw new IllegalStateException(message);
        }

        @Override
        protected void append(ILoggingEvent eventObject) {
        }
    }
}
