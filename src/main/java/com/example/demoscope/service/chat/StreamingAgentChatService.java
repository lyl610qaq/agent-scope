package com.example.demoscope.service.chat;

import com.example.demoscope.biz.chat.ChatEvidenceAnalyzer;
import com.example.demoscope.biz.chat.PromptContextBuilder;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.service.memory.MemoryOrchestrator;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class StreamingAgentChatService {

    private final ToolCallingModelService modelService;
    private final MemoryOrchestrator memoryOrchestrator;
    private final ChatEvidenceAnalyzer chatEvidenceAnalyzer;
    private final PromptContextBuilder promptContextBuilder;
    private final String systemPrompt;
    private final Clock clock;

    public StreamingAgentChatService(
            ToolCallingModelService modelService,
            MemoryOrchestrator memoryOrchestrator,
            ChatEvidenceAnalyzer chatEvidenceAnalyzer,
            PromptContextBuilder promptContextBuilder,
            @Value("${agentscope.chat.system-prompt:You are a helpful AI assistant.}") String systemPrompt,
            Clock clock) {
        this.modelService = modelService;
        this.memoryOrchestrator = memoryOrchestrator;
        this.chatEvidenceAnalyzer = chatEvidenceAnalyzer;
        this.promptContextBuilder = promptContextBuilder;
        this.systemPrompt = systemPrompt;
        this.clock = clock;
    }

    public String chat(
            String userId,
            String conversationId,
            String message,
            Consumer<String> onDelta) {
        return chat(userId, conversationId, message, onDelta, ToolCallEventSink.noop());
    }

    public String chat(
            String userId,
            String conversationId,
            String message,
            Consumer<String> onDelta,
            ToolCallEventSink eventSink) {
        Objects.requireNonNull(onDelta, "onDelta");
        Objects.requireNonNull(eventSink, "eventSink");
        return RequestMetadataContextHolder.callWithCurrentOrNew(
                clock,
                () -> TokenUsageContextHolder.callWithContext(
                        new TokenUsageContext(
                                userId,
                                conversationId,
                                "CHAT",
                                null),
                        () -> {
                            MemoryContext memoryContext =
                                    memoryOrchestrator.prepare(
                                            userId,
                                            conversationId,
                                            message);
                            EvidenceAnalysisResult evidence =
                                    chatEvidenceAnalyzer.analyze(
                                            userId,
                                            conversationId,
                                            message,
                                            memoryContext,
                                            EvidenceAnalysisEventSink.noop());
                            String modelPrompt = promptContextBuilder.build(
                                    systemPrompt,
                                    memoryContext,
                                    evidence,
                                    message);
                            ToolCallContext toolCallContext =
                                    new ToolCallContext(
                                            userId,
                                            conversationId,
                                            "CHAT",
                                            null,
                                            eventSink);
                            String completedAnswer =
                                    ModelCallPurposeContextHolder.callWithPurpose(
                                            ModelCallPurpose.CHAT_RESPONSE,
                                            () -> modelService.generateStream(
                                                    systemPrompt,
                                                    modelPrompt,
                                                    message,
                                                    toolCallContext,
                                                    onDelta));
                            memoryOrchestrator.recordTurn(
                                    userId,
                                    conversationId,
                                    message,
                                    completedAnswer);
                            return completedAnswer;
                        }));
    }
}
