package com.example.demoscope.biz.rag;

import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.example.demoscope.domain.rag.SemanticQuery;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class RagKnowledgeTool implements FunctionTool {

    private static final String TOOL_NAME = "query_rag_knowledge";
    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_CONFIGURED_TOP_K = 100;
    private static final int MAX_CONTENT_CODE_POINTS = 800;
    private static final int MAX_SOURCE_CODE_POINTS = 300;
    private static final Set<String> ALLOWED_ARGUMENTS = Set.of("query", "topK", "domain");
    private static final String INVALID_ARGUMENTS_MESSAGE =
            "Please provide a non-blank string query, an optional string domain, "
                    + "and an integer topK.";
    private static final String SEARCH_FAILURE_MESSAGE =
            "Local knowledge search is unavailable.";
    private static final String NO_EVIDENCE_MESSAGE =
            "No reliable knowledge was found in the local knowledge base.";
    private static final FunctionToolDefinition DEFINITION = new FunctionToolDefinition(
            TOOL_NAME,
            "Query internal and local knowledge base evidence.",
            Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "query", Map.of("type", "string"),
                            "topK", Map.of(
                                    "type", "integer",
                                    "description",
                                    "Maximum chunks returned; this output limit does not "
                                            + "control underlying retrieval recall."),
                            "domain", Map.of("type", "string")),
                    "required", List.of("query"),
                    "additionalProperties", false));

    private final EmbeddingClient embeddingClient;
    private final KnowledgeRetriever retriever;
    private final ObjectMapper objectMapper;
    private final int maxTopK;

    public RagKnowledgeTool(
            EmbeddingClient embeddingClient,
            KnowledgeRetriever retriever,
            ObjectMapper objectMapper,
            int maxTopK) {
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.retriever = Objects.requireNonNull(retriever, "retriever");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (maxTopK <= 0 || maxTopK > MAX_CONFIGURED_TOP_K) {
            throw new IllegalArgumentException("maxTopK must be between 1 and 100");
        }
        this.maxTopK = maxTopK;
    }

    @Override
    public FunctionToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public ToolCallResult execute(
            ToolCallArguments arguments,
            ToolCallContext context) {
        ParsedArguments parsedArguments;
        try {
            parsedArguments = parseArguments(arguments);
        }
        catch (InvalidArgumentsException exception) {
            return ToolCallResult.needClarification(TOOL_NAME, INVALID_ARGUMENTS_MESSAGE);
        }

        try {
            float[] embedding = embeddingClient.embed(parsedArguments.query());
            if (!isValidEmbedding(embedding)) {
                return ToolCallResult.failed(TOOL_NAME, SEARCH_FAILURE_MESSAGE);
            }
            List<KnowledgeChunk> retrieved = retriever.retrieve(
                    new SemanticQuery(
                            parsedArguments.query(),
                            embedding,
                            parsedArguments.domain()));
            if (retrieved == null) {
                return ToolCallResult.failed(TOOL_NAME, SEARCH_FAILURE_MESSAGE);
            }

            List<Map<String, Object>> chunks =
                    validChunks(retrieved, parsedArguments.effectiveTopK());
            if (chunks.isEmpty()) {
                return ToolCallResult.failed(TOOL_NAME, NO_EVIDENCE_MESSAGE);
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", parsedArguments.query());
            if (parsedArguments.domain() != null) {
                payload.put("domain", parsedArguments.domain());
            }
            payload.put("requestedTopK", parsedArguments.requestedTopK());
            payload.put("effectiveTopK", parsedArguments.effectiveTopK());
            payload.put("chunks", chunks);
            ToolCallResult result =
                    ToolCallResult.success(TOOL_NAME, payload, chunks.size());
            verifyJsonSafe(result.payload());
            return result;
        }
        catch (RuntimeException exception) {
            return ToolCallResult.failed(TOOL_NAME, SEARCH_FAILURE_MESSAGE);
        }
    }

    private ParsedArguments parseArguments(ToolCallArguments arguments) {
        if (arguments == null || arguments.json() == null || !arguments.json().isObject()) {
            throw new InvalidArgumentsException();
        }
        if (!arguments.json().propertyStream()
                .allMatch(property -> ALLOWED_ARGUMENTS.contains(property.getKey()))) {
            throw new InvalidArgumentsException();
        }

        JsonArguments values;
        try {
            values = objectMapper.convertValue(arguments.json(), JsonArguments.class);
        }
        catch (IllegalArgumentException exception) {
            throw new InvalidArgumentsException();
        }

        String query = requiredText(values.query());
        String domain = optionalText(arguments.json(), values.domain(), "domain");
        TopK topK = topK(arguments.json(), values.topK());
        return new ParsedArguments(
                query,
                domain,
                topK.requested(),
                topK.effective());
    }

    private String requiredText(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw new InvalidArgumentsException();
        }
        String value = node.textValue().strip();
        if (value.isEmpty()) {
            throw new InvalidArgumentsException();
        }
        return value;
    }

    private String optionalText(
            JsonNode root,
            JsonNode node,
            String fieldName) {
        if (!root.has(fieldName)) {
            return null;
        }
        if (node == null || !node.isTextual()) {
            throw new InvalidArgumentsException();
        }
        String value = node.textValue().strip();
        return value.isEmpty() ? null : value;
    }

    private TopK topK(JsonNode root, JsonNode node) {
        int defaultTopK = Math.min(DEFAULT_TOP_K, maxTopK);
        if (!root.has("topK")) {
            return new TopK(defaultTopK, defaultTopK);
        }
        if (node == null || !node.isIntegralNumber()) {
            throw new InvalidArgumentsException();
        }

        Number requested = node.numberValue();
        BigInteger requestedValue = node.bigIntegerValue();
        if (requestedValue.signum() < 1) {
            return new TopK(requested, defaultTopK);
        }
        if (requestedValue.compareTo(BigInteger.valueOf(maxTopK)) > 0) {
            return new TopK(requested, maxTopK);
        }
        return new TopK(requested, requestedValue.intValue());
    }

    private List<Map<String, Object>> validChunks(
            List<KnowledgeChunk> retrieved,
            int effectiveTopK) {
        List<Map<String, Object>> chunks = new ArrayList<>(effectiveTopK);
        for (KnowledgeChunk chunk : retrieved) {
            if (chunk == null) {
                continue;
            }
            String source = normalized(chunk.source(), MAX_SOURCE_CODE_POINTS);
            String content = normalized(chunk.content(), MAX_CONTENT_CODE_POINTS);
            if (source == null || content == null) {
                continue;
            }
            chunks.add(Map.of("source", source, "content", content));
            if (chunks.size() == effectiveTopK) {
                break;
            }
        }
        return chunks;
    }

    private boolean isValidEmbedding(float[] embedding) {
        if (embedding == null || embedding.length == 0) {
            return false;
        }
        for (float value : embedding) {
            if (!Float.isFinite(value)) {
                return false;
            }
        }
        return true;
    }

    private void verifyJsonSafe(Map<String, Object> payload) {
        try {
            objectMapper.writeValueAsString(payload);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("tool payload is not JSON-safe", exception);
        }
    }

    private String normalized(String value, int maxCodePoints) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        int codePointCount = trimmed.codePointCount(0, trimmed.length());
        if (codePointCount <= maxCodePoints) {
            return trimmed;
        }
        int endIndex = trimmed.offsetByCodePoints(0, maxCodePoints);
        return trimmed.substring(0, endIndex);
    }

    private record JsonArguments(JsonNode query, JsonNode topK, JsonNode domain) {
    }

    private record ParsedArguments(
            String query,
            String domain,
            Number requestedTopK,
            int effectiveTopK) {
    }

    private record TopK(Number requested, int effective) {
    }

    private static final class InvalidArgumentsException extends RuntimeException {
    }
}
