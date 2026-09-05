package com.example.demoscope.controller.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.service.chat.StreamingAgentChatService;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSessionStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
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
    void streamsChatDeltasWithLocalTokenUserId() throws Exception {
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
                localProvider(token -> "user-42"),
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
    void sendsToolEventsBeforeEachNativeChatDelta() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(4, ToolCallEventSink.class);
            eventSink.started(
                    "search_component_evidence",
                    "正在调用 search_component_evidence");
            eventSink.finished(
                    "search_component_evidence",
                    ToolCallStatus.SUCCESS,
                    2);
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(3, Consumer.class);
            onDelta.accept("Spring ");
            onDelta.accept("Boot");
            return "Spring Boot";
        }).when(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                localProvider(token -> "user-42"),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(
                List.of(
                        "start",
                        "tool_call_started",
                        "tool_call_finished",
                        "delta",
                        "delta",
                        "done"),
                types(sentPayloads));
        assertEquals(
                "Spring ",
                objectMapper.readTree(sentPayloads.get(3)).path("content").asText());
        assertEquals(
                "Boot",
                objectMapper.readTree(sentPayloads.get(4)).path("content").asText());
    }

    @Test
    void sendsEvidenceAnalysisEventsBeforeNativeChatDeltas() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        UUID batchId = UUID.fromString("00000000-0000-0000-0000-000000000101");
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(4, ToolCallEventSink.class);
            eventSink.started(batchId, 2, 1, 2);
            eventSink.completed(batchId, 1, 0, 5);
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(3, Consumer.class);
            onDelta.accept("分析");
            onDelta.accept("完成");
            return "分析完成";
        }).when(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                localProvider(token -> "user-42"),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(
                List.of(
                        "start",
                        "evidence_analysis_started",
                        "evidence_analysis_completed",
                        "delta",
                        "delta",
                        "done"),
                types(sentPayloads));
        JsonNode completed = objectMapper.readTree(sentPayloads.get(2));
        assertEquals(2, completed.path("round").asInt());
        assertEquals(1, completed.path("selectedCount").asInt());
    }

    @Test
    void suppressesEvidenceEventsWhenConfiguredOff() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        UUID batchId = UUID.fromString("00000000-0000-0000-0000-000000000103");
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(4, ToolCallEventSink.class);
            eventSink.started(batchId, 0, 1, 1);
            eventSink.completed(batchId, 1, 0, 3);
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(3, Consumer.class);
            onDelta.accept("answer");
            return "answer";
        }).when(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                localProvider(token -> "user-42"),
                objectMapper,
                clock,
                false);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "conversationId": "conversation-a",
                  "message": "question"
                }
                """));

        assertEquals(
                List.of("start", "delta", "done"),
                types(sentPayloads));
    }

    @Test
    void sendsErrorWhenTokenIsMissing() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                chatService,
                localProvider(token -> null),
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
                localProvider(token -> {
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

    private LocalCurrentUserProvider localProvider(
            Function<String, String> resolver) {
        SessionTokenService tokenService = mock(SessionTokenService.class);
        UserSessionStore sessionStore = mock(UserSessionStore.class);
        when(tokenService.digest(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(sessionStore.findUserIdAndRefresh(
                anyString(), any(Duration.class)))
                .thenAnswer(invocation -> Optional.ofNullable(
                        resolver.apply(invocation.getArgument(0))));
        return new LocalCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                tokenService,
                sessionStore,
                Duration.ofDays(7));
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

    private List<String> types(List<String> sentPayloads) {
        return sentPayloads.stream()
                .map(payload -> {
                    try {
                        return objectMapper.readTree(payload).path("type").asText();
                    }
                    catch (Exception exception) {
                        throw new AssertionError(exception);
                    }
                })
                .toList();
    }
}
