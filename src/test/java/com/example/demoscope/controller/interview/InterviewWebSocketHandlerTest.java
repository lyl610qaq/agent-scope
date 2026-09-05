package com.example.demoscope.controller.interview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.interview.DefaultInterviewUserProvider;
import com.example.demoscope.biz.interview.InterviewUserProvider;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.interview.InterviewStreamingFacade;
import com.example.demoscope.service.interview.StreamedInterviewResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.Duration;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class InterviewWebSocketHandlerTest {

    private static final UUID INTERVIEW_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID QUESTION_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Instant NOW = Instant.parse("2026-06-25T00:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private RequestMetadata lastMetadata;

    @Test
    void streamsCreateActionTextAndSnapshotWithLocalTokenUserId() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        whenCreateReturns(facade, new StreamedInterviewResult(
                "第一题：请介绍 JVM 内存模型。",
                activeSnapshot()));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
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
        assertEquals("{\"type\":\"delta\",\"content\":\"第一题：请介绍 JVM 内存模型。\"}", sentPayloads.get(1));
        JsonNode snapshot = objectMapper.readTree(sentPayloads.get(2));
        assertEquals("snapshot", snapshot.path("type").asText());
        assertEquals(INTERVIEW_ID.toString(), snapshot.path("data").path("interviewId").asText());
        assertEquals("MAIN_QUESTION", snapshot.path("data").path("nextAction").asText());
        assertEquals("第一题：请介绍 JVM 内存模型。", snapshot.path("data").path("question").path("text").asText());
        assertEquals("{\"type\":\"done\"}", sentPayloads.get(3));
        assertEquals(clock.instant(), lastMetadata.requestAt());
        verify(facade).create(
                eq("user-42"),
                eq(InterviewSession.Direction.JAVA_BACKEND),
                eq(InterviewSession.Difficulty.MIDDLE),
                any(ToolCallEventSink.class));
    }

    @Test
    void keepsToolEventsAndRenderedTextOutsideTheModelJsonBoundary() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(3, ToolCallEventSink.class);
            eventSink.started(
                    "search_component_evidence",
                    "正在调用 search_component_evidence");
            eventSink.finished(
                    "search_component_evidence",
                    ToolCallStatus.SUCCESS,
                    2);
            return new StreamedInterviewResult(
                    "下一题：Spring Boot",
                    activeSnapshot());
        }).when(facade).create(
                eq("user-42"),
                any(),
                any(),
                any(ToolCallEventSink.class));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "create",
                  "direction": "JAVA_BACKEND",
                  "difficulty": "MIDDLE"
                }
                """));

        assertEquals(
                List.of(
                        "start",
                        "tool_call_started",
                        "tool_call_finished",
                        "delta",
                        "snapshot",
                        "done"),
                types(sentPayloads));
        for (String payload : sentPayloads) {
            JsonNode message = objectMapper.readTree(payload);
            if ("delta".equals(message.path("type").asText())) {
                String content = message.path("content").asText();
                assertFalse(content.contains("decision"));
                assertFalse(content.contains("followUpQuestion"));
                assertFalse(content.contains("```"));
            }
        }
    }

    @Test
    void sendsDegradedEvidenceAnalysisBeforeRenderedInterviewText() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        UUID batchId = UUID.fromString("00000000-0000-0000-0000-000000000102");
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(3, ToolCallEventSink.class);
            eventSink.started(batchId, 3, 2, 4);
            eventSink.degraded(
                    batchId,
                    EvidenceAnalysisFailureCode.OLLAMA_UNAVAILABLE,
                    2,
                    8);
            return new StreamedInterviewResult(
                    "下一题：Spring Boot",
                    activeSnapshot());
        }).when(facade).create(
                eq("user-42"),
                any(),
                any(),
                any(ToolCallEventSink.class));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "create",
                  "direction": "JAVA_BACKEND",
                  "difficulty": "MIDDLE"
                }
                """));

        assertEquals(
                List.of(
                        "start",
                        "evidence_analysis_started",
                        "evidence_analysis_degraded",
                        "delta",
                        "snapshot",
                        "done"),
                types(sentPayloads));
        JsonNode degraded = objectMapper.readTree(sentPayloads.get(2));
        assertEquals(3, degraded.path("round").asInt());
        assertEquals("OLLAMA_UNAVAILABLE", degraded.path("reason").asText());
    }

    @Test
    void suppressesEvidenceEventsWhenConfiguredOff() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        UUID batchId = UUID.fromString("00000000-0000-0000-0000-000000000104");
        doAnswer(invocation -> {
            ToolCallEventSink eventSink =
                    invocation.getArgument(3, ToolCallEventSink.class);
            eventSink.started(batchId, 0, 1, 1);
            eventSink.completed(batchId, 1, 0, 3);
            return new StreamedInterviewResult(
                    "下一题：Spring Boot",
                    activeSnapshot());
        }).when(facade).create(
                eq("user-42"),
                any(),
                any(),
                any(ToolCallEventSink.class));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock,
                false);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "create",
                  "direction": "JAVA_BACKEND",
                  "difficulty": "MIDDLE"
                }
                """));

        assertEquals(
                List.of("start", "delta", "snapshot", "done"),
                types(sentPayloads));
    }

    @Test
    void sendsOnlyErrorWhenCreateConfigurationIsMissing() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();
        WebSocketSession session = sessionSendingTo(sentPayloads);

        handler.handleTextMessage(session, new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "create"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"unsupported interview configuration\"}"),
                sentPayloads);
        verifyNoInteractions(facade);
    }

    @Test
    void sendsOnlyErrorWhenActionIsUnsupported() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> "user-42"),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();
        WebSocketSession session = sessionSendingTo(sentPayloads);

        handler.handleTextMessage(session, new TextMessage("""
                {
                  "token": "Bearer valid-token",
                  "action": "unknown"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"unsupported interview action\"}"),
                sentPayloads);
        verifyNoInteractions(facade);
    }

    @Test
    void streamsAsAnonymousWhenAuthenticationIsDisabled() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        whenCreateReturns(facade, "anonymous:browser-session-1", new StreamedInterviewResult("question", activeSnapshot()));
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                anonymousInterviewProvider(),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "anonymousSessionId": "browser-session-1",
                  "action": "create",
                  "direction": "JAVA_BACKEND",
                  "difficulty": "MIDDLE"
                }
                """));

        verify(facade).create(
                eq("anonymous:browser-session-1"),
                eq(InterviewSession.Direction.JAVA_BACKEND),
                eq(InterviewSession.Difficulty.MIDDLE),
                any(ToolCallEventSink.class));
        assertEquals("{\"type\":\"start\",\"action\":\"create\"}", sentPayloads.get(0));
    }

    @Test
    void sendsUnauthorizedWhenTokenIsInvalid() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> null),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "Bearer invalid",
                  "action": "current"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"invalid authentication token\",\"status\":\"UNAUTHORIZED\"}"),
                sentPayloads);
        verifyNoInteractions(facade);
    }

    @Test
    void sendsServiceUnavailableWhenAuthenticationBackendFails() throws Exception {
        InterviewStreamingFacade facade = mock(InterviewStreamingFacade.class);
        InterviewWebSocketHandler handler = new InterviewWebSocketHandler(
                facade,
                interviewProvider(token -> {
                    throw new IllegalStateException("redis down");
                }),
                new InterviewResponseMapper(),
                objectMapper,
                clock);
        List<String> sentPayloads = new ArrayList<>();

        handler.handleTextMessage(sessionSendingTo(sentPayloads), new TextMessage("""
                {
                  "token": "valid-token",
                  "action": "current"
                }
                """));

        assertEquals(
                List.of("{\"type\":\"error\",\"message\":\"authentication service unavailable\",\"status\":\"SERVICE_UNAVAILABLE\"}"),
                sentPayloads);
        verifyNoInteractions(facade);
    }

    private InterviewUserProvider interviewProvider(
            Function<String, String> resolver) {
        SessionTokenService tokenService = mock(SessionTokenService.class);
        UserSessionStore sessionStore = mock(UserSessionStore.class);
        when(tokenService.digest(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(sessionStore.findUserIdAndRefresh(
                anyString(), any(Duration.class)))
                .thenAnswer(invocation -> Optional.ofNullable(
                        resolver.apply(invocation.getArgument(0))));
        return new DefaultInterviewUserProvider(
                new LocalCurrentUserProvider(
                        new BearerTokenExtractor("Authorization"),
                        tokenService,
                        sessionStore,
                        Duration.ofDays(7)),
                "anonymous",
                true);
    }

    private InterviewUserProvider anonymousInterviewProvider() {
        return new DefaultInterviewUserProvider(
                mock(CurrentUserProvider.class),
                "anonymous",
                false);
    }

    private void whenCreateReturns(
            InterviewStreamingFacade facade,
            StreamedInterviewResult result) {
        whenCreateReturns(facade, "user-42", result);
    }

    private void whenCreateReturns(
            InterviewStreamingFacade facade,
            String userId,
            StreamedInterviewResult result) {
        doAnswer(invocation -> {
            lastMetadata = RequestMetadataContextHolder.current()
                    .orElseThrow();
            return result;
        })
                .when(facade)
                .create(eq(userId), any(), any(), any(ToolCallEventSink.class));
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
                "第一题：请介绍 JVM 内存模型。",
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
