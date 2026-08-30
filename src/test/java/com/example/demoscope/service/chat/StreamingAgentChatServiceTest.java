package com.example.demoscope.service.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.chat.ChatEvidenceAnalyzer;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.service.memory.MemoryOrchestrator;
import java.util.ArrayList;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class StreamingAgentChatServiceTest {

    @Test
    void streamsModelDeltasAndRecordsCompletedAnswer() {
        MemoryOrchestrator orchestrator = mock(MemoryOrchestrator.class);
        MemoryContext memoryContext = new MemoryContext(
                List.of(),
                List.of(),
                List.of(new KnowledgeChunk(
                        "guide.md",
                        "raw recall must not leak")));
        when(orchestrator.prepare("user-42", "conversation-a", "question"))
                .thenReturn(memoryContext);

        AtomicReference<String> systemPrompt = new AtomicReference<>();
        AtomicReference<String> userPrompt = new AtomicReference<>();
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        AtomicReference<ModelCallPurpose> recordPurpose = new AtomicReference<>();
        AtomicReference<TokenUsageContext> tokenUsageContext = new AtomicReference<>();
        AtomicReference<RequestMetadata> prepareMetadata = new AtomicReference<>();
        AtomicReference<RequestMetadata> recordMetadata = new AtomicReference<>();
        when(orchestrator.prepare("user-42", "conversation-a", "question"))
                .thenAnswer(invocation -> {
                    prepareMetadata.set(RequestMetadataContextHolder.current()
                            .orElseThrow());
                    return memoryContext;
                });
        org.mockito.Mockito.doAnswer(invocation -> {
            recordMetadata.set(RequestMetadataContextHolder.current()
                    .orElseThrow());
            recordPurpose.set(ModelCallPurposeContextHolder.current());
            return null;
        }).when(orchestrator).recordTurn(
                "user-42", "conversation-a", "question", "hello world");
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        ChatEvidenceAnalyzer analyzer = mock(ChatEvidenceAnalyzer.class);
        when(analyzer.analyze(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                eq(memoryContext),
                any(EvidenceAnalysisEventSink.class)))
                .thenReturn(ChatEvidenceTestFixtures.analyzedEvidence(
                        "AgentScope knowledge"));
        when(model.generateStream(
                anyString(),
                anyString(),
                eq("question"),
                any(ToolCallContext.class),
                any()))
                .thenAnswer(invocation -> {
                    systemPrompt.set(invocation.getArgument(0));
                    userPrompt.set(invocation.getArgument(1));
                    modelPurpose.set(ModelCallPurposeContextHolder.current());
                    tokenUsageContext.set(TokenUsageContextHolder.current());
                    Consumer<String> onDelta = invocation.getArgument(4);
                    onDelta.accept("hello");
                    onDelta.accept(" world");
                    return "hello world";
                });
        StreamingAgentChatService service = new StreamingAgentChatService(
                model,
                orchestrator,
                analyzer,
                ChatEvidenceTestFixtures.promptBuilder(),
                "You are a helpful AI assistant.",
                fixedClock());

        List<String> deltas = new ArrayList<>();
        String answer = service.chat("user-42", "conversation-a", "question", deltas::add);

        assertEquals("hello world", answer);
        assertEquals(List.of("hello", " world"), deltas);
        assertEquals("You are a helpful AI assistant.", systemPrompt.get());
        assertTrue(userPrompt.get().contains("AgentScope knowledge"));
        assertFalse(userPrompt.get().contains("raw recall must not leak"));
        assertEquals("CHAT", tokenUsageContext.get().businessType());
        assertEquals("user-42", tokenUsageContext.get().userId());
        assertEquals("conversation-a", tokenUsageContext.get().conversationId());
        assertEquals(prepareMetadata.get(), recordMetadata.get());
        assertEquals(fixedClock().instant(), prepareMetadata.get().requestAt());
        assertEquals(ModelCallPurpose.CHAT_RESPONSE, modelPurpose.get());
        assertEquals(ModelCallPurpose.UNSPECIFIED, recordPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
        verify(model).generateStream(
                eq("You are a helpful AI assistant."),
                anyString(),
                eq("question"),
                any(ToolCallContext.class),
                any());
        verify(orchestrator).recordTurn("user-42", "conversation-a", "question", "hello world");
        InOrder order = inOrder(orchestrator, analyzer, model);
        order.verify(orchestrator).prepare(
                "user-42", "conversation-a", "question");
        order.verify(analyzer).analyze(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                eq(memoryContext),
                any(EvidenceAnalysisEventSink.class));
        order.verify(model).generateStream(
                eq("You are a helpful AI assistant."),
                anyString(),
                eq("question"),
                any(ToolCallContext.class),
                any());
        order.verify(orchestrator).recordTurn(
                "user-42", "conversation-a", "question", "hello world");
    }

    @Test
    void doesNotRecordTurnWhenStreamingFails() {
        MemoryOrchestrator orchestrator = mock(MemoryOrchestrator.class);
        when(orchestrator.prepare("user-42", "conversation-a", "question"))
                .thenReturn(new MemoryContext(List.of(), List.of(), List.of()));
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        ChatEvidenceAnalyzer analyzer = mock(ChatEvidenceAnalyzer.class);
        when(analyzer.analyze(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(MemoryContext.class),
                any(EvidenceAnalysisEventSink.class)))
                .thenReturn(ChatEvidenceTestFixtures.analyzedEvidence(
                        "selected evidence"));
        when(model.generateStream(
                anyString(),
                anyString(),
                eq("question"),
                any(ToolCallContext.class),
                any()))
                .thenAnswer(invocation -> {
                    modelPurpose.set(ModelCallPurposeContextHolder.current());
                    Consumer<String> onDelta = invocation.getArgument(4);
                    onDelta.accept("partial");
                    throw new IllegalStateException("model unavailable");
                });
        StreamingAgentChatService service = new StreamingAgentChatService(
                model,
                orchestrator,
                analyzer,
                ChatEvidenceTestFixtures.promptBuilder(),
                "You are a helpful AI assistant.",
                fixedClock());

        assertThrows(
                IllegalStateException.class,
                () -> service.chat("user-42", "conversation-a", "question", ignored -> {
                }));

        assertEquals(ModelCallPurpose.CHAT_RESPONSE, modelPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
        verify(orchestrator, never()).recordTurn(
                anyString(),
                anyString(),
                anyString(),
                anyString());
    }

    private Clock fixedClock() {
        return Clock.fixed(
                Instant.parse("2026-07-21T02:00:00Z"),
                ZoneOffset.UTC);
    }
}
