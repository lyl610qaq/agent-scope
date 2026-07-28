package com.example.demoscope.service.chat;

import com.example.demoscope.biz.chat.PromptContextBuilder;
import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.common.llm.ModelCallPurpose;
import com.example.demoscope.common.llm.ModelCallPurposeContextHolder;
import com.example.demoscope.common.llm.TokenUsageContext;
import com.example.demoscope.common.llm.TokenUsageContextHolder;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.service.memory.MemoryOrchestrator;
import com.example.demoscope.domain.memory.MemoryContext;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OpenAiAgentChatService implements AgentChatService {

    private final ToolCallingModelService modelService;
    private final MemoryOrchestrator memoryOrchestrator;
    private final PromptContextBuilder promptContextBuilder;
    private final String systemPrompt;
    private final Clock clock;

    public OpenAiAgentChatService(
            ToolCallingModelService modelService,
            MemoryOrchestrator memoryOrchestrator,
            PromptContextBuilder promptContextBuilder,
            @Value("${agentscope.chat.system-prompt:You are a helpful AI assistant.}") String systemPrompt,
            Clock clock) {
        this.modelService = modelService;
        this.memoryOrchestrator = memoryOrchestrator;
        this.promptContextBuilder = promptContextBuilder;
        this.systemPrompt = systemPrompt;
        this.clock = clock;
    }

    @Override
    public String chat(String userId, String conversationId, String message) {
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
                            String modelPrompt = promptContextBuilder.build(
                                    systemPrompt,
                                    memoryContext,
                                    message);
                            ToolCallContext toolCallContext =
                                    new ToolCallContext(
                                            userId,
                                            conversationId,
                                            "CHAT",
                                            null,
                                            ToolCallEventSink.noop());
                            String answer = ModelCallPurposeContextHolder.callWithPurpose(
                                    ModelCallPurpose.CHAT_RESPONSE,
                                    () -> modelService.generate(
                                            systemPrompt,
                                            modelPrompt,
                                            toolCallContext));
                            memoryOrchestrator.recordTurn(
                                    userId,
                                    conversationId,
                                    message,
                                    answer);
                            return answer;
                        }));
    }
}
