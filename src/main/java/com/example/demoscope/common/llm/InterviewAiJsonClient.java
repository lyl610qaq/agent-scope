package com.example.demoscope.common.llm;

import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;

public final class InterviewAiJsonClient {

    private final ToolCallingModelService toolCallingModelService;
    private final ChatTextModel legacyModel;
    private final ObjectMapper objectMapper;

    public InterviewAiJsonClient(
            ToolCallingModelService toolCallingModelService,
            ObjectMapper objectMapper) {
        this.toolCallingModelService = toolCallingModelService;
        this.legacyModel = null;
        this.objectMapper = objectMapper;
    }

    public InterviewAiJsonClient(
            ChatTextModel legacyModel,
            ObjectMapper objectMapper) {
        this.toolCallingModelService = null;
        this.legacyModel = legacyModel;
        this.objectMapper = objectMapper;
    }

    public <T> T call(
            String systemPrompt,
            String userPrompt,
            Class<T> type) {
        String raw = generate(systemPrompt, userPrompt);
        if (raw == null || raw.isBlank() || raw.contains("```")) {
            throw new InvalidOutputException("AI returned invalid JSON");
        }
        try {
            return objectMapper.readValue(raw, type);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new InvalidOutputException(
                    "AI returned invalid JSON",
                    exception);
        }
    }

    private String generate(String systemPrompt, String userPrompt) {
        return ModelCallPurposeContextHolder.callWithPurpose(
                ModelCallPurpose.INTERVIEW,
                () -> generateWithTokenUsageContext(systemPrompt, userPrompt));
    }

    private String generateWithTokenUsageContext(
            String systemPrompt,
            String userPrompt) {
        Supplier<String> operation = () -> generateWithToolContext(
                systemPrompt,
                userPrompt);
        TokenUsageContext current = TokenUsageContextHolder.current();
        if (!"UNKNOWN".equals(current.businessType())) {
            return operation.get();
        }
        return TokenUsageContextHolder.callWithContext(
                new TokenUsageContext(null, null, "INTERVIEW", null),
                operation);
    }

    private String generateWithToolContext(
            String systemPrompt,
            String userPrompt) {
        ToolCallContext context = ToolCallContextHolder.current();
        if ("UNKNOWN".equals(context.businessType())) {
            context = new ToolCallContext(
                    null,
                    null,
                    "INTERVIEW",
                    null,
                    ToolCallEventSink.noop());
        }
        if (toolCallingModelService == null) {
            return legacyModel.generate(systemPrompt, userPrompt);
        }
        return toolCallingModelService.generate(
                systemPrompt,
                userPrompt,
                userPrompt,
                context);
    }

    public static final class InvalidOutputException extends RuntimeException {

        public InvalidOutputException(String message) {
            super(message);
        }

        public InvalidOutputException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
