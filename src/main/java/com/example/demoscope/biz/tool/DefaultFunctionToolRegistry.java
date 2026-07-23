package com.example.demoscope.biz.tool;

import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DefaultFunctionToolRegistry implements FunctionToolRegistry {

    private final Map<String, FunctionTool> toolsByName;
    private final List<FunctionToolDefinition> definitions;

    public DefaultFunctionToolRegistry(List<FunctionTool> tools) {
        Objects.requireNonNull(tools, "tools");

        Map<String, FunctionTool> orderedTools = new LinkedHashMap<>();
        List<FunctionToolDefinition> orderedDefinitions = new ArrayList<>();
        for (FunctionTool tool : tools) {
            FunctionTool nonNullTool = Objects.requireNonNull(tool, "tool");
            FunctionToolDefinition definition = Objects.requireNonNull(nonNullTool.definition(), "definition");
            String definitionName = Objects.requireNonNull(definition.name(), "function tool definition name");
            if (definitionName.isBlank()) {
                throw new IllegalArgumentException("blank function tool name");
            }
            String toolName = Objects.requireNonNull(nonNullTool.name(), "function tool name");
            if (!definitionName.equals(toolName)) {
                throw new IllegalArgumentException(
                        "function tool name mismatch: tool.name()=" + toolName
                                + ", definition.name()=" + definitionName);
            }
            if (orderedTools.putIfAbsent(definitionName, nonNullTool) != null) {
                throw new IllegalArgumentException("duplicate function tool: " + definitionName);
            }
            orderedDefinitions.add(definition);
        }

        this.toolsByName = Collections.unmodifiableMap(new LinkedHashMap<>(orderedTools));
        this.definitions = List.copyOf(orderedDefinitions);
    }

    @Override
    public FunctionTool findRequired(String name) {
        FunctionTool tool = toolsByName.get(name);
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
