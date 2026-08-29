package com.example.demoscope.common.ollama;

import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.llm.TokenUsageRecord;
import com.example.demoscope.common.llm.TokenUsageRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public final class OllamaEvidenceAnalysisModel
        implements EvidenceAnalysisModel {

    private static final String ENDPOINT = "/v1/chat/completions";

    private final URI baseUri;
    private final URI completionsUri;
    private final String modelName;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final TokenUsageRecorder tokenUsageRecorder;
    private final Clock clock;
    private final HttpClient httpClient;

    public OllamaEvidenceAnalysisModel(
            String baseUrl,
            String modelName,
            Duration timeout,
            ObjectMapper objectMapper,
            TokenUsageRecorder tokenUsageRecorder,
            Clock clock) {
        this.baseUri = normalizeBaseUri(baseUrl);
        this.completionsUri = URI.create(baseUri.toString() + ENDPOINT);
        this.modelName = requireText(modelName, "modelName");
        this.timeout = requirePositive(timeout, "timeout");
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "objectMapper");
        this.tokenUsageRecorder = Objects.requireNonNull(
                tokenUsageRecorder,
                "tokenUsageRecorder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();
    }

    @Override
    public EvidenceModelResponse analyze(EvidenceModelRequest request) {
        Objects.requireNonNull(request, "request");
        return ModelCallPurposeContextHolder.callWithPurpose(
                ModelCallPurpose.EVIDENCE_ANALYSIS,
                () -> executeRecorded(request));
    }

    private EvidenceModelResponse executeRecorded(
            EvidenceModelRequest request) {
        String requestBody = requestBody(request);
        Instant startedAt = clock.instant();
        EvidenceModelResponse response = null;
        EvidenceAnalysisModelException operationFailure = null;
        try {
            response = send(requestBody);
        } catch (EvidenceAnalysisModelException exception) {
            operationFailure = exception;
        }

        try {
            record(
                    request,
                    requestBody,
                    response,
                    operationFailure,
                    startedAt,
                    clock.instant());
        } catch (RuntimeException recorderFailure) {
            if (operationFailure != null) {
                operationFailure.addSuppressed(new IllegalStateException(
                        "Token usage recording failed."));
                throw operationFailure;
            }
            throw new EvidenceAnalysisModelException(
                    EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE,
                    "Token usage recording failed.");
        }

        if (operationFailure != null) {
            throw operationFailure;
        }
        return response;
    }

    private EvidenceModelResponse send(String requestBody) {
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(completionsUri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        requestBody,
                        StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofString(
                            StandardCharsets.UTF_8));
        } catch (HttpTimeoutException exception) {
            throw failure(
                    EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                    "Ollama evidence analysis timed out.",
                    exception);
        } catch (ConnectException exception) {
            throw failure(
                    EvidenceAnalysisFailureCode.OLLAMA_UNAVAILABLE,
                    "Ollama evidence analysis is unavailable.",
                    exception);
        } catch (IOException exception) {
            throw failure(
                    EvidenceAnalysisFailureCode.OLLAMA_UNAVAILABLE,
                    "Ollama evidence analysis is unavailable.",
                    exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw failure(
                    EvidenceAnalysisFailureCode.OLLAMA_UNAVAILABLE,
                    "Ollama evidence analysis was interrupted.",
                    exception);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new EvidenceAnalysisModelException(
                    EvidenceAnalysisFailureCode.OLLAMA_HTTP_ERROR,
                    "Ollama evidence analysis failed with HTTP "
                            + response.statusCode() + ".");
        }
        return parseResponse(response.body());
    }

    private EvidenceModelResponse parseResponse(String responseBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody);
        } catch (JsonProcessingException exception) {
            throw invalidResponse();
        }
        if (root == null || !root.isObject()) {
            throw invalidResponse();
        }
        String responseId = requireResponseText(root.get("id"));
        String responseModel = requireResponseText(root.get("model"));
        JsonNode choices = root.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw invalidResponse();
        }
        JsonNode message = choices.get(0).get("message");
        if (message == null || !message.isObject()) {
            throw invalidResponse();
        }
        String content = requireResponseText(message.get("content"));

        JsonNode usage = root.get("usage");
        if (usage == null || !usage.isObject()) {
            throw invalidResponse();
        }
        int promptTokens = requireTokenCount(usage, "prompt_tokens");
        int completionTokens = requireTokenCount(
                usage,
                "completion_tokens");
        int totalTokens = requireTokenCount(usage, "total_tokens");

        return new EvidenceModelResponse(
                responseModel,
                responseId,
                content,
                promptTokens,
                completionTokens,
                totalTokens,
                usage.toString());
    }

    private String requestBody(EvidenceModelRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", modelName);
        body.put("stream", false);
        ArrayNode messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", request.systemPrompt());
        messages.addObject()
                .put("role", "user")
                .put("content", request.userPrompt());
        return body.toString();
    }

    private void record(
            EvidenceModelRequest request,
            String requestBody,
            EvidenceModelResponse response,
            EvidenceAnalysisModelException failure,
            Instant startedAt,
            Instant completedAt) {
        TokenUsageContext context = TokenUsageContextHolder.current();
        tokenUsageRecorder.record(new TokenUsageRecord(
                UUID.randomUUID(),
                context.userId(),
                context.conversationId(),
                context.businessType(),
                context.businessId(),
                ModelCallPurposeContextHolder.current(),
                modelName,
                baseUri.toString(),
                ENDPOINT,
                false,
                safeAuditEnvelope(request),
                sha256(requestBody),
                response == null ? null : response.responseId(),
                response == null ? null : response.promptTokens(),
                response == null ? null : response.completionTokens(),
                response == null ? null : response.totalTokens(),
                response == null ? null : response.usageJson(),
                failure == null ? "SUCCESS" : "FAILED",
                failure == null ? null : failure.getMessage(),
                startedAt,
                completedAt));
    }

    private String safeAuditEnvelope(EvidenceModelRequest request) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("batchId", request.batchId().toString());
        envelope.put("model", modelName);
        ArrayNode evidence = envelope.putArray("evidence");
        for (EvidenceItem item : request.evidence()) {
            evidence.addObject()
                    .put("id", item.id().toString())
                    .put("contentHash", item.contentHash());
        }
        return envelope.toString();
    }

    private int requireTokenCount(JsonNode usage, String field) {
        JsonNode value = usage.get(field);
        if (value == null
                || !value.isIntegralNumber()
                || !value.canConvertToInt()
                || value.intValue() < 0) {
            throw invalidResponse();
        }
        return value.intValue();
    }

    private String requireResponseText(JsonNode value) {
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw invalidResponse();
        }
        return value.asText();
    }

    private EvidenceAnalysisModelException invalidResponse() {
        return new EvidenceAnalysisModelException(
                EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE,
                "Ollama evidence analysis response is invalid.");
    }

    private EvidenceAnalysisModelException failure(
            EvidenceAnalysisFailureCode code,
            String message,
            Exception cause) {
        return new EvidenceAnalysisModelException(code, message, cause);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }

    private static URI normalizeBaseUri(String baseUrl) {
        String value = requireText(baseUrl, "baseUrl");
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException(
                    "Ollama base URL is invalid.");
        }
        if (!uri.isAbsolute()
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "Ollama base URL is invalid.");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)
                && (!("http".equals(scheme)) || !isLoopback(uri.getHost()))) {
            throw new IllegalArgumentException(
                    "Ollama base URL must use HTTPS outside loopback.");
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        try {
            return new URI(value);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException(
                    "Ollama base URL is invalid.");
        }
    }

    private static boolean isLoopback(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return "localhost".equals(normalized)
                || "::1".equals(normalized)
                || "0:0:0:0:0:0:0:1".equals(normalized)
                || isIpv4LoopbackLiteral(normalized);
    }

    private static boolean isIpv4LoopbackLiteral(String host) {
        String[] octets = host.split("\\.", -1);
        if (octets.length != 4 || !"127".equals(octets[0])) {
            return false;
        }
        for (String octet : octets) {
            if (!isDecimalOctet(octet)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDecimalOctet(String value) {
        if (value.isEmpty()
                || value.length() > 3
                || (value.length() > 1 && value.charAt(0) == '0')) {
            return false;
        }
        int numeric = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
            numeric = numeric * 10 + character - '0';
        }
        return numeric <= 255;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.strip();
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
