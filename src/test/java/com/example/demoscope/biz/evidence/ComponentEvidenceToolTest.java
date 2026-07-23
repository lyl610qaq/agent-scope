package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.common.tavily.TavilySearchClient;
import com.example.demoscope.common.tavily.TavilySearchException;
import com.example.demoscope.common.tavily.TavilySearchRequest;
import com.example.demoscope.common.tavily.TavilySearchResponse;
import com.example.demoscope.common.tavily.TavilySearchResult;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ComponentEvidenceToolTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void exposesStrictFunctionDefinition() {
        ComponentEvidenceTool tool = tool(
                () -> List.of(springWebSocketConfig()),
                request -> response(List.of()),
                new CapturingRecorder(),
                5);

        FunctionToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("search_component_evidence");
        assertThat(definition.description())
                .containsIgnoringCase("official")
                .contains("Stack Overflow");
        assertThat(definition.parametersSchema()).isEqualTo(Map.of(
                "type", "object",
                "properties", Map.of(
                        "question", Map.of("type", "string"),
                        "componentHint", Map.of("type", "string"),
                        "keywords", Map.of(
                                "type", "array",
                                "items", Map.of("type", "string")),
                        "maxResults", Map.of(
                                "type", "integer",
                                "minimum", 1,
                                "maximum", 10)),
                "required", List.of("question")));
    }

    @Test
    void returnsClarificationForInvalidArgumentsWithoutSearching() {
        StubTavilyClient tavily = new StubTavilyClient(request -> response(List.of()));
        ComponentEvidenceTool tool = tool(
                () -> List.of(springWebSocketConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        List<ToolCallArguments> invalidArguments = List.of(
                arguments("{}"),
                arguments("{\"question\":\"   \"}"),
                arguments("{\"question\":\"WebSocket\",\"keywords\":[\"\"]}"),
                arguments("{\"question\":\"WebSocket\",\"keywords\":\"auth\"}"),
                arguments("{\"question\":\"WebSocket\",\"maxResults\":0}"),
                arguments("{\"question\":\"WebSocket\",\"maxResults\":11}"),
                arguments("{\"question\":\"WebSocket\",\"maxResults\":1.5}"));

        assertThat(invalidArguments)
                .allSatisfy(arguments -> assertThat(tool.execute(arguments, context()).status())
                        .isEqualTo(ToolCallStatus.NEED_CLARIFICATION));
        assertThat(tavily.requests).isEmpty();
    }

    @Test
    void returnsFixedFailureWhenComponentConfigurationCannotBeLoaded() {
        String secret = "repository-password-secret";
        StubTavilyClient tavily = new StubTavilyClient(request -> response(List.of()));
        ComponentEvidenceTool tool = tool(
                () -> {
                    throw new IllegalStateException("database password=" + secret);
                },
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project configuration\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage())
                .isEqualTo("Component evidence configuration is unavailable.")
                .doesNotContain(secret)
                .doesNotContain("password");
        assertThat(result.payload().toString()).doesNotContain(secret);
        assertThat(tavily.requests).isEmpty();
    }

    @Test
    void searchesOfficialDocsAndStackOverflowAndAuditsActualBodies() throws Exception {
        CapturingRecorder recorder = new CapturingRecorder();
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (request.includeDomains().contains("stackoverflow.com")) {
                return response(
                        List.of(result(
                                "SO answer",
                                "https://stackoverflow.com/questions/123",
                                "community",
                                0.72)),
                        "{\"results\":[{\"url\":\"https://stackoverflow.com/questions/123\"}]}");
            }
            return response(
                    List.of(result(
                            "Spring WebSocket security",
                            "https://docs.spring.io/spring-framework/reference/web/websocket-security.html",
                            "official",
                            0.91)),
                    "{\"results\":[{\"url\":\"https://docs.spring.io/spring-framework/reference/web/websocket-security.html\"}]}");
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(springWebSocketConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(arguments("""
                {
                  "question": "  Spring WebSocket authentication  ",
                  "componentHint": "Spring WebSocket",
                  "keywords": ["auth"],
                  "maxResults": 4
                }
                """), context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isEqualTo(2);
        assertThat(result.payload())
                .containsEntry("componentCode", "spring-websocket")
                .containsEntry("componentName", "Spring WebSocket")
                .containsEntry("officialEvidenceCount", 1)
                .containsEntry("stackOverflowEvidenceCount", 1)
                .containsEntry("evidenceCount", 2);
        assertThat(evidence(result))
                .extracting(item -> item.get("type"))
                .containsExactly("OFFICIAL_DOC", "STACK_OVERFLOW");

        assertThat(tavily.requests).hasSize(2);
        TavilySearchRequest officialRequest = tavily.requests.get(0);
        assertThat(officialRequest.includeDomains()).containsExactly("docs.spring.io");
        assertThat(officialRequest.maxResults()).isEqualTo(4);
        assertThat(officialRequest.query())
                .contains("Spring WebSocket")
                .contains("authentication")
                .contains("auth");
        TavilySearchRequest communityRequest = tavily.requests.get(1);
        assertThat(communityRequest.includeDomains()).containsExactly("stackoverflow.com");
        assertThat(communityRequest.query())
                .contains("authentication")
                .contains("auth")
                .contains("spring-websocket");

        assertThat(recorder.records).hasSize(2);
        EvidenceSearchRecord officialAudit = recorder.records.get(0);
        JsonNode rawRequest = OBJECT_MAPPER.readTree(officialAudit.rawRequestJson());
        assertThat(rawRequest.path("query").asText()).isEqualTo(officialRequest.query());
        assertThat(rawRequest.path("include_domains").get(0).asText())
                .isEqualTo("docs.spring.io");
        assertThat(rawRequest.path("max_results").asInt()).isEqualTo(4);
        assertThat(rawRequest.has("api_key")).isFalse();
        assertThat(officialAudit.rawResponseJson()).startsWith("{\"results\"");
        assertThat(readStringList(officialAudit.matchedUrlsJson()))
                .containsExactly(
                        "https://docs.spring.io/spring-framework/reference/web/websocket-security.html");
    }

    @Test
    void rereadsConfigurationAndClarifiesUnknownOrAmbiguousComponents() {
        AtomicInteger repositoryReads = new AtomicInteger();
        ComponentKnowledgeConfigRepository repository = () -> {
            repositoryReads.incrementAndGet();
            return List.of(
                    springWebSocketConfig(),
                    config(
                            "redis",
                            "Redis",
                            List.of("redis"),
                            List.of("redis.io"),
                            List.of("https://redis.io/docs/latest/"),
                            List.of("redis"),
                            List.of("redis")));
        };
        StubTavilyClient tavily = new StubTavilyClient(request -> response(List.of()));
        ComponentEvidenceTool tool = tool(repository, tavily, new CapturingRecorder(), 5);

        ToolCallResult unknown = tool.execute(
                arguments("{\"question\":\"How should this be configured?\"}"),
                context());
        ToolCallResult ambiguous = tool.execute(
                arguments("{\"question\":\"Spring WebSocket and Redis\"}"),
                context());

        assertThat(unknown.status()).isEqualTo(ToolCallStatus.NEED_CLARIFICATION);
        assertThat(unknown.payload().get("message").toString())
                .contains("Spring WebSocket")
                .contains("Redis");
        assertThat(ambiguous.status()).isEqualTo(ToolCallStatus.NEED_CLARIFICATION);
        assertThat(ambiguous.payload().get("message").toString())
                .contains("Spring WebSocket")
                .contains("Redis");
        assertThat(repositoryReads).hasValue(2);
        assertThat(tavily.requests).isEmpty();
    }

    @Test
    void rejectsMaliciousOfficialAndStackOverflowUrlsAndFailsWithoutReliableEvidence() {
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (request.includeDomains().contains("stackoverflow.com")) {
                return response(List.of(
                        result(
                                "Spoofed SO",
                                "https://stackoverflow.com.evil.test/questions/1",
                                "bad",
                                0.9)));
            }
            return response(List.of(
                    result(
                            "Spoofed host",
                            "https://docs.example.com.evil.test/project/guide",
                            "bad",
                            0.99),
                    result(
                            "Sibling path",
                            "https://docs.example.com/project-evil/guide",
                            "bad",
                            0.98),
                    result(
                            "Traversal",
                            "https://docs.example.com/project/%2e%2e/admin",
                            "bad",
                            0.97),
                    result(
                            "Double encoded traversal",
                            "https://docs.example.com/project/%252e%252e/admin",
                            "bad",
                            0.96),
                    result(
                            "Double encoded slash",
                            "https://docs.example.com/project/guide%252fadmin",
                            "bad",
                            0.95),
                    result(
                            "Double encoded backslash",
                            "https://docs.example.com/project/guide%255cadmin",
                            "bad",
                            0.94)));
        });
        CapturingRecorder recorder = new CapturingRecorder();
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project configuration\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage()).contains("reliable evidence");
        assertThat(recorder.records)
                .extracting(EvidenceSearchRecord::matchedUrlsJson)
                .containsExactly("[]", "[]");
    }

    @Test
    void acceptsOnlyExactGithubRepositoryOrItsSegmentDescendants() {
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (request.includeDomains().contains("stackoverflow.com")) {
                return response(List.of());
            }
            return response(List.of(
                    result(
                            "Repository",
                            "https://github.com/pgvector/pgvector",
                            "root",
                            0.8),
                    result(
                            "README",
                            "https://github.com/pgvector/pgvector/blob/master/README.md",
                            "child",
                            0.9),
                    result(
                            "Sibling repository",
                            "https://github.com/pgvector/pgvector-evil",
                            "bad",
                            1.0)));
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(pgvectorConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"pgvector index\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(evidence(result))
                .extracting(item -> item.get("url"))
                .containsExactly(
                        "https://github.com/pgvector/pgvector/blob/master/README.md",
                        "https://github.com/pgvector/pgvector");
    }

    @Test
    void normalizesDeduplicatesAndSortsOfficialBeforeCommunity() {
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (request.includeDomains().contains("stackoverflow.com")) {
                return response(List.of(
                        result(
                                "Community high score",
                                "https://stackoverflow.com/questions/9#answer-10",
                                "community",
                                0.99)));
            }
            return response(List.of(
                    result(
                            "Lower official",
                            "https://docs.example.com/project/lower",
                            "lower",
                            0.5),
                    result(
                            "Duplicate lower",
                            "https://DOCS.EXAMPLE.COM/project/guide?utm=lower#old",
                            "duplicate",
                            0.4),
                    result(
                            "Higher official",
                            "https://docs.example.com/project/guide?utm=higher",
                            "higher",
                            0.95)));
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project guide\"}"),
                context());

        assertThat(evidence(result))
                .extracting(item -> item.get("title"))
                .containsExactly(
                        "Higher official",
                        "Lower official",
                        "Community high score");
        assertThat(evidence(result).get(0).get("url"))
                .isEqualTo("https://docs.example.com/project/guide");
        assertThat(result.payload())
                .containsEntry("evidenceCount", 3)
                .containsEntry("officialEvidenceCount", 2)
                .containsEntry("stackOverflowEvidenceCount", 1);
    }

    @Test
    void succeedsWithOnlyStackOverflowWithoutClaimingOfficialEvidence() {
        StubTavilyClient tavily = new StubTavilyClient(request ->
                request.includeDomains().contains("stackoverflow.com")
                        ? response(List.of(result(
                                "SO",
                                "https://www.stackoverflow.com/questions/1",
                                "community",
                                0.7)))
                        : response(List.of()));
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project error\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.payload())
                .containsEntry("officialEvidenceCount", 0)
                .containsEntry("stackOverflowEvidenceCount", 1);
        assertThat(evidence(result))
                .extracting(item -> item.get("type"))
                .containsExactly("STACK_OVERFLOW");
    }

    @Test
    void acceptsOnlyStackOverflowQuestionPagesOnExactSupportedHosts() {
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (!request.includeDomains().contains("stackoverflow.com")) {
                return response(List.of());
            }
            return response(List.of(
                    result(
                            "Meta",
                            "https://meta.stackoverflow.com/questions/1",
                            "bad",
                            0.99),
                    result(
                            "User",
                            "https://stackoverflow.com/users/1/name",
                            "bad",
                            0.98),
                    result(
                            "Tag",
                            "https://stackoverflow.com/tags/java",
                            "bad",
                            0.97),
                    result(
                            "Zero",
                            "https://stackoverflow.com/questions/0/title",
                            "bad",
                            0.96),
                    result(
                            "Not numeric",
                            "https://stackoverflow.com/questions/not-a-number/title",
                            "bad",
                            0.95),
                    result(
                            "Question",
                            "https://stackoverflow.com/questions/42/title?utm=a#answer-1",
                            "good",
                            0.8)));
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project error\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(evidence(result))
                .extracting(item -> item.get("url"))
                .containsExactly("https://stackoverflow.com/questions/42/title");
    }

    @Test
    void globallyDeduplicatesOfficialBeforeCommunityIgnoringQueryAndFragment() {
        AtomicInteger calls = new AtomicInteger();
        StubTavilyClient tavily = new StubTavilyClient(request ->
                calls.getAndIncrement() == 0
                        ? response(List.of(result(
                                "Official classification",
                                "https://stackoverflow.com/questions/42/title?utm=official#answer",
                                "official",
                                0.4)))
                        : response(List.of(result(
                                "Community duplicate",
                                "https://stackoverflow.com/questions/42/title?utm=community",
                                "community",
                                0.99))));
        ComponentEvidenceTool tool = tool(
                () -> List.of(stackOverflowOfficialConfig()),
                tavily,
                new CapturingRecorder(),
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project Stack Overflow\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(evidence(result))
                .extracting(item -> item.get("title"))
                .containsExactly("Official classification");
        assertThat(result.payload())
                .containsEntry("evidenceCount", 1)
                .containsEntry("officialEvidenceCount", 1)
                .containsEntry("stackOverflowEvidenceCount", 0);
    }

    @Test
    void auditsOneFailedRouteAndReturnsDegradedSuccessFromTheOther() {
        CapturingRecorder recorder = new CapturingRecorder();
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            if (!request.includeDomains().contains("stackoverflow.com")) {
                throw new TavilySearchException(
                        "Tavily official search failed",
                        500,
                        "{\"error\":\"upstream\"}");
            }
            return response(List.of(result(
                    "SO",
                    "https://stackoverflow.com/questions/4",
                    "community",
                    0.8)));
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project timeout\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.payload().get("searchErrors").toString())
                .contains("OFFICIAL_DOC")
                .contains("SEARCH_FAILED")
                .doesNotContain("Tavily official search failed");
        assertThat(result.payload()).containsEntry("officialEvidenceCount", 0);
        assertThat(recorder.records).hasSize(2);
        assertThat(recorder.records.get(0).rawResponseJson())
                .isEqualTo("{\"error\":\"upstream\"}");
        assertThat(recorder.records.get(0).matchedUrlsJson()).isEqualTo("[]");
        assertThat(recorder.records.get(1).matchedUrlsJson())
                .contains("stackoverflow.com/questions/4");
    }

    @Test
    void auditsBothFailedRoutesAndReturnsFailed() {
        CapturingRecorder recorder = new CapturingRecorder();
        StubTavilyClient tavily = new StubTavilyClient(request -> {
            throw new TavilySearchException("Tavily unavailable", null, null);
        });
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project unavailable\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage())
                .contains("OFFICIAL_DOC:SEARCH_FAILED")
                .contains("STACK_OVERFLOW:SEARCH_FAILED")
                .doesNotContain("Tavily unavailable");
        assertThat(recorder.records).hasSize(2);
        assertThat(recorder.records)
                .extracting(EvidenceSearchRecord::rawResponseJson)
                .containsExactly("{}", "{}");
    }

    @Test
    void recorderFailureIsAttemptedOncePerRouteAndFailsThatRouteClosed() {
        FailingRecorder recorder = new FailingRecorder(1);
        StubTavilyClient tavily = new StubTavilyClient(request ->
                request.includeDomains().contains("stackoverflow.com")
                        ? response(List.of(result(
                                "SO",
                                "https://stackoverflow.com/questions/7",
                                "community",
                                0.8)))
                        : response(List.of(result(
                                "Official",
                                "https://docs.example.com/project/guide",
                                "official",
                                0.9))));
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project audit\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(recorder.callCount).hasValue(2);
        assertThat(evidence(result))
                .extracting(item -> item.get("type"))
                .containsExactly("STACK_OVERFLOW");
        assertThat(result.payload().get("searchErrors").toString())
                .contains("OFFICIAL_DOC")
                .contains("AUDIT_FAILED")
                .doesNotContain("recorder-secret");
    }

    @Test
    void persistentRecorderFailureDoesNotRetryOrEscapeAndBothRoutesAreSummarized() {
        FailingRecorder recorder = new FailingRecorder(Integer.MAX_VALUE);
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                request -> response(List.of(result(
                        "Evidence",
                        request.includeDomains().contains("stackoverflow.com")
                                ? "https://stackoverflow.com/questions/8"
                                : "https://docs.example.com/project/guide",
                        "content",
                        0.8))),
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project audit\"}"),
                context());

        assertThat(recorder.callCount).hasValue(2);
        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage())
                .contains("OFFICIAL_DOC:AUDIT_FAILED")
                .contains("STACK_OVERFLOW:AUDIT_FAILED")
                .doesNotContain("recorder-secret");
    }

    @Test
    void sanitizesRawErrorBodyAndNeverExposesExceptionMessageSecrets() {
        String storedSecret = "stored-secret";
        String apiSecret = "abc-secret";
        String messageSecret = "public-secret";
        CapturingRecorder recorder = new CapturingRecorder();
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                request -> {
                    if (!request.includeDomains().contains("stackoverflow.com")) {
                        throw new TavilySearchException(
                                "gateway token=" + messageSecret,
                                502,
                                """
                                        {
                                          "Authorization": "Bearer stored-secret",
                                          "nested": {"api_key": "abc-secret"}
                                        }
                                        """);
                    }
                    return response(List.of(result(
                            "SO",
                            "https://stackoverflow.com/questions/9",
                            "community",
                            0.7)));
                },
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project secret handling\"}"),
                context());

        String recorded = recorder.records.toString();
        assertThat(recorded)
                .contains("[REDACTED]")
                .doesNotContain(storedSecret)
                .doesNotContain(apiSecret)
                .doesNotContain(messageSecret);
        assertThat(result.toString())
                .doesNotContain(storedSecret)
                .doesNotContain(apiSecret)
                .doesNotContain(messageSecret);
        assertThat(result.payload().get("searchErrors").toString())
                .contains("OFFICIAL_DOC")
                .contains("SEARCH_FAILED")
                .contains("502");
    }

    @Test
    void associatesEvidenceAuditWithContextToolCallId() {
        UUID toolCallId = UUID.fromString("00000000-0000-0000-0000-000000000099");
        CapturingRecorder recorder = new CapturingRecorder();
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                request -> response(List.of()),
                recorder,
                5);

        tool.execute(
                arguments("{\"question\":\"Project audit association\"}"),
                context(toolCallId));

        assertThat(recorder.records)
                .extracting(EvidenceSearchRecord::toolCallId)
                .containsExactly(toolCallId, toolCallId);
    }

    @Test
    void sanitizesAuditQueryTextAndDropsSensitiveUrlQueryParameters() {
        CapturingRecorder recorder = new CapturingRecorder();
        StubTavilyClient tavily = new StubTavilyClient(request ->
                request.includeDomains().contains("stackoverflow.com")
                        ? response(List.of())
                        : response(List.of(result(
                                "Official",
                                "https://docs.example.com/project/guide?token=url-secret#section",
                                "official",
                                0.9))));
        ComponentEvidenceTool tool = tool(
                () -> List.of(projectConfig()),
                tavily,
                recorder,
                5);

        ToolCallResult result = tool.execute(
                arguments("{\"question\":\"Project token=query-secret\"}"),
                context());

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(evidence(result))
                .extracting(item -> item.get("url"))
                .containsExactly("https://docs.example.com/project/guide");
        assertThat(recorder.records)
                .extracting(EvidenceSearchRecord::queryText)
                .allSatisfy(value -> assertThat(value)
                        .doesNotContain("query-secret")
                        .contains("[REDACTED]"));
        assertThat(recorder.records)
                .extracting(EvidenceSearchRecord::matchedUrlsJson)
                .allSatisfy(value -> assertThat(value).doesNotContain("url-secret"));
    }

    private ComponentEvidenceTool tool(
            ComponentKnowledgeConfigRepository repository,
            TavilySearchClient tavily,
            EvidenceSearchRecorder recorder,
            int defaultMaxResults) {
        return new ComponentEvidenceTool(
                repository,
                tavily,
                recorder,
                OBJECT_MAPPER,
                defaultMaxResults);
    }

    private ToolCallArguments arguments(String rawJson) {
        try {
            return new ToolCallArguments(rawJson, OBJECT_MAPPER.readTree(rawJson));
        }
        catch (JsonProcessingException exception) {
            throw new AssertionError(exception);
        }
    }

    private ToolCallContext context() {
        return context(null);
    }

    private ToolCallContext context(UUID toolCallId) {
        return new ToolCallContext(
                "user-1",
                "conversation-1",
                "CHAT",
                "business-1",
                toolCallId,
                ToolCallEventSink.noop());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> evidence(ToolCallResult result) {
        return (List<Map<String, Object>>) result.payload().get("evidence");
    }

    private List<String> readStringList(String json) throws Exception {
        return OBJECT_MAPPER.readerForListOf(String.class).readValue(json);
    }

    private static TavilySearchResult result(
            String title,
            String url,
            String content,
            double score) {
        return new TavilySearchResult(title, url, content, score);
    }

    private static TavilySearchResponse response(List<TavilySearchResult> results) {
        return response(results, "{\"results\":[]}");
    }

    private static TavilySearchResponse response(
            List<TavilySearchResult> results,
            String rawResponseJson) {
        return new TavilySearchResponse(results, rawResponseJson);
    }

    private static ComponentKnowledgeConfig springWebSocketConfig() {
        return config(
                "spring-websocket",
                "Spring WebSocket",
                List.of("spring websocket", "spring ws"),
                List.of("docs.spring.io"),
                List.of(
                        "https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                List.of("spring-websocket", "websocket"),
                List.of("websocket", "stomp", "authentication"));
    }

    private static ComponentKnowledgeConfig projectConfig() {
        return config(
                "project",
                "Project",
                List.of("project"),
                List.of("docs.example.com"),
                List.of("https://docs.example.com/project/"),
                List.of("project"),
                List.of("project", "configuration"));
    }

    private static ComponentKnowledgeConfig pgvectorConfig() {
        return config(
                "pgvector",
                "pgvector",
                List.of("pg vector"),
                List.of("github.com"),
                List.of("https://github.com/pgvector/pgvector"),
                List.of("pgvector"),
                List.of("pgvector", "vector index"));
    }

    private static ComponentKnowledgeConfig stackOverflowOfficialConfig() {
        return config(
                "project",
                "Project",
                List.of("project"),
                List.of("stackoverflow.com"),
                List.of("https://stackoverflow.com/questions/"),
                List.of("project"),
                List.of("project", "stack overflow"));
    }

    private static ComponentKnowledgeConfig config(
            String code,
            String name,
            List<String> aliases,
            List<String> officialDomains,
            List<String> officialEntryUrls,
            List<String> stackOverflowTags,
            List<String> backendKeywords) {
        return new ComponentKnowledgeConfig(
                code,
                name,
                aliases,
                officialDomains,
                officialEntryUrls,
                stackOverflowTags,
                backendKeywords,
                100,
                true);
    }

    private static final class StubTavilyClient implements TavilySearchClient {

        private final Function<TavilySearchRequest, TavilySearchResponse> behavior;
        private final List<TavilySearchRequest> requests = new ArrayList<>();

        private StubTavilyClient(
                Function<TavilySearchRequest, TavilySearchResponse> behavior) {
            this.behavior = behavior;
        }

        @Override
        public TavilySearchResponse search(TavilySearchRequest request) {
            requests.add(request);
            return behavior.apply(request);
        }
    }

    private static final class CapturingRecorder implements EvidenceSearchRecorder {

        private final List<EvidenceSearchRecord> records = new ArrayList<>();

        @Override
        public void record(EvidenceSearchRecord record) {
            records.add(record);
        }
    }

    private static final class FailingRecorder implements EvidenceSearchRecorder {

        private final int failures;
        private final AtomicInteger callCount = new AtomicInteger();

        private FailingRecorder(int failures) {
            this.failures = failures;
        }

        @Override
        public void record(EvidenceSearchRecord record) {
            if (callCount.incrementAndGet() <= failures) {
                throw new IllegalStateException("recorder-secret");
            }
        }
    }
}
