package com.example.demoscope.biz.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.common.llm.OpenAiToolCall;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolEvidenceBatchMapperTest {

    private final ToolEvidenceBatchMapper mapper =
            new ToolEvidenceBatchMapper(new ObjectMapper());

    @Test
    void mapsRagTavilyAndDatabaseResultsWithOriginToolCallIds() {
        List<RawEvidence> evidence = mapper.map(List.of(
                executed("call-rag", "query_rag_knowledge", ragResult()),
                executed(
                        "call-web",
                        "search_component_evidence",
                        tavilyResult()),
                executed("call-db", "query_database", databaseResult()),
                executed(
                        "call-failed",
                        "query_database",
                        ToolCallResult.failed(
                                "query_database",
                                "unavailable"))));

        assertThat(evidence).hasSize(4);
        assertThat(evidence)
                .extracting(RawEvidence::sourceType)
                .containsExactly(
                        EvidenceSourceType.RAG,
                        EvidenceSourceType.TAVILY,
                        EvidenceSourceType.DATABASE,
                        EvidenceSourceType.DATABASE);
        assertThat(evidence).allSatisfy(item ->
                assertThat(item.metadata()).containsKeys(
                        "originToolCallId",
                        "toolName"));
        assertThat(evidence).noneMatch(item ->
                "call-failed".equals(
                        item.metadata().get("originToolCallId")));

        RawEvidence web = evidence.get(1);
        assertThat(web.sourceRef()).isEqualTo(
                "https://docs.spring.io/spring-framework/reference/");
        assertThat(web.sourceTitle()).isEqualTo("Spring Reference");
        assertThat(web.metadata()).containsEntry(
                "authorityType",
                "OFFICIAL_DOC");
        assertThat(web.retrievalScore()).isEqualTo(0.93);

        RawEvidence firstRow = evidence.get(2);
        assertThat(firstRow.sourceRef()).isEqualTo("active_users#1");
        assertThat(firstRow.rawContent()).contains(
                "\"id\":7",
                "\"name\":\"Ada\"");
        assertThat(firstRow.metadata())
                .containsEntry("queryCode", "active_users")
                .containsEntry("rowNumber", 1)
                .containsEntry("fields", List.of("id", "name"));
    }

    @Test
    void skipsMalformedItemsButKeepsValidItemsFromSamePayload() {
        ToolCallResult result = ToolCallResult.success(
                "query_rag_knowledge",
                Map.of("chunks", List.of(
                        Map.of("source", "guide.md", "content", "valid"),
                        "not-an-object",
                        Map.of("source", "missing-content"),
                        Map.of("source", "blank.md", "content", "  "))),
                4);

        List<RawEvidence> evidence = mapper.map(List.of(
                executed("call-rag", "query_rag_knowledge", result)));

        assertThat(evidence).singleElement().satisfies(item -> {
            assertThat(item.sourceRef()).isEqualTo("guide.md");
            assertThat(item.rawContent()).isEqualTo("valid");
        });
    }

    @Test
    void ignoresInvalidScoreAndSkipsMalformedPayloadContainers() {
        ToolCallResult web = ToolCallResult.success(
                "search_component_evidence",
                Map.of("evidence", List.of(Map.of(
                        "type", "STACK_OVERFLOW",
                        "title", "Answer",
                        "url", "https://stackoverflow.com/q/1",
                        "content", "content",
                        "score", 2.0))),
                1);
        ToolCallResult database = ToolCallResult.success(
                "query_database",
                Map.of(
                        "queryCode", "active_users",
                        "fields", "not-a-list",
                        "rows", List.of(Map.of("id", 1))),
                1);

        List<RawEvidence> evidence = mapper.map(List.of(
                executed(
                        "call-web",
                        "search_component_evidence",
                        web),
                executed("call-db", "query_database", database)));

        assertThat(evidence).singleElement().satisfies(item -> {
            assertThat(item.sourceType()).isEqualTo(
                    EvidenceSourceType.TAVILY);
            assertThat(item.retrievalScore()).isNull();
        });
    }

    @Test
    void ignoresFailedClarificationAndUnknownToolResults() {
        List<RawEvidence> evidence = mapper.map(List.of(
                executed(
                        "failed",
                        "query_database",
                        ToolCallResult.failed(
                                "query_database",
                                "unavailable")),
                executed(
                        "clarify",
                        "query_database",
                        ToolCallResult.needClarification(
                                "query_database",
                                "provide filter")),
                executed(
                        "unknown",
                        "custom_tool",
                        ToolCallResult.success(
                                "custom_tool",
                                Map.of("content", "ignored"),
                                1))));

        assertThat(evidence).isEmpty();
    }

    private ExecutedToolCall executed(
            String id,
            String toolName,
            ToolCallResult result) {
        return new ExecutedToolCall(
                new OpenAiToolCall(id, toolName, "{}"),
                result);
    }

    private ToolCallResult ragResult() {
        return ToolCallResult.success(
                "query_rag_knowledge",
                Map.of("chunks", List.of(Map.of(
                        "source", "guide.md",
                        "content", "HashMap evidence"))),
                1);
    }

    private ToolCallResult tavilyResult() {
        return ToolCallResult.success(
                "search_component_evidence",
                Map.of("evidence", List.of(Map.of(
                        "type", "OFFICIAL_DOC",
                        "title", "Spring Reference",
                        "url",
                        "https://docs.spring.io/spring-framework/reference/",
                        "content", "Spring evidence",
                        "score", 0.93))),
                1);
    }

    private ToolCallResult databaseResult() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("id", 7);
        first.put("name", "Ada");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("id", 8);
        second.put("name", "Lin");
        return ToolCallResult.success(
                "query_database",
                Map.of(
                        "queryCode", "active_users",
                        "fields", List.of("id", "name"),
                        "rows", List.of(first, second)),
                2);
    }
}
