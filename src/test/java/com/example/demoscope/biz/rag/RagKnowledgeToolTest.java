package com.example.demoscope.biz.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.example.demoscope.domain.rag.SemanticQuery;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RagKnowledgeToolTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String SAFE_FAILURE_MESSAGE = "Local knowledge search is unavailable.";

    @Test
    void exposesRagFunctionDefinition() {
        RagKnowledgeTool tool = tool(
                text -> new float[] {0.1f},
                query -> List.of(new KnowledgeChunk("doc", "content")),
                5);

        FunctionToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("query_rag_knowledge");
        assertThat(definition.description())
                .containsIgnoringCase("internal")
                .containsIgnoringCase("local")
                .containsIgnoringCase("evidence");
        assertThat(definition.parametersSchema()).isEqualTo(Map.of(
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
    }

    @Test
    void returnsKnowledgeChunksAsToolEvidenceAndKeepsDomainOutOfEmbeddingText() {
        AtomicReference<String> embeddedText = new AtomicReference<>();
        AtomicReference<SemanticQuery> semanticQuery = new AtomicReference<>();
        EmbeddingClient embeddingClient = text -> {
            embeddedText.set(text);
            return new float[] {0.1f, 0.2f};
        };
        KnowledgeRetriever retriever = query -> {
            semanticQuery.set(query);
            return List.of(
                    new KnowledgeChunk(
                            "\u3000doc-1\u3000",
                            "\u3000HashMap resize evidence\u3000"),
                    new KnowledgeChunk("doc-2", "ConcurrentHashMap evidence"));
        };
        RagKnowledgeTool tool = tool(embeddingClient, retriever, 5);

        ToolCallResult result = tool.execute(arguments("""
                {
                  "query":"\\u3000HashMap resize\\u3000",
                  "topK":2,
                  "domain":"\\u3000interview\\u3000"
                }
                """), ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isEqualTo(2);
        assertThat(embeddedText.get()).isEqualTo("HashMap resize");
        assertThat(semanticQuery.get().text()).isEqualTo("HashMap resize");
        assertThat(domainOf(semanticQuery.get())).isEqualTo("interview");
        assertThat(semanticQuery.get().embedding()).containsExactly(0.1f, 0.2f);
        assertThat(result.payload())
                .containsEntry("query", "HashMap resize")
                .containsEntry("domain", "interview")
                .containsEntry("requestedTopK", 2)
                .containsEntry("effectiveTopK", 2);
        assertThat(chunks(result))
                .containsExactly(
                        Map.of("source", "doc-1", "content", "HashMap resize evidence"),
                        Map.of("source", "doc-2", "content", "ConcurrentHashMap evidence"));
    }

    @Test
    void defaultsNonPositiveTopKAndClampsOversizedTopK() {
        List<KnowledgeChunk> available = List.of(
                new KnowledgeChunk("doc-1", "one"),
                new KnowledgeChunk("doc-2", "two"),
                new KnowledgeChunk("doc-3", "three"),
                new KnowledgeChunk("doc-4", "four"));
        RagKnowledgeTool tool = tool(text -> new float[] {1.0f}, query -> available, 3);

        ToolCallResult missing = tool.execute(
                arguments("{\"query\":\"memory\"}"),
                ToolCallContext.unknown());
        ToolCallResult nonPositive = tool.execute(
                arguments("{\"query\":\"memory\",\"topK\":0}"),
                ToolCallContext.unknown());
        ToolCallResult oversized = tool.execute(
                arguments("{\"query\":\"memory\",\"topK\":99}"),
                ToolCallContext.unknown());

        assertThat(missing.payload())
                .containsEntry("requestedTopK", 3)
                .containsEntry("effectiveTopK", 3);
        assertThat(nonPositive.payload())
                .containsEntry("requestedTopK", 0)
                .containsEntry("effectiveTopK", 3);
        assertThat(oversized.payload())
                .containsEntry("requestedTopK", 99)
                .containsEntry("effectiveTopK", 3);
        assertThat(chunks(missing)).hasSize(3);
        assertThat(chunks(nonPositive)).hasSize(3);
        assertThat(chunks(oversized)).hasSize(3);
    }

    @Test
    void clampsArbitrarilyLargeIntegerTopKWithoutOverflow() {
        RagKnowledgeTool tool = tool(
                text -> new float[] {1.0f},
                query -> List.of(
                        new KnowledgeChunk("doc-1", "one"),
                        new KnowledgeChunk("doc-2", "two")),
                2);
        BigInteger requested = new BigInteger("999999999999999999999999999999999999");

        ToolCallResult result = tool.execute(
                arguments("""
                        {
                          "query":"memory",
                          "topK":999999999999999999999999999999999999
                        }
                        """),
                ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.payload())
                .containsEntry("requestedTopK", requested)
                .containsEntry("effectiveTopK", 2);
        assertThat(chunks(result)).hasSize(2);
    }

    @Test
    void truncatesContentByUnicodeCodePointAndBoundsSourceLength() {
        String emoji = "\uD83D\uDE00";
        String content = "a".repeat(799) + emoji + "trailing";
        String source = "  " + "s".repeat(350) + "  ";
        RagKnowledgeTool tool = tool(
                text -> new float[] {1.0f},
                query -> List.of(new KnowledgeChunk(source, content)),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"query\":\"unicode\"}"),
                ToolCallContext.unknown());

        Map<String, Object> chunk = chunks(result).get(0);
        String truncatedContent = (String) chunk.get("content");
        String truncatedSource = (String) chunk.get("source");
        assertThat(truncatedContent.codePointCount(0, truncatedContent.length())).isEqualTo(800);
        assertThat(truncatedContent).endsWith(emoji);
        assertThat(Character.isHighSurrogate(
                truncatedContent.charAt(truncatedContent.length() - 1))).isFalse();
        assertThat(truncatedSource).hasSize(300).doesNotStartWith(" ").doesNotEndWith(" ");
    }

    @Test
    void filtersInvalidChunksBeforeApplyingTopKAndPreservesRetrieverOrder() {
        List<KnowledgeChunk> retrieved = new ArrayList<>(Arrays.asList(
                null,
                new KnowledgeChunk(" ", "invalid source"),
                new KnowledgeChunk("doc-invalid", "  "),
                new KnowledgeChunk("\u3000", "full-width blank source"),
                new KnowledgeChunk("doc-full-width-blank", "\u3000"),
                new KnowledgeChunk(" doc-1 ", " first "),
                new KnowledgeChunk("doc-2", "second"),
                new KnowledgeChunk("doc-3", "third")));
        RagKnowledgeTool tool = tool(text -> new float[] {1.0f}, query -> retrieved, 5);

        ToolCallResult result = tool.execute(
                arguments("{\"query\":\"filter\",\"topK\":2}"),
                ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isEqualTo(2);
        assertThat(chunks(result)).containsExactly(
                Map.of("source", "doc-1", "content", "first"),
                Map.of("source", "doc-2", "content", "second"));
    }

    @Test
    void clarifiesInvalidArgumentsWithoutCallingDependencies() {
        AtomicInteger embeddingCalls = new AtomicInteger();
        AtomicInteger retrievalCalls = new AtomicInteger();
        RagKnowledgeTool tool = tool(
                text -> {
                    embeddingCalls.incrementAndGet();
                    return new float[] {1.0f};
                },
                query -> {
                    retrievalCalls.incrementAndGet();
                    return List.of(new KnowledgeChunk("doc", "content"));
                },
                5);

        List<ToolCallArguments> invalidArguments = List.of(
                arguments("{}"),
                arguments("{\"query\":42}"),
                arguments("{\"query\":\"   \"}"),
                arguments("{\"query\":\"\\u3000\"}"),
                arguments("{\"query\":\"memory\",\"domain\":42}"),
                arguments("{\"query\":\"memory\",\"topK\":1.0}"),
                arguments("{\"query\":\"memory\",\"topK\":\"2\"}"));

        assertThat(invalidArguments).allSatisfy(input -> {
            ToolCallResult result = tool.execute(input, ToolCallContext.unknown());
            assertThat(result.status()).isEqualTo(ToolCallStatus.NEED_CLARIFICATION);
            assertThat(result.evidenceCount()).isZero();
        });
        assertThat(embeddingCalls).hasValue(0);
        assertThat(retrievalCalls).hasValue(0);
    }

    @Test
    void rejectsUnknownArgumentsIndependentlyOfObjectMapperConfiguration() {
        AtomicInteger embeddingCalls = new AtomicInteger();
        ObjectMapper permissiveMapper = new ObjectMapper()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        RagKnowledgeTool tool = new RagKnowledgeTool(
                text -> {
                    embeddingCalls.incrementAndGet();
                    return new float[] {1.0f};
                },
                query -> List.of(new KnowledgeChunk("doc", "content")),
                permissiveMapper,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"query\":\"memory\",\"unexpected\":\"value\"}"),
                ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.NEED_CLARIFICATION);
        assertThat(embeddingCalls).hasValue(0);
    }

    @Test
    void rejectsInvalidEmbeddingsWithoutCallingRetriever() {
        AtomicInteger retrievalCalls = new AtomicInteger();
        KnowledgeRetriever retriever = query -> {
            retrievalCalls.incrementAndGet();
            return List.of(new KnowledgeChunk("doc", "content"));
        };
        List<float[]> invalidEmbeddings = Arrays.asList(
                null,
                new float[0],
                new float[] {Float.NaN},
                new float[] {Float.POSITIVE_INFINITY},
                new float[] {Float.NEGATIVE_INFINITY});

        assertThat(invalidEmbeddings).allSatisfy(embedding -> {
            RagKnowledgeTool tool = tool(text -> embedding, retriever, 5);
            ToolCallResult result = tool.execute(
                    arguments("{\"query\":\"memory\"}"),
                    ToolCallContext.unknown());

            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage()).isEqualTo(SAFE_FAILURE_MESSAGE);
        });
        assertThat(retrievalCalls).hasValue(0);
    }

    @Test
    void returnsFixedSafeFailureForNullsAndRuntimeExceptions() {
        String secret = "database-password-secret";
        List<RagKnowledgeTool> failingTools = List.of(
                tool(text -> null, query -> List.of(new KnowledgeChunk("doc", "content")), 5),
                tool(text -> {
                    throw new IllegalStateException("embedding token=" + secret);
                }, query -> List.of(new KnowledgeChunk("doc", "content")), 5),
                tool(text -> new float[] {1.0f}, query -> null, 5),
                tool(text -> new float[] {1.0f}, query -> {
                    throw new IllegalStateException("retriever password=" + secret);
                }, 5));

        assertThat(failingTools).allSatisfy(tool -> {
            ToolCallResult result = tool.execute(
                    arguments("{\"query\":\"memory\"}"),
                    ToolCallContext.unknown());
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage())
                    .isEqualTo(SAFE_FAILURE_MESSAGE)
                    .doesNotContain(secret)
                    .doesNotContain("password")
                    .doesNotContain("token");
            assertThat(result.payload().toString()).doesNotContain(secret);
        });
    }

    @Test
    void failsWhenRetrieverHasNoReliableChunks() {
        RagKnowledgeTool tool = tool(
                text -> new float[] {1.0f},
                query -> Arrays.asList(
                        null,
                        new KnowledgeChunk("", "content"),
                        new KnowledgeChunk("doc", " ")),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"query\":\"missing\"}"),
                ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage()).containsIgnoringCase("no reliable");
        assertThat(result.evidenceCount()).isZero();
    }

    @Test
    void serializesSuccessfulPayloadWithInjectedObjectMapper() throws Exception {
        RecordingObjectMapper objectMapper = new RecordingObjectMapper();
        RagKnowledgeTool tool = new RagKnowledgeTool(
                text -> new float[] {1.0f},
                query -> List.of(new KnowledgeChunk("doc", "content")),
                objectMapper,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"query\":\"memory\"}"),
                ToolCallContext.unknown());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(objectMapper.wasPayloadSerialized()).isTrue();
        assertThat(objectMapper.readTree(objectMapper.serializedPayload()))
                .isEqualTo(OBJECT_MAPPER.valueToTree(result.payload()));
    }

    @Test
    void validatesConstructorDependenciesAndMaximumTopK() {
        EmbeddingClient embeddingClient = text -> new float[] {1.0f};
        KnowledgeRetriever retriever =
                query -> List.of(new KnowledgeChunk("doc", "content"));

        assertThatThrownBy(() -> new RagKnowledgeTool(null, retriever, OBJECT_MAPPER, 5))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RagKnowledgeTool(
                embeddingClient,
                null,
                OBJECT_MAPPER,
                5))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RagKnowledgeTool(embeddingClient, retriever, null, 5))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RagKnowledgeTool(
                embeddingClient,
                retriever,
                OBJECT_MAPPER,
                0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTopK");
        assertThatThrownBy(() -> new RagKnowledgeTool(
                embeddingClient,
                retriever,
                OBJECT_MAPPER,
                101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTopK");
    }

    private RagKnowledgeTool tool(
            EmbeddingClient embeddingClient,
            KnowledgeRetriever retriever,
            int maxTopK) {
        return new RagKnowledgeTool(embeddingClient, retriever, OBJECT_MAPPER, maxTopK);
    }

    private String domainOf(SemanticQuery query) {
        try {
            Object value = query.getClass().getMethod("domain").invoke(query);
            return value == null ? null : value.toString();
        } catch (ReflectiveOperationException exception) {
            return null;
        }
    }

    private ToolCallArguments arguments(String rawJson) {
        try {
            return new ToolCallArguments(rawJson, OBJECT_MAPPER.readTree(rawJson));
        }
        catch (JsonProcessingException exception) {
            throw new AssertionError(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> chunks(ToolCallResult result) {
        return (List<Map<String, Object>>) result.payload().get("chunks");
    }

    private static final class RecordingObjectMapper extends ObjectMapper {

        private final AtomicBoolean payloadSerialized = new AtomicBoolean();
        private String serializedPayload;

        @Override
        public String writeValueAsString(Object value) throws JsonProcessingException {
            serializedPayload = super.writeValueAsString(value);
            payloadSerialized.set(true);
            return serializedPayload;
        }

        private boolean wasPayloadSerialized() {
            return payloadSerialized.get();
        }

        private String serializedPayload() {
            return serializedPayload;
        }
    }
}
