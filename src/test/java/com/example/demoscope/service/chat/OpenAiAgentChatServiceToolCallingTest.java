package com.example.demoscope.service.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.chat.ChatEvidenceAnalyzer;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.service.memory.MemoryOrchestrator;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class OpenAiAgentChatServiceToolCallingTest {

    @Test
    void callsToolCallingModelWithChatContextAndRecordsSuccessfulTurn() {
        MemoryOrchestrator orchestrator = mock(MemoryOrchestrator.class);
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        ChatEvidenceAnalyzer analyzer = mock(ChatEvidenceAnalyzer.class);
        MemoryContext memoryContext = new MemoryContext(
                List.of(),
                List.of(),
                List.of(new KnowledgeChunk(
                        "guide.md",
                        "raw recall must not leak")));
        when(orchestrator.prepare("user-42", "conversation-a", "question"))
                .thenReturn(memoryContext);
        when(analyzer.analyze(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                eq(memoryContext),
                any(EvidenceAnalysisEventSink.class)))
                .thenReturn(ChatEvidenceTestFixtures.analyzedEvidence(
                        "AgentScope knowledge"));

        AtomicReference<TokenUsageContext> tokenUsageContext = new AtomicReference<>();
        AtomicReference<ToolCallContext> toolCallContext = new AtomicReference<>();
        when(model.generate(
                eq("You are a helpful AI assistant."),
                any(String.class),
                eq("question"),
                any(ToolCallContext.class)))
                .thenAnswer(invocation -> {
                    tokenUsageContext.set(TokenUsageContextHolder.current());
                    toolCallContext.set(invocation.getArgument(3));
                    return "answer";
                });
        OpenAiAgentChatService service = new OpenAiAgentChatService(
                model,
                orchestrator,
                analyzer,
                ChatEvidenceTestFixtures.promptBuilder(),
                "You are a helpful AI assistant.",
                Clock.systemUTC());

        String answer = service.chat("user-42", "conversation-a", "question");

        assertEquals("answer", answer);
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(model).generate(
                eq("You are a helpful AI assistant."),
                promptCaptor.capture(),
                eq("question"),
                any(ToolCallContext.class));
        assertTrue(promptCaptor.getValue().contains("AgentScope knowledge"));
        assertFalse(promptCaptor.getValue().contains(
                "raw recall must not leak"));

        assertEquals("CHAT", tokenUsageContext.get().businessType());
        assertEquals("user-42", tokenUsageContext.get().userId());
        assertEquals("conversation-a", tokenUsageContext.get().conversationId());

        assertEquals("user-42", toolCallContext.get().userId());
        assertEquals("conversation-a", toolCallContext.get().conversationId());
        assertEquals("CHAT", toolCallContext.get().businessType());
        assertNull(toolCallContext.get().businessId());
        assertNull(toolCallContext.get().toolCallId());
        assertSame(ToolCallEventSink.noop(), toolCallContext.get().eventSink());
        verify(orchestrator).recordTurn("user-42", "conversation-a", "question", "answer");
    }
}
