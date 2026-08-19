package com.example.demoscope.controller.interview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.interview.DefaultInterviewUserProvider;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.service.interview.InterviewStreamingFacade;
import com.example.demoscope.service.interview.StreamedInterviewResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class InterviewWebSocketHandlerToolCallTest {

    private static final UUID INTERVIEW_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID QUESTION_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID TOOL_CALL_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");
    private static final Instant NOW = Instant.parse("2026-06-25T00:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendsToolCallEventsBetweenStartAndInterviewResultMessages() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        StreamedInterviewResult result = new StreamedInterviewResult("Question text", activeSnapshot());
        doAnswer(invocation -> {
            ToolCallEventSink eventSink = invocation.getArgument(3, ToolCallEventSink.class);
            eventSink.started(TOOL_CALL_ID, "databaseQuery", "Querying profile");
            eventSink.finished(TOOL_CALL_ID, "databaseQuery", ToolCallStatus.SUCCESS, 2);
            return result;
        }).when(facade).create(
                eq("user-42"),
                eq(InterviewSession.Direction.JAVA_BACKEND),
                eq(InterviewSession.Difficulty.MIDDLE),
                any(ToolCallEventSink.class));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                new DefaultInterviewUserProvider(
                        new AnonymousCurrentUserProvider("user-42"),
                        "anonymous",
                        true),
                new InterviewResponseMapper(),
                objectMapper,
                Clock.systemUTC());
        List<String> sentPayloads = new ArrayList<>();
        WebSocketSession session = sessionSendingTo(sentPayloads);

        handler.handleTextMessage(session, new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "create",
                  "direction": "JAVA_BACKEND",
                  "difficulty": "MIDDLE"
                }
                """));

        assertEquals("{\"type\":\"start\",\"action\":\"create\"}", sentPayloads.get(0));
        assertEquals(
                "{\"type\":\"tool_call_started\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"databaseQuery\",\"message\":\"Querying profile\"}",
                sentPayloads.get(1));
        assertEquals(
                "{\"type\":\"tool_call_finished\",\"toolCallId\":\"00000000-0000-0000-0000-000000000123\","
                        + "\"toolName\":\"databaseQuery\",\"status\":\"SUCCESS\",\"evidenceCount\":2}",
                sentPayloads.get(2));
        assertEquals("{\"type\":\"delta\",\"content\":\"Question text\"}", sentPayloads.get(3));
        JsonNode snapshot = objectMapper.readTree(sentPayloads.get(4));
        assertEquals("snapshot", snapshot.path("type").asText());
        assertEquals(INTERVIEW_ID.toString(), snapshot.path("data").path("interviewId").asText());
        assertEquals("{\"type\":\"done\"}", sentPayloads.get(5));
        verify(facade).create(
                eq("user-42"),
                eq(InterviewSession.Direction.JAVA_BACKEND),
                eq(InterviewSession.Difficulty.MIDDLE),
                any(ToolCallEventSink.class));
    }

    private InterviewSnapshot activeSnapshot() {
        InterviewSession session = new InterviewSession(
                INTERVIEW_ID,
                "user-42",
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                InterviewSession.Status.IN_PROGRESS,
                1,
                QUESTION_ID,
                0,
                1,
                NOW,
                NOW,
                null);
        InterviewQuestion question = InterviewQuestion.main(
                QUESTION_ID,
                INTERVIEW_ID,
                1,
                "Question text",
                List.of("jvm"),
                List.of(),
                NOW);
        return new InterviewSnapshot(session, List.of(question), List.of(), null);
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
