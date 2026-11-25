package com.example.demoscope.common.llm;

import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.SensitiveJsonSanitizer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

public class AgentScopeChatTextModel
        implements StreamingChatTextModel, OpenAiChatCompletionClient {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(2);
    private static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    private static final String CHAT_COMPLETIONS_ENDPOINT = "/chat/completions";

    private final String apiKey;
    private final String modelName;
    private final URI baseUri;
    private final URI completionsUri;
    private final OpenAiRequestLogger requestLogger;
    private final HttpClient httpClient;
    private final TokenUsageRecorder tokenUsageRecorder;
    private final Clock clock;
    private final SensitiveJsonSanitizer requestSanitizer;

    public AgentScopeChatTextModel(
            String apiKey,
            String modelName,
            String baseUrl,
            OpenAiRequestLogger requestLogger) {
        this(
                apiKey,
                modelName,
                baseUrl,
                requestLogger,
                new NoopTokenUsageRecorder(),
                Clock.systemUTC(),
                HttpClient.newHttpClient());
    }

    public AgentScopeChatTextModel(
            String apiKey,
            String modelName,
            String baseUrl,
            OpenAiRequestLogger requestLogger,
            TokenUsageRecorder tokenUsageRecorder,
            Clock clock) {
        this(
                apiKey,
                modelName,
                baseUrl,
                requestLogger,
                tokenUsageRecorder,
                clock,
                HttpClient.newHttpClient());
    }

    AgentScopeChatTextModel(
            String apiKey,
            String modelName,
            String baseUrl,
            OpenAiRequestLogger requestLogger,
            HttpClient httpClient) {
        this(
                apiKey,
                modelName,
                baseUrl,
                requestLogger,
                new NoopTokenUsageRecorder(),
                Clock.systemUTC(),
                httpClient);
    }

    AgentScopeChatTextModel(
            String apiKey,
            String modelName,
            String baseUrl,
            OpenAiRequestLogger requestLogger,
            TokenUsageRecorder tokenUsageRecorder,
            Clock clock,
            HttpClient httpClient) {
        this.apiKey = apiKey;
        this.modelName = requireText(modelName, "modelName");
        this.baseUri = normalizeBaseUri(baseUrl);
        this.completionsUri = URI.create(baseUri + CHAT_COMPLETIONS_ENDPOINT);
        this.requestLogger = Objects.requireNonNull(requestLogger, "requestLogger");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.tokenUsageRecorder = Objects.requireNonNull(
                tokenUsageRecorder,
                "tokenUsageRecorder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.requestSanitizer = new SensitiveJsonSanitizer(OBJECT_MAPPER);
    }

    @Override
    public String generate(String systemPrompt, String userPrompt) {
        validateApiKey();
        OpenAiChatCompletion completion = complete(
                promptMessages(systemPrompt, userPrompt),
                List.of());
        return completion.content() == null ? "" : completion.content();
    }

    public String generate(String systemPrompt, String userPrompt, Duration timeout) {
        QuestionReviewBudgetContext.check();
        validateApiKey();
        if (timeout == null || timeout.isNegative() || timeout.isZero())
            throw new IllegalArgumentException("timeout must be positive");
        String body = requestBody(promptMessages(systemPrompt, userPrompt), List.of(), false);
        logModelRequestSafely(false, 0, body);
        var completion = executeRecorded(false, body,
                () -> sendJsonRequest(body, QuestionReviewBudgetContext.timeout(timeout)));
        QuestionReviewBudgetContext.check();
        return completion.content() == null ? "" : completion.content();
    }

    @Override
    public void generateStream(
            String systemPrompt,
            String userPrompt,
            Consumer<String> onDelta) {
        validateApiKey();
        completeStream(promptMessages(systemPrompt, userPrompt), onDelta);
    }

    @Override
    public OpenAiChatCompletion complete(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools) {
        validateApiKey();
        List<OpenAiChatMessage> safeMessages = requireMessages(messages);
        List<FunctionToolDefinition> safeTools =
                List.copyOf(Objects.requireNonNull(tools, "tools"));
        String requestBody = requestBody(safeMessages, safeTools, false);
        logModelRequestSafely(false, safeTools.size(), requestBody);
        return executeRecorded(false, requestBody, () -> sendJsonRequest(requestBody));
    }

    @Override
    public OpenAiChatCompletion completeStream(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools,
            Consumer<String> onDelta) {
        validateApiKey();
        Consumer<String> safeOnDelta = Objects.requireNonNull(onDelta, "onDelta");
        List<FunctionToolDefinition> safeTools =
                List.copyOf(Objects.requireNonNull(tools, "tools"));
        String requestBody =
                requestBody(requireMessages(messages), safeTools, true);
        logModelRequestSafely(true, safeTools.size(), requestBody);
        return executeRecorded(
                true,
                requestBody,
                () -> sendStreamRequest(requestBody, safeOnDelta));
    }

    private void logModelRequestSafely(
            boolean stream,
            int toolCount,
            String requestBody) {
        try {
            requestLogger.logModelRequest(
                    apiKey,
                    completionsUri.toString(),
                    modelName,
                    stream,
                    toolCount,
                    requestBody);
        }
        catch (RuntimeException ignored) {
            // Diagnostics must never prevent the HTTP request.
        }
    }

    private List<OpenAiChatMessage> promptMessages(
            String systemPrompt,
            String userPrompt) {
        return List.of(
                new OpenAiChatMessage(
                        "system",
                        Objects.requireNonNull(systemPrompt, "systemPrompt"),
                        List.of(),
                        null,
                        null),
                new OpenAiChatMessage(
                        "user",
                        Objects.requireNonNull(userPrompt, "userPrompt"),
                        List.of(),
                        null,
                        null));
    }

    private List<OpenAiChatMessage> requireMessages(
            List<OpenAiChatMessage> messages) {
        List<OpenAiChatMessage> copy =
                List.copyOf(Objects.requireNonNull(messages, "messages"));
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        return copy;
    }

    private String requestBody(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools,
            boolean stream) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("model", modelName);
        root.put("stream", stream);
        if (stream) {
            root.putObject("stream_options").put("include_usage", true);
        }

        ArrayNode messageNodes = root.putArray("messages");
        for (OpenAiChatMessage message : messages) {
            messageNodes.add(messageNode(message));
        }

        if (!tools.isEmpty()) {
            ArrayNode toolNodes = root.putArray("tools");
            for (FunctionToolDefinition tool : tools) {
                toolNodes.add(toolDefinitionNode(Objects.requireNonNull(tool, "tool")));
            }
            root.put("tool_choice", "auto");
        }
        return root.toString();
    }

    private ObjectNode messageNode(OpenAiChatMessage message) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("role", message.role());
        if (message.content() == null) {
            node.putNull("content");
        }
        else {
            node.put("content", message.content());
        }

        if ("assistant".equals(message.role()) && !message.toolCalls().isEmpty()) {
            ArrayNode calls = node.putArray("tool_calls");
            for (OpenAiToolCall toolCall : message.toolCalls()) {
                ObjectNode call = calls.addObject();
                call.put("id", toolCall.id());
                call.put("type", "function");
                ObjectNode function = call.putObject("function");
                function.put("name", toolCall.functionName());
                function.put("arguments", toolCall.argumentsJson());
            }
        }
        if ("tool".equals(message.role())) {
            node.put("tool_call_id", message.toolCallId());
            if (message.name() != null) {
                node.put("name", message.name());
            }
        }
        return node;
    }

    private ObjectNode toolDefinitionNode(FunctionToolDefinition definition) {
        ObjectNode tool = OBJECT_MAPPER.createObjectNode();
        tool.put("type", "function");
        ObjectNode function = tool.putObject("function");
        function.put("name", definition.name());
        function.put("description", definition.description());
        try {
            function.set(
                    "parameters",
                    OBJECT_MAPPER.valueToTree(definition.parametersSchema()));
        }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "OpenAI tool schema is not serializable.",
                    new IllegalArgumentException("Tool schema conversion failed."));
        }
        return tool;
    }

    private CallResult<OpenAiChatCompletion> sendJsonRequest(String requestBody) {
        return sendJsonRequest(requestBody, QuestionReviewBudgetContext.timeout(REQUEST_TIMEOUT));
    }

    private CallResult<OpenAiChatCompletion> sendJsonRequest(String requestBody, Duration timeout) {
        QuestionReviewBudgetContext.check();
        HttpRequest request = buildRequest(requestBody, timeout);
        HttpResponse<String> response;
        try {
            response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        catch (IOException exception) {
            throw networkRequestFailed("OpenAI compatible request failed.");
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "OpenAI compatible request interrupted.",
                    exception);
        }

        requireSuccessStatus(response.statusCode(), false);
        JsonNode root = parseResponseJson(response.body());
        TokenUsage usage = usageFrom(root.path("usage"));
        String responseId = validResponseIdOrNull(root);
        try {
            OpenAiChatCompletion completion = completionFrom(root);
            return new CallResult<>(completion, completion.responseId(), usage);
        }
        catch (RuntimeException exception) {
            throw new RecordedCallFailure(responseId, usage, exception);
        }
    }

    private CallResult<OpenAiChatCompletion> sendStreamRequest(
            String requestBody,
            Consumer<String> onDelta) {
        HttpRequest request = buildRequest(requestBody);
        HttpResponse<java.io.InputStream> response;
        try {
            response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofInputStream());
        }
        catch (IOException exception) {
            throw networkRequestFailed("OpenAI compatible stream request failed.");
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "OpenAI compatible stream request interrupted.",
                    exception);
        }

        requireSuccessStatus(response.statusCode(), true);
        try {
            StreamResult result = consumeServerSentEvents(response, onDelta);
            OpenAiChatCompletion completion;
            try {
                completion = result.completion();
            }
            catch (RuntimeException exception) {
                throw new RecordedCallFailure(
                        result.responseId(),
                        result.usage(),
                        exception);
            }
            return new CallResult<>(
                    completion,
                    result.responseId(),
                    result.usage());
        }
        catch (IOException exception) {
            throw new IllegalStateException(
                    "OpenAI compatible stream request failed.",
                    exception);
        }
    }

    private IllegalStateException networkRequestFailed(String message) {
        return new IllegalStateException(
                message,
                new IllegalArgumentException("Network request failed."));
    }

    private HttpRequest buildRequest(String requestBody) {
        return buildRequest(requestBody, QuestionReviewBudgetContext.timeout(REQUEST_TIMEOUT));
    }

    private HttpRequest buildRequest(String requestBody, Duration timeout) {
        QuestionReviewBudgetContext.check();
        return HttpRequest.newBuilder()
                .uri(completionsUri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + validatedApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();
    }

    private void requireSuccessStatus(int statusCode, boolean streaming) {
        if (statusCode >= 200 && statusCode < 300) {
            return;
        }
        String prefix = streaming
                ? "OpenAI compatible stream request failed: HTTP "
                : "OpenAI compatible request failed: HTTP ";
        throw new IllegalStateException(prefix + statusCode);
    }

    private JsonNode parseResponseJson(String responseBody) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(responseBody);
            if (root == null || !root.isObject()) {
                throw invalidResponseJson();
            }
            return root;
        }
        catch (JsonProcessingException exception) {
            throw invalidResponseJson();
        }
    }

    private IllegalStateException invalidResponseJson() {
        return new IllegalStateException(
                "OpenAI compatible response JSON is invalid.",
                new IllegalArgumentException("Response JSON parsing failed."));
    }

    private String validResponseIdOrNull(JsonNode root) {
        JsonNode responseId = root.get("id");
        if (responseId == null
                || !responseId.isTextual()
                || responseId.asText().isBlank()) {
            return null;
        }
        return responseId.asText();
    }

    private OpenAiChatCompletion completionFrom(JsonNode root) {
        JsonNode choices = root.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw new IllegalStateException(
                    "OpenAI compatible response is missing choices.");
        }
        JsonNode message = choices.get(0).get("message");
        if (message == null || !message.isObject()) {
            throw new IllegalStateException(
                    "OpenAI compatible response is missing assistant message.");
        }

        JsonNode responseIdNode = root.get("id");
        if (responseIdNode == null
                || !responseIdNode.isTextual()
                || responseIdNode.asText().isBlank()) {
            throw new IllegalStateException(
                    "OpenAI compatible response is missing response id.");
        }

        String content = null;
        JsonNode contentNode = message.get("content");
        if (contentNode != null && !contentNode.isNull()) {
            if (!contentNode.isTextual()) {
                throw new IllegalStateException(
                        "OpenAI compatible response contains invalid content.");
            }
            content = contentNode.asText();
        }

        List<OpenAiToolCall> toolCalls = toolCallsFrom(message.get("tool_calls"));
        try {
            return new OpenAiChatCompletion(
                    responseIdNode.asText(),
                    content,
                    toolCalls);
        }
        catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "OpenAI compatible response is invalid.",
                    new IllegalArgumentException("Completion validation failed."));
        }
    }

    private List<OpenAiToolCall> toolCallsFrom(JsonNode toolCallsNode) {
        if (toolCallsNode == null || toolCallsNode.isNull()) {
            return List.of();
        }
        if (!toolCallsNode.isArray()) {
            throw invalidToolCall();
        }

        java.util.ArrayList<OpenAiToolCall> calls = new java.util.ArrayList<>();
        for (JsonNode callNode : toolCallsNode) {
            JsonNode function = callNode.get("function");
            JsonNode id = callNode.get("id");
            JsonNode type = callNode.get("type");
            JsonNode name = function == null ? null : function.get("name");
            JsonNode arguments = function == null ? null : function.get("arguments");
            if (!callNode.isObject()
                    || id == null
                    || !id.isTextual()
                    || id.asText().isBlank()
                    || type == null
                    || !type.isTextual()
                    || !"function".equals(type.asText())
                    || function == null
                    || !function.isObject()
                    || name == null
                    || !name.isTextual()
                    || name.asText().isBlank()
                    || arguments == null
                    || !arguments.isTextual()) {
                throw invalidToolCall();
            }
            try {
                calls.add(new OpenAiToolCall(
                        id.asText(),
                        name.asText(),
                        arguments.asText()));
            }
            catch (RuntimeException exception) {
                throw invalidToolCall();
            }
        }
        return List.copyOf(calls);
    }

    private IllegalStateException invalidToolCall() {
        return new IllegalStateException(
                "OpenAI compatible response contains an invalid tool call.");
    }

    private StreamResult consumeServerSentEvents(
            HttpResponse<java.io.InputStream> response,
            Consumer<String> onDelta) throws IOException {
        StreamResult result = new StreamResult();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                response.body(),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String payload = line.substring("data:".length()).trim();
                if (payload.isEmpty()) {
                    continue;
                }
                if ("[DONE]".equals(payload)) {
                    return result;
                }
                emitDelta(payload, onDelta, result);
            }
            throw new IllegalStateException(
                    "OpenAI compatible stream ended before [DONE].");
        }
        catch (IOException exception) {
            throw new RecordedCallFailure(
                    result.responseId(),
                    result.usage(),
                    new IllegalStateException(
                            "OpenAI compatible stream request failed.",
                            new IllegalArgumentException("Stream read failed.")));
        }
        catch (RuntimeException exception) {
            throw new RecordedCallFailure(
                    result.responseId(),
                    result.usage(),
                    exception);
        }
    }

    private void emitDelta(
            String payload,
            Consumer<String> onDelta,
            StreamResult streamResult) {
        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(payload);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "OpenAI compatible stream response JSON is invalid.",
                    new IllegalArgumentException("Stream JSON parsing failed."));
        }
        if (root == null || !root.isObject()) {
            throw invalidStreamResponse();
        }
        String responseId = validResponseIdOrNull(root);
        if (responseId != null && streamResult.responseId() == null) {
            streamResult.responseId(responseId);
        }
        JsonNode usage = root.get("usage");
        boolean hasUsage = usage != null && !usage.isNull();
        if (hasUsage) {
            streamResult.usage(usageFrom(usage));
        }
        JsonNode choices = root.get("choices");
        if (choices == null) {
            if (hasUsage) {
                return;
            }
            throw invalidStreamResponse();
        }
        if (!choices.isArray()) {
            throw invalidStreamResponse();
        }
        if (choices.isEmpty()) {
            if (hasUsage) {
                return;
            }
            throw invalidStreamResponse();
        }

        JsonNode firstChoice = choices.get(0);
        if (!firstChoice.isObject()) {
            throw invalidStreamResponse();
        }
        JsonNode delta = firstChoice.get("delta");
        if (delta == null || !delta.isObject()) {
            throw invalidStreamResponse();
        }
        JsonNode content = delta.get("content");
        if (content != null && !content.isNull() && !content.isTextual()) {
            throw invalidStreamResponse();
        }
        String contentValue = content == null || content.isNull()
                ? ""
                : content.asText();

        JsonNode toolCalls = delta.get("tool_calls");
        if (toolCalls != null && !toolCalls.isNull() && !toolCalls.isArray()) {
            throw invalidStreamResponse();
        }
        boolean hasToolCalls = toolCalls != null
                && toolCalls.isArray()
                && !toolCalls.isEmpty();
        if (!contentValue.isEmpty() && hasToolCalls) {
            throw mixedStreamResponse();
        }

        if (!contentValue.isEmpty()) {
            streamResult.textDelta(contentValue);
            try {
                onDelta.accept(contentValue);
            }
            catch (RuntimeException exception) {
                throw new IllegalStateException(
                        "OpenAI compatible stream callback failed.",
                        new IllegalArgumentException("Streaming callback failed."));
            }
        }
        if (hasToolCalls) {
            streamResult.toolCallDelta(toolCalls);
        }
    }

    private IllegalStateException invalidStreamResponse() {
        return new IllegalStateException(
                "OpenAI compatible stream response is invalid.");
    }

    private IllegalStateException mixedStreamResponse() {
        return new IllegalStateException(
                "OpenAI compatible stream mixes content and tool calls.");
    }

    private static IllegalStateException invalidStreamToolCall() {
        return new IllegalStateException(
                "OpenAI compatible stream contains an invalid tool call.");
    }

    private TokenUsage usageFrom(JsonNode usage) {
        if (usage == null || usage.isMissingNode() || usage.isNull()) {
            return TokenUsage.empty();
        }
        return new TokenUsage(
                intOrNull(usage, "prompt_tokens"),
                intOrNull(usage, "completion_tokens"),
                intOrNull(usage, "total_tokens"),
                usage.toString());
    }

    private Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isInt() ? value.asInt() : null;
    }

    private <T> T executeRecorded(
            boolean streaming,
            String rawRequestJson,
            CompletionOperation<T> operation) {
        Instant startedAt = clock.instant();
        CallResult<T> result = null;
        RuntimeException operationFailure = null;
        try {
            result = operation.execute();
        }
        catch (RecordedCallFailure exception) {
            result = new CallResult<>(
                    null,
                    exception.responseId(),
                    exception.usage());
            operationFailure = exception.failure();
        }
        catch (RuntimeException exception) {
            operationFailure = exception;
        }

        try {
            record(
                    streaming,
                    rawRequestJson,
                    result == null ? null : result.responseId(),
                    result == null ? TokenUsage.empty() : result.usage(),
                    operationFailure == null ? "SUCCESS" : "FAILED",
                    operationFailure == null ? null : operationFailure.getMessage(),
                    startedAt,
                    clock.instant());
        }
        catch (RuntimeException recorderFailure) {
            if (operationFailure != null) {
                operationFailure.addSuppressed(new IllegalStateException(
                        "Token usage recording failed."));
                throw operationFailure;
            }
            throw new IllegalStateException("Token usage recording failed.");
        }

        if (operationFailure != null) {
            throw operationFailure;
        }
        return result.value();
    }

    private void record(
            boolean streaming,
            String rawRequestJson,
            String responseId,
            TokenUsage usage,
            String status,
            String errorMessage,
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
                CHAT_COMPLETIONS_ENDPOINT,
                streaming,
                requestSanitizer.sanitize(rawRequestJson),
                sha256(rawRequestJson),
                responseId,
                usage.promptTokens(),
                usage.completionTokens(),
                usage.totalTokens(),
                usage.usageJson(),
                status,
                errorMessage,
                startedAt,
                completedAt));
    }

    private void validateApiKey() {
        validatedApiKey();
    }

    private String validatedApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OPENAI_API_KEY is not configured.");
        }
        for (int index = 0; index < apiKey.length(); index++) {
            char value = apiKey.charAt(index);
            if (value < 0x21 || value > 0x7e) {
                throw new IllegalStateException("OpenAI API key is invalid");
            }
        }
        return apiKey;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is not available",
                    exception);
        }
    }

    private static URI normalizeBaseUri(String baseUrl) {
        String value = baseUrl == null || baseUrl.isBlank()
                ? DEFAULT_BASE_URL
                : baseUrl.trim();
        URI uri;
        try {
            uri = new URI(value);
        }
        catch (URISyntaxException exception) {
            throw new IllegalArgumentException("OpenAI base URL is invalid.");
        }
        if (!uri.isAbsolute()
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("OpenAI base URL is invalid.");
        }

        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) {
            if (!"http".equals(scheme) || !isLoopback(uri.getHost())) {
                throw new IllegalArgumentException(
                        "OpenAI base URL must use HTTPS.");
            }
        }

        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        try {
            return new URI(value);
        }
        catch (URISyntaxException exception) {
            throw new IllegalArgumentException("OpenAI base URL is invalid.");
        }
    }

    private static boolean isLoopback(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return "localhost".equals(normalized)
                || isIpv4LoopbackLiteral(normalized)
                || "::1".equals(normalized)
                || "0:0:0:0:0:0:0:1".equals(normalized);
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
        int numericValue = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
            numericValue = numericValue * 10 + character - '0';
        }
        return numericValue <= 255;
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    @FunctionalInterface
    private interface CompletionOperation<T> {

        CallResult<T> execute();
    }

    private record CallResult<T>(
            T value,
            String responseId,
            TokenUsage usage) {
    }

    private record TokenUsage(
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens,
            String usageJson) {

        static TokenUsage empty() {
            return new TokenUsage(null, null, null, null);
        }
    }

    private static final class RecordedCallFailure extends RuntimeException {

        private final String responseId;
        private final TokenUsage usage;
        private final RuntimeException failure;

        RecordedCallFailure(
                String responseId,
                TokenUsage usage,
                RuntimeException failure) {
            super("OpenAI compatible response validation failed.", failure);
            this.responseId = responseId;
            this.usage = usage;
            this.failure = failure;
        }

        String responseId() {
            return responseId;
        }

        TokenUsage usage() {
            return usage;
        }

        RuntimeException failure() {
            return failure;
        }
    }

    private static final class StreamResult {

        private static final String FALLBACK_RESPONSE_ID =
                "openai-compatible-stream";

        private String responseId;
        private TokenUsage usage = TokenUsage.empty();
        private StreamMode mode = StreamMode.UNDECIDED;
        private final StringBuilder content = new StringBuilder();
        private final TreeMap<Integer, StreamToolCall> toolCalls =
                new TreeMap<>();

        String responseId() {
            return responseId;
        }

        void responseId(String responseId) {
            this.responseId = responseId;
        }

        TokenUsage usage() {
            return usage;
        }

        void usage(TokenUsage usage) {
            this.usage = usage;
        }

        void textDelta(String value) {
            if (mode == StreamMode.TOOL) {
                throw new IllegalStateException(
                        "OpenAI compatible stream mixes content and tool calls.");
            }
            mode = StreamMode.TEXT;
            content.append(value);
        }

        void toolCallDelta(JsonNode fragments) {
            if (mode == StreamMode.TEXT) {
                throw new IllegalStateException(
                        "OpenAI compatible stream mixes content and tool calls.");
            }
            mode = StreamMode.TOOL;
            for (JsonNode fragment : fragments) {
                appendToolCallFragment(fragment);
            }
        }

        OpenAiChatCompletion completion() {
            return new OpenAiChatCompletion(
                    responseId == null ? FALLBACK_RESPONSE_ID : responseId,
                    mode == StreamMode.TEXT ? content.toString() : null,
                    mode == StreamMode.TOOL
                            ? toolCalls.values().stream()
                                    .map(StreamToolCall::toToolCall)
                                    .toList()
                            : List.of());
        }

        private void appendToolCallFragment(JsonNode fragment) {
            if (!fragment.isObject()) {
                throw invalidStreamToolCall();
            }
            JsonNode indexNode = fragment.get("index");
            if (indexNode == null
                    || !indexNode.isIntegralNumber()
                    || !indexNode.canConvertToInt()
                    || indexNode.asInt() < 0) {
                throw invalidStreamToolCall();
            }
            StreamToolCall toolCall = toolCalls.computeIfAbsent(
                    indexNode.asInt(),
                    ignored -> new StreamToolCall());
            toolCall.append(fragment);
        }
    }

    private enum StreamMode {
        UNDECIDED,
        TEXT,
        TOOL
    }

    private static final class StreamToolCall {

        private final StringBuilder id = new StringBuilder();
        private final StringBuilder type = new StringBuilder();
        private final StringBuilder functionName = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();

        void append(JsonNode fragment) {
            appendText(fragment, "id", id);
            appendText(fragment, "type", type);
            if (fragment.has("function")) {
                JsonNode function = fragment.get("function");
                if (function == null || !function.isObject()) {
                    throw invalidStreamToolCall();
                }
                appendText(function, "name", functionName);
                appendText(function, "arguments", arguments);
            }
        }

        OpenAiToolCall toToolCall() {
            if (id.isEmpty()
                    || !"function".contentEquals(type)
                    || functionName.isEmpty()) {
                throw invalidStreamToolCall();
            }
            try {
                return new OpenAiToolCall(
                        id.toString(),
                        functionName.toString(),
                        arguments.toString());
            }
            catch (RuntimeException exception) {
                throw invalidStreamToolCall();
            }
        }

        private void appendText(
                JsonNode source,
                String field,
                StringBuilder target) {
            if (!source.has(field)) {
                return;
            }
            JsonNode value = source.get(field);
            if (value == null || !value.isTextual()) {
                throw invalidStreamToolCall();
            }
            target.append(value.asText());
        }
    }
}
