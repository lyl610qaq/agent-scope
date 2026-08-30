package com.example.demoscope.service.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.service.memory.MemoryOrchestrator;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StreamingAgentChatServiceToolCallingTest {

    @Test
    void streamsThroughToolCallingModelForwardsToolEventsAndRecordsCompletedAnswer() {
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
        when(model.generateStream(
                eq("You are a helpful AI assistant."),
                any(String.class),
                eq("question"),
                any(ToolCallContext.class),
                any()))
                .thenAnswer(invocation -> {
                    tokenUsageContext.set(TokenUsageContextHolder.current());
                    ToolCallContext context = invocation.getArgument(3);
                    toolCallContext.set(context);
                    context.eventSink().started("query_rag_knowledge", "calling rag");
                    context.eventSink().finished("query_rag_knowledge", ToolCallStatus.SUCCESS, 1);
                    Consumer<String> onDelta = invocation.getArgument(4);
                    onDelta.accept("answer");
                    return "answer";
                });
        StreamingAgentChatService service = new StreamingAgentChatService(
                model,
                orchestrator,
                analyzer,
                ChatEvidenceTestFixtures.promptBuilder(),
                "You are a helpful AI assistant.",
                Clock.systemUTC());
        List<String> deltas = new ArrayList<>();
        List<String> events = new ArrayList<>();
        ToolCallEventSink eventSink = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                events.add("started:" + toolName + ":" + message);
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                events.add("finished:" + toolName + ":" + status + ":" + evidenceCount);
            }
        };

        String answer = service.chat(
                "user-42",
                "conversation-a",
                "question",
                deltas::add,
                eventSink);

        assertEquals("answer", answer);
        assertEquals(List.of("answer"), deltas);
        assertEquals(List.of(
                "started:query_rag_knowledge:calling rag",
                "finished:query_rag_knowledge:SUCCESS:1"), events);
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(model).generateStream(
                eq("You are a helpful AI assistant."),
                promptCaptor.capture(),
                eq("question"),
                any(ToolCallContext.class),
                any());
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
        assertEquals(eventSink, toolCallContext.get().eventSink());
        verify(analyzer).analyze(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                eq(memoryContext),
                eq(eventSink));
        verify(orchestrator).recordTurn("user-42", "conversation-a", "question", "answer");
    }
}
