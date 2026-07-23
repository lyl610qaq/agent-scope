package com.example.demoscope.biz.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FunctionToolRegistryTest {

    @Test
    void findsToolByNameAndRejectsUnknownTool() {
        FunctionTool tool = new StubTool("search_component_evidence");
        FunctionToolRegistry registry = new DefaultFunctionToolRegistry(List.of(tool));

        assertThat(registry.findRequired("search_component_evidence")).isSameAs(tool);

        assertThatThrownBy(() -> registry.findRequired("missing_tool"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown function tool");
    }

    @Test
    void rejectsDuplicateToolNames() {
        FunctionTool first = new StubTool("query_database");
        FunctionTool second = new StubTool("query_database");

        assertThatThrownBy(() -> new DefaultFunctionToolRegistry(List.of(first, second)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate function tool");
    }

    @Test
    void rejectsToolNameThatDiffersFromDefinitionName() {
        FunctionTool tool = new MismatchedNameTool("lookup_alias", "search_component_evidence");

        assertThatThrownBy(() -> new DefaultFunctionToolRegistry(List.of(tool)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("function tool name mismatch")
                .hasMessageContaining("lookup_alias")
                .hasMessageContaining("search_component_evidence");
    }

    @Test
    void rejectsBlankToolNames() {
        FunctionTool tool = new StubTool(" ");

        assertThatThrownBy(() -> new DefaultFunctionToolRegistry(List.of(tool)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank function tool");
    }

    @Test
    void returnsDefinitionsInRegistrationOrder() {
        FunctionTool first = new StubTool("search_component_evidence");
        FunctionTool second = new StubTool("query_database");
        FunctionToolRegistry registry = new DefaultFunctionToolRegistry(List.of(first, second));

        assertThat(registry.definitions())
                .extracting(FunctionToolDefinition::name)
                .containsExactly("search_component_evidence", "query_database");
    }

    @Test
    void copiesInputToolListAtConstruction() {
        FunctionTool first = new StubTool("search_component_evidence");
        FunctionTool addedLater = new StubTool("query_database");
        List<FunctionTool> tools = new ArrayList<>();
        tools.add(first);
        FunctionToolRegistry registry = new DefaultFunctionToolRegistry(tools);

        tools.add(addedLater);

        assertThat(registry.definitions())
                .extracting(FunctionToolDefinition::name)
                .containsExactly("search_component_evidence");
        assertThatThrownBy(() -> registry.findRequired("query_database"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown function tool");
    }

    @Test
    void returnsUnmodifiableDefinitionsList() {
        FunctionTool tool = new StubTool("search_component_evidence");
        FunctionToolRegistry registry = new DefaultFunctionToolRegistry(List.of(tool));

        assertThatThrownBy(() -> registry.definitions().add(
                new FunctionToolDefinition("query_database", "test", Map.of("type", "object"))))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void recursivelyCopiesAndFreezesToolCallResultPayload() {
        List<Object> evidence = new ArrayList<>(List.of("first"));
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("evidence", evidence);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("result", nested);

        ToolCallResult result = ToolCallResult.success("search_component_evidence", payload, 1);

        evidence.add("second");
        nested.put("changed", true);
        payload.put("late", "value");

        assertThat(result.payload()).containsOnlyKeys("result");
        Map<?, ?> frozenNested = (Map<?, ?>) result.payload().get("result");
        List<?> frozenEvidence = (List<?>) frozenNested.get("evidence");
        assertThat(frozenNested.containsKey("changed")).isFalse();
        assertThat(frozenEvidence).hasSize(1);
        assertThat(frozenEvidence.get(0)).isEqualTo("first");
        assertThatThrownBy(frozenNested::clear)
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(frozenEvidence::clear)
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void normalizesArraysAndCollectionsToFrozenLists() {
        int[] scores = {1, 2};
        LinkedHashSet<String> labels = new LinkedHashSet<>(List.of("first", "second"));
        ToolCallResult result = ToolCallResult.success(
                "search_component_evidence",
                Map.of("scores", scores, "labels", labels),
                2);

        scores[0] = 99;
        labels.add("third");

        List<?> frozenScores = (List<?>) result.payload().get("scores");
        List<?> frozenLabels = (List<?>) result.payload().get("labels");
        assertThat(frozenScores).hasSize(2);
        assertThat(frozenScores.get(0)).isEqualTo(1);
        assertThat(frozenScores.get(1)).isEqualTo(2);
        assertThat(frozenLabels).hasSize(2);
        assertThat(frozenLabels.get(0)).isEqualTo("first");
        assertThat(frozenLabels.get(1)).isEqualTo("second");
        assertThatThrownBy(frozenScores::clear)
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(frozenLabels::clear)
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsUnsupportedPayloadValues() {
        assertThatThrownBy(() -> ToolCallResult.success(
                "search_component_evidence",
                Map.of("unsupported", new StringBuilder("value")),
                0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported tool call payload value")
                .hasMessageContaining("payload.unsupported")
                .hasMessageContaining(StringBuilder.class.getName());
    }

    @Test
    void rejectsNonStringPayloadMapKeys() {
        Map<Object, Object> nested = new LinkedHashMap<>();
        nested.put(1, "value");

        assertThatThrownBy(() -> ToolCallResult.success(
                "search_component_evidence",
                Map.of("nested", nested),
                0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("non-string tool call payload key")
                .hasMessageContaining("payload.nested");
    }

    @Test
    void rejectsCyclicPayloadValues() {
        List<Object> cyclic = new ArrayList<>();
        cyclic.add(cyclic);

        assertThatThrownBy(() -> ToolCallResult.success(
                "search_component_evidence",
                Map.of("cyclic", cyclic),
                0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cyclic tool call payload value")
                .hasMessageContaining("payload.cyclic[0]");
    }

    private record StubTool(String name) implements FunctionTool {

        @Override
        public FunctionToolDefinition definition() {
            return new FunctionToolDefinition(name, "test", Map.of("type", "object"));
        }

        @Override
        public ToolCallResult execute(ToolCallArguments arguments, ToolCallContext context) {
            return ToolCallResult.success(name, Map.of("ok", true), 1);
        }
    }

    private record MismatchedNameTool(String name, String definitionName) implements FunctionTool {

        @Override
        public FunctionToolDefinition definition() {
            return new FunctionToolDefinition(definitionName, "test", Map.of("type", "object"));
        }

        @Override
        public ToolCallResult execute(ToolCallArguments arguments, ToolCallContext context) {
            return ToolCallResult.success(definitionName, Map.of("ok", true), 1);
        }
    }
}
