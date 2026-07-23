package com.example.demoscope.common.tool;

import com.fasterxml.jackson.databind.JsonNode;

public record ToolCallArguments(String rawJson, JsonNode json) {
}
