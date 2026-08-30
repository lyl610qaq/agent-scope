package com.example.demoscope.common.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.interview.InterviewAiContracts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InterviewAiJsonClientToolCallingTest {

    @Test
    void callsToolCallingModelWithInterviewContextWhenNoHolderExists() {
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        AtomicReference<ToolCallContext> toolContext = new AtomicReference<>();
        AtomicReference<TokenUsageContext> tokenContext = new AtomicReference<>();
        AtomicReference<String> analysisQuery = new AtomicReference<>();
        when(model.generate(
                anyString(),
                anyString(),
                anyString(),
                any(ToolCallContext.class)))
                .thenAnswer(invocation -> {
                    tokenContext.set(TokenUsageContextHolder.current());
                    analysisQuery.set(invocation.getArgument(2));
                    toolContext.set(invocation.getArgument(3));
                    return """
                            {"question":"Explain HashMap","skillTags":["JAVA"],"evidenceIds":[]}
                            """;
                });

        InterviewAiContracts.GeneratedQuestion question =
                new InterviewAiJsonClient(model, new ObjectMapper()).call(
                        "system",
                        "prompt",
                        InterviewAiContracts.GeneratedQuestion.class);

        assertEquals("Explain HashMap", question.question());
        assertEquals("prompt", analysisQuery.get());
        assertNull(toolContext.get().userId());
        assertNull(toolContext.get().conversationId());
        assertEquals("INTERVIEW", toolContext.get().businessType());
        assertNull(toolContext.get().businessId());
        assertSame(ToolCallEventSink.noop(), toolContext.get().eventSink());
        assertEquals("INTERVIEW", tokenContext.get().businessType());
    }

    @Test
    void reusesCurrentToolCallContextWhenHolderExists() {
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        AtomicReference<ToolCallContext> seen = new AtomicReference<>();
        when(model.generate(
                anyString(),
                anyString(),
                anyString(),
                any(ToolCallContext.class)))
                .thenAnswer(invocation -> {
                    seen.set(invocation.getArgument(3));
                    return """
                            {"question":"Explain volatile","skillTags":["CONCURRENCY"],"evidenceIds":[]}
                            """;
                });
        ToolCallEventSink sink = new TestSink();
        ToolCallContext outer = new ToolCallContext(
                "user-42",
                "conversation-7",
                "CHAT",
                "business-9",
                sink);
        InterviewAiJsonClient client =
                new InterviewAiJsonClient(model, new ObjectMapper());

        ToolCallContextHolder.runWithContext(
                outer,
                () -> client.call(
                        "system",
                        "prompt",
                        InterviewAiContracts.GeneratedQuestion.class));

        assertSame(outer, seen.get());
    }

    private static final class TestSink implements ToolCallEventSink {

        @Override
        public void started(String toolName, String message) {
        }

        @Override
        public void finished(
                String toolName,
                ToolCallStatus status,
                int evidenceCount) {
        }
    }
}
