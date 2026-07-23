package com.example.demoscope.controller.chat;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.controller.stream.StreamMessage;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.service.chat.StreamingAgentChatService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final StreamingAgentChatService chatService;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ChatWebSocketHandler(
            StreamingAgentChatService chatService,
            CurrentUserProvider currentUserProvider,
            ObjectMapper objectMapper,
            Clock clock) {
        this.chatService = chatService;
        this.currentUserProvider = currentUserProvider;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        try {
            RequestMetadataContextHolder.runWithContext(
                    RequestMetadata.create(clock),
                    () -> handleWithinContext(session, message));
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private void handleWithinContext(
            WebSocketSession session,
            TextMessage message) {
        try {
            ChatStreamRequest request = objectMapper.readValue(message.getPayload(), ChatStreamRequest.class);
            validate(request);
            String userId = currentUserProvider.requireUserId(request.token());

            sendUnchecked(session, StreamMessage.start("chat"));
            ToolCallEventSink eventSink = toolCallEventSink(session);
            chatService.chat(userId, request.conversationId(), request.message(),
                    delta -> sendUnchecked(session, StreamMessage.delta(delta)),
                    eventSink);
            sendUnchecked(session, StreamMessage.done());
        } catch (UnauthenticatedUserException ex) {
            sendUnchecked(session, StreamMessage.error("UNAUTHORIZED", ex.getMessage()));
        } catch (AuthenticationServiceUnavailableException ex) {
            sendUnchecked(session, StreamMessage.error("SERVICE_UNAVAILABLE", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            sendUnchecked(session, StreamMessage.error(ex.getMessage()));
        } catch (JsonProcessingException ex) {
            sendUnchecked(session, StreamMessage.error("invalid websocket payload"));
        } catch (UncheckedIOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            sendUnchecked(session, StreamMessage.error(
                    ex.getMessage() == null ? "stream failed" : ex.getMessage()));
        }
    }

    private void validate(ChatStreamRequest request) {
        if (request == null || !StringUtils.hasText(request.conversationId())) {
            throw new IllegalArgumentException("conversationId must not be blank");
        }
        if (!StringUtils.hasText(request.message())) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }

    private ToolCallEventSink toolCallEventSink(WebSocketSession session) {
        return new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                sendUnchecked(session, StreamMessage.toolCallStarted(toolName, message));
            }

            @Override
            public void finished(String toolName, ToolCallStatus status, int evidenceCount) {
                sendUnchecked(session, StreamMessage.toolCallFinished(toolName, status.name(), evidenceCount));
            }

            @Override
            public void started(UUID toolCallId, String toolName, String message) {
                sendUnchecked(session, StreamMessage.toolCallStarted(toolCallId, toolName, message));
            }

            @Override
            public void finished(
                    UUID toolCallId,
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
                sendUnchecked(session, StreamMessage.toolCallFinished(
                        toolCallId,
                        toolName,
                        status.name(),
                        evidenceCount));
            }
        };
    }

    private void sendUnchecked(WebSocketSession session, StreamMessage message) {
        try {
            send(session, message);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void send(WebSocketSession session, StreamMessage message) throws IOException {
        session.sendMessage(new TextMessage(objectMapper.writeValueAsString(message)));
    }

    private record ChatStreamRequest(String token, String conversationId, String message) {
    }
}
