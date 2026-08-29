package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentScopeChatTextModelToolCallTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-07-05T00:00:00Z"),
            ZoneOffset.UTC);

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsToolsAndParsesMultipleFunctionCallsWithUsage() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        startServer(exchange -> {
            body.set(readBody(exchange));
            respond(exchange, 200, """
                    {
                      "id":"chatcmpl-tool-1",
                      "choices":[{
                        "message":{
                          "role":"assistant",
                          "content":null,
                          "tool_calls":[
                            {
                              "id":"call-1",
                              "type":"function",
                              "function":{
                                "name":"search_component_evidence",
                                "arguments":"{\\"question\\":\\"Spring WebSocket auth\\"}"
                              }
                            },
                            {
                              "id":"call-2",
                              "type":"function",
                              "function":{
                                "name":"query_rag_knowledge",
                                "arguments":"{malformed"
                              }
                            }
                          ]
                        }
                      }],
                      "usage":{"prompt_tokens":10,"completion_tokens":4,"total_tokens":14}
                    }
                    """);
        });
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        CapturingRequestLogger requestLogger = new CapturingRequestLogger();
        AgentScopeChatTextModel model =
                model("test-api-key", recorder, requestLogger);
        List<FunctionToolDefinition> tools = List.of(
                definition("search_component_evidence"),
                definition("query_rag_knowledge"));

        OpenAiChatCompletion completion =
                ModelCallPurposeContextHolder.callWithPurpose(
                        ModelCallPurpose.CHAT_RESPONSE,
                        () -> model.complete(
                                List.of(
                                        OpenAiChatMessage.system("system"),
                                        OpenAiChatMessage.user("user")),
                                tools));

        JsonNode request = OBJECT_MAPPER.readTree(body.get());
        assertThat(request.path("stream").asBoolean()).isFalse();
        assertThat(request.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(request.path("tools")).hasSize(2);
        assertThat(request.path("tools").get(0).path("type").asText())
                .isEqualTo("function");
        assertThat(request.path("tools").get(0).path("function").path("parameters")
                .path("type").asText()).isEqualTo("object");
        assertThat(requestLogger.streamModes).containsExactly(false);
        assertThat(requestLogger.toolCounts).containsExactly(2);
        assertThat(requestLogger.requestBodies).containsExactly(body.get());
        assertThat(completion.responseId()).isEqualTo("chatcmpl-tool-1");
        assertThat(completion.content()).isNull();
        assertThat(completion.toolCalls())
                .extracting(OpenAiToolCall::functionName)
                .containsExactly("search_component_evidence", "query_rag_knowledge");
        assertThat(completion.toolCalls().get(1).argumentsJson()).isEqualTo("{malformed");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.responseId()).isEqualTo("chatcmpl-tool-1");
            assertThat(record.promptTokens()).isEqualTo(10);
            assertThat(record.completionTokens()).isEqualTo(4);
            assertThat(record.totalTokens()).isEqualTo(14);
            assertThat(record.status()).isEqualTo("SUCCESS");
            assertThat(record.purpose())
                    .isEqualTo(ModelCallPurpose.CHAT_RESPONSE);
        });
    }

    @Test
    void streamsTextWithToolsInOneRecordedRequest() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        startServer(exchange -> {
            body.set(readBody(exchange));
            respond(exchange, 200, """
                    data: {"id":"chatcmpl-text-stream-1","choices":[{"delta":{"content":"hello"}}]}

                    data: {"id":"chatcmpl-text-stream-1","choices":[{"delta":{"content":" world"}}]}

                    data: {"id":"chatcmpl-text-stream-1","choices":[],"usage":{"prompt_tokens":7,"completion_tokens":8,"total_tokens":15}}

                    data: [DONE]

                    """);
        });
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        CapturingRequestLogger requestLogger = new CapturingRequestLogger();
        AgentScopeChatTextModel model =
                model("test-api-key", recorder, requestLogger);
        List<String> deltas = new ArrayList<>();

        OpenAiChatCompletion completion = model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                List.of(definition("query_rag_knowledge")),
                deltas::add);

        JsonNode request = OBJECT_MAPPER.readTree(body.get());
        assertThat(request.path("stream").asBoolean()).isTrue();
        assertThat(request.path("stream_options").path("include_usage").asBoolean())
                .isTrue();
        assertThat(request.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(request.path("tools")).hasSize(1);
        assertThat(requestLogger.streamModes).containsExactly(true);
        assertThat(requestLogger.toolCounts).containsExactly(1);
        assertThat(requestLogger.requestBodies).containsExactly(body.get());
        assertThat(deltas).containsExactly("hello", " world");
        assertThat(completion.responseId()).isEqualTo("chatcmpl-text-stream-1");
        assertThat(completion.content()).isEqualTo("hello world");
        assertThat(completion.toolCalls()).isEmpty();
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.responseId()).isEqualTo("chatcmpl-text-stream-1");
            assertThat(record.promptTokens()).isEqualTo(7);
            assertThat(record.completionTokens()).isEqualTo(8);
            assertThat(record.totalTokens()).isEqualTo(15);
            assertThat(record.streaming()).isTrue();
            assertThat(record.status()).isEqualTo("SUCCESS");
        });
    }

    @Test
    void aggregatesStreamedToolCallFieldsByIndexWithoutTextDeltas() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                data: {"id":"chatcmpl-tool-stream-1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-","type":"fun","function":{"name":"query_rag_","arguments":"{\\"query\\":"}}]}}]}

                data: {"id":"chatcmpl-tool-stream-1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"1","type":"ction","function":{"name":"knowledge","arguments":"\\"HashMap\\"}"}}]}}]}

                data: {"id":"chatcmpl-tool-stream-1","choices":[],"usage":{"prompt_tokens":11,"completion_tokens":6,"total_tokens":17}}

                data: [DONE]

                """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);
        List<String> deltas = new ArrayList<>();

        OpenAiChatCompletion completion = model.completeStream(
                List.of(OpenAiChatMessage.user("find HashMap")),
                List.of(definition("query_rag_knowledge")),
                deltas::add);

        assertThat(deltas).isEmpty();
        assertThat(completion.responseId()).isEqualTo("chatcmpl-tool-stream-1");
        assertThat(completion.content()).isNull();
        assertThat(completion.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.id()).isEqualTo("call-1");
            assertThat(call.functionName()).isEqualTo("query_rag_knowledge");
            assertThat(call.argumentsJson()).isEqualTo("{\"query\":\"HashMap\"}");
        });
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.responseId()).isEqualTo("chatcmpl-tool-stream-1");
            assertThat(record.totalTokens()).isEqualTo(17);
            assertThat(record.status()).isEqualTo("SUCCESS");
        });
    }

    @Test
    void ordersInterleavedStreamedToolCallsByIndex() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                data: {"id":"chatcmpl-tool-stream-2","choices":[{"delta":{"tool_calls":[{"index":1,"id":"call-2","type":"function","function":{"name":"query_database","arguments":"{\\"query\\":"}},{"index":0,"id":"call-1","type":"function","function":{"name":"query_rag_knowledge","arguments":"{\\"query\\":"}}]}}]}

                data: {"id":"chatcmpl-tool-stream-2","choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"HashMap\\"}"}},{"index":1,"function":{"arguments":"\\"sessions\\"}"}}]}}]}

                data: [DONE]

                """));
        AgentScopeChatTextModel model =
                model("test-api-key", new CapturingTokenUsageRecorder());
        List<String> deltas = new ArrayList<>();

        OpenAiChatCompletion completion = model.completeStream(
                List.of(OpenAiChatMessage.user("find data")),
                List.of(
                        definition("query_rag_knowledge"),
                        definition("query_database")),
                deltas::add);

        assertThat(deltas).isEmpty();
        assertThat(completion.toolCalls()).containsExactly(
                new OpenAiToolCall(
                        "call-1",
                        "query_rag_knowledge",
                        "{\"query\":\"HashMap\"}"),
                new OpenAiToolCall(
                        "call-2",
                        "query_database",
                        "{\"query\":\"sessions\"}"));
    }

    @Test
    void rejectsStreamThatMixesTextAndToolCallsInOneCompletion() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                data: {"id":"chatcmpl-mixed-stream-1","choices":[{"delta":{"content":"visible text"}}]}

                data: {"id":"chatcmpl-mixed-stream-1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-response-secret","type":"function","function":{"name":"query_rag_knowledge","arguments":"{}"}}]}}]}

                data: [DONE]

                """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                List.of(definition("query_rag_knowledge")),
                deltas::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream mixes content and tool calls.")
                .hasMessageNotContaining("response-secret");
        assertThat(deltas).containsExactly("visible text");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream mixes content and tool calls.")
                    .doesNotContain("response-secret");
        });
    }

    @Test
    void rejectsStreamThatAddsTextAfterToolCallFragments() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                data: {"id":"chatcmpl-mixed-stream-2","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"query_rag_knowledge","arguments":"{}"}}]}}]}

                data: {"id":"chatcmpl-mixed-stream-2","choices":[{"delta":{"content":"unverified text"}}]}

                data: [DONE]

                """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                List.of(definition("query_rag_knowledge")),
                deltas::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream mixes content and tool calls.");
        assertThat(deltas).isEmpty();
        assertThat(recorder.records).singleElement().satisfies(record ->
                assertThat(record.status()).isEqualTo("FAILED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"index\":0,\"type\":\"function\",\"function\":{\"name\":\"query_database\",\"arguments\":\"response-secret\"}}",
            "{\"index\":0,\"id\":\"call-response-secret\",\"function\":{\"name\":\"query_database\",\"arguments\":\"{}\"}}",
            "{\"index\":0,\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"arguments\":\"response-secret\"}}"
    })
    void rejectsStreamedToolCallMissingRequiredIdentityField(String toolCallFragment)
            throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                "data: {\"id\":\"chatcmpl-invalid-tool-stream\","
                        + "\"choices\":[{\"delta\":{\"tool_calls\":["
                        + toolCallFragment
                        + "]}}]}\n\ndata: [DONE]\n\n"));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                List.of(definition("query_database")),
                ignored -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream contains an invalid tool call.")
                .hasMessageNotContaining("response-secret");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream contains an invalid tool call.")
                    .doesNotContain("response-secret");
        });
    }

    @Test
    void serializesAssistantToolCallsAndToolResultMessagesForSecondRound() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        startServer(exchange -> {
            body.set(readBody(exchange));
            respond(exchange, 200, """
                    {
                      "id":"chatcmpl-final-1",
                      "choices":[{"message":{"role":"assistant","content":"final answer"}}],
                      "usage":{"prompt_tokens":20,"completion_tokens":3,"total_tokens":23}
                    }
                    """);
        });
        AgentScopeChatTextModel model =
                model("test-api-key", new CapturingTokenUsageRecorder());
        OpenAiToolCall call = new OpenAiToolCall(
                "call-1",
                "query_database",
                "{\"queryCode\":\"interview_session_summary\"}");

        OpenAiChatCompletion completion = model.complete(
                List.of(
                        OpenAiChatMessage.user("show my session"),
                        OpenAiChatMessage.assistant(null, List.of(call)),
                        OpenAiChatMessage.tool(
                                "call-1",
                                "query_database",
                                "{\"status\":\"SUCCESS\",\"rows\":[]}")),
                List.of(definition("query_database")));

        JsonNode messages = OBJECT_MAPPER.readTree(body.get()).path("messages");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("assistant");
        assertThat(messages.get(1).path("content").isNull()).isTrue();
        assertThat(messages.get(1).path("tool_calls").get(0).path("function")
                .path("name").asText()).isEqualTo("query_database");
        assertThat(messages.get(2).path("role").asText()).isEqualTo("tool");
        assertThat(messages.get(2).path("tool_call_id").asText()).isEqualTo("call-1");
        assertThat(messages.get(2).path("name").asText()).isEqualTo("query_database");
        assertThat(completion.content()).isEqualTo("final answer");
        assertThat(completion.toolCalls()).isEmpty();
    }

    @Test
    void sanitizesRecordedRawRequestAndRejectsInvalidApiKeyBeforeSending() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            respond(exchange, 200, """
                    {"id":"chatcmpl-1","choices":[{"message":{"content":"ok"}}]}
                    """);
        });
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        model.complete(
                List.of(OpenAiChatMessage.user("token=audit-secret")),
                List.of());

        assertThat(recorder.records).singleElement().satisfies(record ->
                assertThat(record.rawRequestJson())
                        .contains("[REDACTED]")
                        .doesNotContain("audit-secret"));
        AgentScopeChatTextModel invalid =
                model("header-secret\r\nInjected: true", new CapturingTokenUsageRecorder());
        assertThatThrownBy(() -> invalid.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI API key is invalid")
                .hasMessageNotContaining("header-secret");
        assertThat(requests).hasValue(1);
    }

    @Test
    void rejectsApiKeysWithWhitespaceBeforeSending() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            respond(exchange, 200, """
                    {"id":"chatcmpl-1","choices":[{"message":{"content":"ok"}}]}
                    """);
        });
        AgentScopeChatTextModel model =
                model(" test-api-key", new CapturingTokenUsageRecorder());

        assertThatThrownBy(() -> model.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI API key is invalid");
        assertThat(requests).hasValue(0);
    }

    @Test
    void rejectsHttpErrorsWithoutLeakingResponseBody() throws Exception {
        startServer(exchange -> respond(
                exchange,
                500,
                "{\"error\":\"gateway token=response-secret\"}"));
        AgentScopeChatTextModel model =
                model("test-api-key", new CapturingTokenUsageRecorder());

        assertThatThrownBy(() -> model.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTP 500")
                .hasMessageNotContaining("response-secret");
    }

    @Test
    void rejectsHttpHostThatOnlyStartsWithLoopbackPrefix() {
        assertThatThrownBy(() -> new AgentScopeChatTextModel(
                "test-api-key",
                "test-model",
                "http://127.attacker.example/v1",
                new OpenAiRequestLogger()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("OpenAI base URL must use HTTPS.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost/v1",
            "http://127.255.255.254/v1",
            "http://[::1]/v1"
    })
    void allowsHttpForLiteralLoopbackHosts(String baseUrl) {
        assertThatCode(() -> new AgentScopeChatTextModel(
                "test-api-key",
                "test-model",
                baseUrl,
                new OpenAiRequestLogger()))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"choices\":{\"secret\":\"response-secret\"}}",
            "{\"choices\":[\"response-secret\"]}",
            "{\"choices\":[{\"secret\":\"response-secret\"}]}",
            "{\"choices\":[{\"delta\":{\"content\":{\"secret\":\"response-secret\"}}}]}"
    })
    void rejectsMalformedStreamingChoicesWithFixedSafeFailure(String payload)
            throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                "data: " + payload + "\n\ndata: [DONE]\n\n"));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                ignored -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream response is invalid.")
                .hasMessageNotContaining("response-secret");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream response is invalid.");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[]",
            "{\"id\":\"response-secret\"}"
    })
    void rejectsNonObjectAndOrdinaryStreamingChunksWithoutChoices(String payload)
            throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                "data: " + payload + "\n\ndata: [DONE]\n\n"));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                ignored -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream response is invalid.")
                .hasMessageNotContaining("response-secret");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream response is invalid.");
        });
    }

    @Test
    void rejectsEmptyStreamingChoicesWithoutUsage() throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                "data: {\"choices\":[]}\n\ndata: [DONE]\n\n"));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                ignored -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream response is invalid.");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream response is invalid.");
        });
    }

    @Test
    void allowsStreamingUsageChunkWithoutChoices() throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                """
                        data: {"usage":{"prompt_tokens":2,"completion_tokens":3,"total_tokens":5}}

                        data: [DONE]

                        """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                ignored -> { });

        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("SUCCESS");
            assertThat(record.promptTokens()).isEqualTo(2);
            assertThat(record.completionTokens()).isEqualTo(3);
            assertThat(record.totalTokens()).isEqualTo(5);
        });
    }

    @Test
    void rejectsStreamThatEndsBeforeDoneMarker() throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                """
                        data: {"id":"chatcmpl-truncated-1","choices":[{"delta":{"content":"partial"}}],"usage":{"prompt_tokens":4,"completion_tokens":1,"total_tokens":5}}

                        """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                List.of(),
                deltas::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream ended before [DONE].");

        assertThat(deltas).containsExactly("partial");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.responseId()).isEqualTo("chatcmpl-truncated-1");
            assertThat(record.promptTokens()).isEqualTo(4);
            assertThat(record.completionTokens()).isEqualTo(1);
            assertThat(record.totalTokens()).isEqualTo(5);
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream ended before [DONE].");
        });
    }

    @Test
    void preservesStreamingMetadataWhenLaterChunkFails() throws Exception {
        startServer(exchange -> respond(
                exchange,
                200,
                """
                        data: {"id":"chatcmpl-stream-failed-1","choices":[{"delta":{"content":"hello"}}],"usage":{"prompt_tokens":21,"completion_tokens":8,"total_tokens":29}}

                        data: {"choices":{"secret":"response-secret"}}

                        data: [DONE]

                        """));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                deltas::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream response is invalid.")
                .hasMessageNotContaining("response-secret");
        assertThat(deltas).containsExactly("hello");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.responseId()).isEqualTo("chatcmpl-stream-failed-1");
            assertThat(record.promptTokens()).isEqualTo(21);
            assertThat(record.completionTokens()).isEqualTo(8);
            assertThat(record.totalTokens()).isEqualTo(29);
            assertThat(record.usageJson()).contains("\"total_tokens\":29");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream response is invalid.")
                    .doesNotContain("response-secret");
        });
    }

    @Test
    void preservesStreamingMetadataWhenBodyReadFailsAfterUsageChunk() {
        byte[] firstChunk = """
                data: {"id":"chatcmpl-stream-io-1","choices":[{"delta":{"content":"hello"}}],"usage":{"prompt_tokens":31,"completion_tokens":7,"total_tokens":38}}

                """.getBytes(StandardCharsets.UTF_8);
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = new AgentScopeChatTextModel(
                "test-api-key",
                "test-model",
                "http://127.0.0.1/v1",
                new OpenAiRequestLogger(),
                recorder,
                CLOCK,
                new FailingStreamHttpClient(firstChunk));
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                deltas::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream request failed.")
                .hasMessageNotContaining("response-secret");
        assertThat(deltas).containsExactly("hello");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.responseId()).isEqualTo("chatcmpl-stream-io-1");
            assertThat(record.promptTokens()).isEqualTo(31);
            assertThat(record.completionTokens()).isEqualTo(7);
            assertThat(record.totalTokens()).isEqualTo(38);
            assertThat(record.usageJson()).contains("\"total_tokens\":38");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream request failed.")
                .doesNotContain("response-secret");
        });
    }

    @Test
    void hidesSendIOExceptionCauseForNonStreamingRequests() {
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = new AgentScopeChatTextModel(
                "test-api-key",
                "test-model",
                "http://127.0.0.1/v1",
                new OpenAiRequestLogger(),
                recorder,
                CLOCK,
                new FailingStreamHttpClient(
                        new IOException("socket token=response-secret")));

        Throwable thrown = catchThrowable(() -> model.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()));

        assertThat(thrown)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible request failed.");
        assertThat(throwableMessages(thrown))
                .contains("OpenAI compatible request failed.", "Network request failed.")
                .noneMatch(message -> message.contains("response-secret"));
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible request failed.")
                    .doesNotContain("response-secret");
        });
    }

    @Test
    void hidesSendIOExceptionCauseForStreamingRequests() {
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = new AgentScopeChatTextModel(
                "test-api-key",
                "test-model",
                "http://127.0.0.1/v1",
                new OpenAiRequestLogger(),
                recorder,
                CLOCK,
                new FailingStreamHttpClient(
                        new IOException("socket token=response-secret")));

        Throwable thrown = catchThrowable(() -> model.completeStream(
                List.of(OpenAiChatMessage.user("hello")),
                ignored -> { }));

        assertThat(thrown)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI compatible stream request failed.");
        assertThat(throwableMessages(thrown))
                .contains(
                        "OpenAI compatible stream request failed.",
                        "Network request failed.")
                .noneMatch(message -> message.contains("response-secret"));
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.errorMessage())
                    .isEqualTo("OpenAI compatible stream request failed.")
                    .doesNotContain("response-secret");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id\":\"chatcmpl-failed-1\",\"choices\":{\"secret\":\"response-secret\"},\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":4,\"total_tokens\":15}}",
            "{\"id\":\"chatcmpl-failed-1\",\"choices\":[{\"message\":\"response-secret\"}],\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":4,\"total_tokens\":15}}",
            "{\"id\":\"chatcmpl-failed-1\",\"choices\":[{\"message\":{\"content\":null,\"tool_calls\":[{\"secret\":\"response-secret\"}]}}],\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":4,\"total_tokens\":15}}"
    })
    void preservesResponseMetadataWhenNonStreamingValidationFails(String responseBody)
            throws Exception {
        startServer(exchange -> respond(exchange, 200, responseBody));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("response-secret");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.responseId()).isEqualTo("chatcmpl-failed-1");
            assertThat(record.promptTokens()).isEqualTo(11);
            assertThat(record.completionTokens()).isEqualTo(4);
            assertThat(record.totalTokens()).isEqualTo(15);
            assertThat(record.usageJson()).contains("\"total_tokens\":15");
            assertThat(record.errorMessage()).doesNotContain("response-secret");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"choices\":{\"secret\":\"response-secret\"},\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5,\"total_tokens\":17}}",
            "{\"id\":42,\"choices\":{\"secret\":\"response-secret\"},\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5,\"total_tokens\":17}}"
    })
    void preservesUsageWhenNonStreamingValidationFailsWithoutValidResponseId(
            String responseBody) throws Exception {
        startServer(exchange -> respond(exchange, 200, responseBody));
        CapturingTokenUsageRecorder recorder = new CapturingTokenUsageRecorder();
        AgentScopeChatTextModel model = model("test-api-key", recorder);

        assertThatThrownBy(() -> model.complete(
                List.of(OpenAiChatMessage.user("hello")),
                List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("response-secret");
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.status()).isEqualTo("FAILED");
            assertThat(record.responseId()).isNull();
            assertThat(record.promptTokens()).isEqualTo(12);
            assertThat(record.completionTokens()).isEqualTo(5);
            assertThat(record.totalTokens()).isEqualTo(17);
            assertThat(record.usageJson()).contains("\"total_tokens\":17");
            assertThat(record.errorMessage()).doesNotContain("response-secret");
        });
    }

    private FunctionToolDefinition definition(String name) {
        return new FunctionToolDefinition(
                name,
                "test tool",
                Map.of("type", "object", "properties", Map.of()));
    }

    private AgentScopeChatTextModel model(
            String apiKey,
            TokenUsageRecorder recorder) {
        return model(apiKey, recorder, new OpenAiRequestLogger());
    }

    private AgentScopeChatTextModel model(
            String apiKey,
            TokenUsageRecorder recorder,
            OpenAiRequestLogger requestLogger) {
        return new AgentScopeChatTextModel(
                apiKey,
                "test-model",
                baseUrl() + "/v1/",
                requestLogger,
                recorder,
                CLOCK);
    }

    private void startServer(ExchangeHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> handler.handle(exchange));
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private List<String> throwableMessages(Throwable throwable) {
        List<String> messages = new ArrayList<>();
        Throwable current = throwable;
        while (current != null) {
            if (current.getMessage() != null) {
                messages.add(current.getMessage());
            }
            current = current.getCause();
        }
        return messages;
    }

    @FunctionalInterface
    private interface ExchangeHandler {

        void handle(HttpExchange exchange) throws IOException;
    }

    private static final class CapturingTokenUsageRecorder implements TokenUsageRecorder {

        private final List<TokenUsageRecord> records = new ArrayList<>();

        @Override
        public void record(TokenUsageRecord record) {
            records.add(record);
        }
    }

    private static final class CapturingRequestLogger
            extends OpenAiRequestLogger {

        private final List<Boolean> streamModes = new ArrayList<>();
        private final List<Integer> toolCounts = new ArrayList<>();
        private final List<String> requestBodies = new ArrayList<>();

        @Override
        public void logModelRequest(
                String apiKey,
                String completionsUrl,
                String modelName,
                boolean stream,
                int toolCount,
                String requestBody) {
            streamModes.add(stream);
            toolCounts.add(toolCount);
            requestBodies.add(requestBody);
        }
    }

    private static final class FailingStreamHttpClient extends HttpClient {

        private final byte[] firstChunk;
        private final IOException sendFailure;

        FailingStreamHttpClient(byte[] firstChunk) {
            this.firstChunk = firstChunk;
            this.sendFailure = null;
        }

        FailingStreamHttpClient(IOException sendFailure) {
            this.firstChunk = null;
            this.sendFailure = sendFailure;
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            return null;
        }

        @Override
        public SSLParameters sslParameters() {
            return null;
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler) throws IOException {
            if (sendFailure != null) {
                throw sendFailure;
            }
            HttpResponse<InputStream> response = new StaticHttpResponse(
                    request,
                    new FailingAfterBytesInputStream(firstChunk));
            return (HttpResponse<T>) response;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler) {
            throw new UnsupportedOperationException("async is not used");
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler,
                HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            throw new UnsupportedOperationException("async is not used");
        }
    }

    private static final class StaticHttpResponse
            implements HttpResponse<InputStream> {

        private final HttpRequest request;
        private final InputStream body;

        StaticHttpResponse(HttpRequest request, InputStream body) {
            this.request = request;
            this.body = body;
        }

        @Override
        public int statusCode() {
            return 200;
        }

        @Override
        public HttpRequest request() {
            return request;
        }

        @Override
        public Optional<HttpResponse<InputStream>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (name, value) -> true);
        }

        @Override
        public InputStream body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    private static final class FailingAfterBytesInputStream extends InputStream {

        private final byte[] bytes;
        private int index;
        private boolean failed;

        FailingAfterBytesInputStream(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public int read() throws IOException {
            if (index < bytes.length) {
                return bytes[index++] & 0xff;
            }
            if (!failed) {
                failed = true;
                throw new IOException("socket token=response-secret");
            }
            return -1;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (index < bytes.length) {
                int count = Math.min(length, bytes.length - index);
                System.arraycopy(bytes, index, buffer, offset, count);
                index += count;
                return count;
            }
            if (!failed) {
                failed = true;
                throw new IOException("socket token=response-secret");
            }
            return -1;
        }
    }
}
