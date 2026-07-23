package com.example.demoscope.controller.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.service.chat.StreamingAgentChatService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class ChatWebSocketHandlerToolCallTest {

    private static final UUID TOOL_CALL_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendsToolCallEventsFromChatEventSink() throws Exception {
        StreamingAgentChatService chatService = mock(StreamingAgentChatService.class);
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(3, Consumer.class);
            ToolCallEventSink eventSink = invocation.getArgument(4, ToolCallEventSink.class);
            eventSink.started(TOOL_CALL_ID, "componentEvidence", "Searching evidence");
            eventSink.finished(TOOL_CALL_ID, "componentEvidence", ToolCallStatus.SUCCESS, 3);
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
                new AnonymousCurrentUserProvider("user-42"),
                objectMapper,
                Clock.systemUTC());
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
                "{\"type\":\"tool_call_started\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"componentEvidence\",\"message\":\"Searching evidence\"}",
                "{\"type\":\"tool_call_finished\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"componentEvidence\",\"status\":\"SUCCESS\",\"evidenceCount\":3}",
                "{\"type\":\"delta\",\"content\":\"answer\"}",
                "{\"type\":\"done\"}"), sentPayloads);
        verify(chatService).chat(
                eq("user-42"),
                eq("conversation-a"),
                eq("question"),
                any(),
                any(ToolCallEventSink.class));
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
