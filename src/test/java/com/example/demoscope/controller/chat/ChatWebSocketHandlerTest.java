package com.example.demoscope.controller.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.RuoyiCurrentUserProvider;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.service.chat.StreamingAgentChatService;
import com.example.demoscope.domain.request.RequestMetadata;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class ChatWebSocketHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(
            Instant.parse("2026-07-21T02:00:00Z"),
            ZoneOffset.UTC);

    @Test
    void streamsChatDeltasWithRuoyiTokenUserId() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        AtomicReference<RequestMetadata> metadata = new AtomicReference<>();
        doAnswer(invocation -> {
            metadata.set(RequestMetadataContextHolder.current().orElseThrow());
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(3, Consumer.class);
            onDelta.accept("hello");
            onDelta.accept(" world");
            return "hello world";
        }).when(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                ruoyiProvider(token -> "user-42"),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();
        WebSocketSession session = sessionSendingTo(sentPayloads);

        handler.handleTextMessage(session, new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(List.of(
                "{\"type\":\"start\",\"action\":\"chat\"}",
                "{\"type\":\"delta\",\"content\":\"hello\"}",
                "{\"type\":\"delta\",\"content\":\" world\"}",
                "{\"type\":\"done\"}"), sentPayloads);
        verify(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        assertEquals(clock.instant(), metadata.get().requestAt());
    }

    @Test
    void sendsErrorWhenTokenIsMissing() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                ruoyiProvider(token -> null),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();
        WebSocketSession session = sessionSendingTo(sentPayloads);

        handler.handleTextMessage(session, new TextMessage("""
                {
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"invalid authentication token\",\"status\":\"UNAUTHORIZED\"}"),
                sentPayloads);
        verify(chatService, never()).chat(any(), any(), any(), any(), any());
    }

    @Test
    void streamsAsAnonymousWhenAuthenticationIsDisabled() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                new AnonymousCurrentUserProvider("anonymous"),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        verify(chatService).chat(
                eq("anonymous"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        assertEquals("{\"type\":\"start\",\"action\":\"chat\"}", sentPayloads.get(0));
        assertEquals("{\"type\":\"done\"}", sentPayloads.get(1));
    }

    @Test
    void sendsServiceUnavailableWhenAuthenticationBackendFails() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                ruoyiProvider(token -> {
                    throw new IllegalStateException("redis down");
                }),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "valid-token",
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"authentication service unavailable\",\"status\":\"SERVICE_UNAVAILABLE\"}"),
                sentPayloads);
        verify(chatService, never()).chat(any(), any(), any(), any(), any());
    }

    private RuoyiCurrentUserProvider ruoyiProvider(
            com.example.demoscope.common.ruoyi.SaTokenFacade facade) {
        return new RuoyiCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                facade);
    }

    private WebSocketSession sessionSendingTo(List<String> sentPayloads) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0, TextMessage.class);
            sentPayloads.add(message.getPayload());
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        return session;
    }
}
