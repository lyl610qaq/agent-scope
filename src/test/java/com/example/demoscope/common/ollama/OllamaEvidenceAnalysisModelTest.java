package com.example.demoscope.common.ollama;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.llm.TokenUsageRecord;
import com.example.demoscope.common.llm.TokenUsageRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OllamaEvidenceAnalysisModelTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-23T12:00:00Z"),
            ZoneOffset.UTC);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void callsOpenAiEndpointAndRecordsOnlyAuditSafeEnvelope()
            throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        startServer(exchange -> {
            requestBody.set(new String(
                    exchange.getRequestBody().readAllBytes(),
                    UTF_8));
            respond(exchange, 200, """
                    {"id":"response-1","model":"qwen3:8b",
                     "choices":[{"message":{"role":"assistant",
                     "content":"{\\\"summary\\\":\\\"ok\\\"}"}}],
                     "usage":{"prompt_tokens":10,
                     "completion_tokens":5,"total_tokens":15}}
                    """);
        });
        RecordingTokenUsageRecorder recorder =
                new RecordingTokenUsageRecorder();
        OllamaEvidenceAnalysisModel model = model(
                recorder,
                Duration.ofSeconds(2));
        EvidenceItem item = evidence("evidence-secret-body");

        EvidenceModelResponse response =
                TokenUsageContextHolder.callWithContext(
                        new TokenUsageContext(
                                "user-42",
                                "conversation-a",
                                "CHAT",
                                null),
                        () -> model.analyze(new EvidenceModelRequest(
                                UUID.randomUUID(),
                                "system",
                                "user evidence-secret-body",
                                List.of(item))));

        assertThat(requestBody.get())
                .contains(
                        "qwen3:8b",
                        "evidence-secret-body",
                        "\"stream\":false");
        assertThat(response.content()).isEqualTo("{\"summary\":\"ok\"}");
        assertThat(response.totalTokens()).isEqualTo(15);
        assertThat(recorder.records).singleElement().satisfies(record -> {
            assertThat(record.userId()).isEqualTo("user-42");
            assertThat(record.purpose())
                    .isEqualTo(ModelCallPurpose.EVIDENCE_ANALYSIS);
            assertThat(record.rawRequestJson())
                    .contains(item.id().toString(), item.contentHash())
                    .doesNotContain("evidence-secret-body");
            assertThat(record.requestHash()).matches("[0-9a-f]{64}");
            assertThat(record.endpoint())
                    .isEqualTo("/v1/chat/completions");
            assertThat(record.totalTokens()).isEqualTo(15);
            assertThat(record.status()).isEqualTo("SUCCESS");
        });
        assertThat(ModelCallPurposeContextHolder.current())
                .isEqualTo(ModelCallPurpose.UNSPECIFIED);
    }

    @Test
    void mapsTimeoutAndConnectionFailure() throws Exception {
        startServer(exchange -> {
            try {
                Thread.sleep(300);
                respond(exchange, 200, validResponse());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        OllamaEvidenceAnalysisModel timeoutModel = model(
                new RecordingTokenUsageRecorder(),
                Duration.ofMillis(50));

        assertFailure(
                timeoutModel,
                EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT);

        int closedPort = server.getAddress().getPort();
        server.stop(0);
        server = null;
        OllamaEvidenceAnalysisModel unavailable = new OllamaEvidenceAnalysisModel(
                "http://127.0.0.1:" + closedPort,
                "qwen3:8b",
                Duration.ofMillis(200),
                objectMapper,
                record -> {
                },
                CLOCK);

        assertFailure(
                unavailable,
                EvidenceAnalysisFailureCode.OLLAMA_UNAVAILABLE);
    }

    @Test
    void mapsNonSuccessStatusWithoutExposingResponseBody() throws Exception {
        startServer(exchange -> respond(
                exchange,
                500,
                "response-secret-body"));

        assertThatThrownBy(() -> model(
                new RecordingTokenUsageRecorder(),
                Duration.ofSeconds(1)).analyze(request()))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .hasMessageNotContaining("response-secret-body")
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(EvidenceAnalysisFailureCode.OLLAMA_HTTP_ERROR);
    }

    @Test
    void rejectsMissingChoicesNonTextContentAndInvalidUsage()
            throws Exception {
        assertInvalidEnvelope("""
                {"id":"r","model":"qwen3:8b","choices":[],
                 "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                """);
        assertInvalidEnvelope("""
                {"id":"r","model":"qwen3:8b",
                 "choices":[{"message":{"content":{"value":"bad"}}}],
                 "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                """);
        assertInvalidEnvelope("""
                {"id":"r","model":"qwen3:8b",
                 "choices":[{"message":{"content":"{}"}}],
                 "usage":{"prompt_tokens":"1","completion_tokens":1,"total_tokens":2}}
                """);
    }

    @Test
    void rejectsUnsafeBaseUrlsAndAcceptsLoopbackRangeAndHttps() {
        assertThatThrownBy(() -> new OllamaEvidenceAnalysisModel(
                "http://192.168.1.10:11434",
                "qwen3:8b",
                Duration.ofSeconds(1),
                objectMapper,
                record -> {
                },
                CLOCK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> new OllamaEvidenceAnalysisModel(
                "http://user@127.0.0.1:11434?x=1#fragment",
                "qwen3:8b",
                Duration.ofSeconds(1),
                objectMapper,
                record -> {
                },
                CLOCK))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(new OllamaEvidenceAnalysisModel(
                "http://127.0.0.2:11434/",
                "qwen3:8b",
                Duration.ofSeconds(1),
                objectMapper,
                record -> {
                },
                CLOCK)).isNotNull();
        assertThat(new OllamaEvidenceAnalysisModel(
                "http://[::1]:11434/",
                "qwen3:8b",
                Duration.ofSeconds(1),
                objectMapper,
                record -> {
                },
                CLOCK)).isNotNull();
        assertThat(new OllamaEvidenceAnalysisModel(
                "https://ollama.example.test",
                "qwen3:8b",
                Duration.ofSeconds(1),
                objectMapper,
                record -> {
                },
                CLOCK)).isNotNull();
    }

    @Test
    void recorderFailureDoesNotReplaceModelFailure() throws Exception {
        startServer(exchange -> respond(exchange, 503, "unavailable"));
        TokenUsageRecorder throwingRecorder = record -> {
            throw new IllegalStateException("recorder failed");
        };

        assertThatThrownBy(() -> model(
                throwingRecorder,
                Duration.ofSeconds(1)).analyze(request()))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(EvidenceAnalysisFailureCode.OLLAMA_HTTP_ERROR);
    }

    @Test
    void recorderFailureAfterSuccessfulModelCallIsInvalidResponse()
            throws Exception {
        startServer(exchange -> respond(exchange, 200, validResponse()));
        TokenUsageRecorder throwingRecorder = record -> {
            throw new IllegalStateException("recorder failed");
        };

        assertThatThrownBy(() -> model(
                throwingRecorder,
                Duration.ofSeconds(1)).analyze(request()))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(
                        EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE);
    }

    private void assertInvalidEnvelope(String response) throws Exception {
        stopServer();
        startServer(exchange -> respond(exchange, 200, response));

        assertFailure(
                model(new RecordingTokenUsageRecorder(), Duration.ofSeconds(1)),
                EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE);
    }

    private void assertFailure(
            OllamaEvidenceAnalysisModel model,
            EvidenceAnalysisFailureCode code) {
        assertThatThrownBy(() -> model.analyze(request()))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(code);
    }

    private OllamaEvidenceAnalysisModel model(
            TokenUsageRecorder recorder,
            Duration timeout) {
        return new OllamaEvidenceAnalysisModel(
                baseUrl(),
                "qwen3:8b",
                timeout,
                objectMapper,
                recorder,
                CLOCK);
    }

    private EvidenceModelRequest request() {
        return new EvidenceModelRequest(
                UUID.randomUUID(),
                "system",
                "user",
                List.of(evidence("secret")));
    }

    private EvidenceItem evidence(String content) {
        return new EvidenceItem(
                UUID.fromString("00000000-0000-0000-0000-000000000201"),
                EvidenceSourceType.RAG,
                "guide.md",
                "Guide",
                content,
                Map.of(),
                "a".repeat(64),
                1,
                0.9);
    }

    private void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0);
        server.createContext("/v1/chat/completions", handler);
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String validResponse() {
        return """
                {"id":"response-1","model":"qwen3:8b",
                 "choices":[{"message":{"role":"assistant","content":"{}"}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                """;
    }

    private void respond(
            HttpExchange exchange,
            int status,
            String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().set(
                "Content-Type",
                "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static final class RecordingTokenUsageRecorder
            implements TokenUsageRecorder {

        private final List<TokenUsageRecord> records = new ArrayList<>();

        @Override
        public void record(TokenUsageRecord record) {
            records.add(record);
        }
    }
}
