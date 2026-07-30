package com.example.demoscope.controller.interview;

import com.example.demoscope.biz.interview.InterviewUserProvider;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.controller.stream.StreamMessage;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.domain.interview.InterviewServiceException;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.service.interview.InterviewStreamingFacade;
import com.example.demoscope.service.interview.StreamedInterviewResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
@ConditionalOnProperty(
        name = "agentscope.interview.enabled",
        havingValue = "true")
public class InterviewWebSocketHandler extends TextWebSocketHandler {

    private static final int TEXT_CHUNK_SIZE = 32;
    private final InterviewStreamingFacade interviewStreamingFacade;
    private final InterviewUserProvider interviewUserProvider;
    private final InterviewResponseMapper responseMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public InterviewWebSocketHandler(
            InterviewStreamingFacade interviewStreamingFacade,
            InterviewUserProvider interviewUserProvider,
            InterviewResponseMapper responseMapper,
            ObjectMapper objectMapper,
            Clock clock) {
        this.interviewStreamingFacade = interviewStreamingFacade;
        this.interviewUserProvider = interviewUserProvider;
        this.responseMapper = responseMapper;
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
            InterviewStreamRequest request = objectMapper.readValue(
                    message.getPayload(),
                    InterviewStreamRequest.class);
            String action = action(request);
            String userId = interviewUserProvider.requireUserId(
                    request.token(),
                    request.anonymousSessionId());
            validateActionRequest(action, request);

            sendUnchecked(session, StreamMessage.start(action));
            StreamedInterviewResult result = invoke(action, userId, request, toolCallEventSink(session));
            sendText(session, result.text());
            sendUnchecked(session, StreamMessage.snapshot(
                    responseMapper.toResponse(result.snapshot())));
            sendUnchecked(session, StreamMessage.done());
        } catch (UnauthenticatedUserException ex) {
            sendUnchecked(session, StreamMessage.error(
                    "UNAUTHORIZED", ex.getMessage()));
        } catch (AuthenticationServiceUnavailableException ex) {
            sendUnchecked(session, StreamMessage.error(
                    "SERVICE_UNAVAILABLE", ex.getMessage()));
        } catch (IllegalArgumentException | InterviewServiceException ex) {
            sendUnchecked(session, StreamMessage.error(ex.getMessage()));
        } catch (JsonProcessingException ex) {
            sendUnchecked(session, StreamMessage.error(
                    "invalid websocket payload"));
        } catch (UncheckedIOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            sendUnchecked(session, StreamMessage.error(
                    ex.getMessage() == null
                            ? "stream failed"
                            : ex.getMessage()));
        }
    }

    private String action(InterviewStreamRequest request) {
        if (request == null || !StringUtils.hasText(request.action())) {
            throw new IllegalArgumentException("action must not be blank");
        }
        return request.action().trim().toLowerCase(Locale.ROOT);
    }

    private void validateActionRequest(
            String action,
            InterviewStreamRequest request) {
        switch (action) {
            case "create" -> {
                if (request.direction() == null || request.difficulty() == null) {
                    throw new IllegalArgumentException("unsupported interview configuration");
                }
            }
            case "current" -> {
            }
            case "get" -> requireInterviewId(request.interviewId());
            case "answer" -> {
                requireInterviewId(request.interviewId());
                requireQuestionId(request.questionId());
                requireAnswer(request.answer());
            }
            case "finish" -> requireInterviewId(request.interviewId());
            default -> throw new IllegalArgumentException("unsupported interview action");
        }
    }

    private StreamedInterviewResult invoke(
            String action,
            String userId,
            InterviewStreamRequest request,
            ToolCallEventSink eventSink) {
        return switch (action) {
            case "create" -> {
                if (request.direction() == null || request.difficulty() == null) {
                    throw new IllegalArgumentException("unsupported interview configuration");
                }
                yield interviewStreamingFacade.create(userId, request.direction(), request.difficulty(), eventSink);
            }
            case "current" -> interviewStreamingFacade.current(userId, eventSink);
            case "get" -> interviewStreamingFacade.get(userId, requireInterviewId(request.interviewId()), eventSink);
            case "answer" -> interviewStreamingFacade.answer(
                    userId,
                    requireInterviewId(request.interviewId()),
                    requireQuestionId(request.questionId()),
                    requireAnswer(request.answer()),
                    eventSink);
            case "finish" -> interviewStreamingFacade.finish(userId, requireInterviewId(request.interviewId()), eventSink);
            default -> throw new IllegalArgumentException("unsupported interview action");
        };
    }

    private UUID requireInterviewId(UUID interviewId) {
        if (interviewId == null) {
            throw new IllegalArgumentException("interviewId must not be blank");
        }
        return interviewId;
    }

    private UUID requireQuestionId(UUID questionId) {
        if (questionId == null) {
            throw new IllegalArgumentException("questionId must not be blank");
        }
        return questionId;
    }

    private String requireAnswer(String answer) {
        if (!StringUtils.hasText(answer)) {
            throw new IllegalArgumentException("answer must not be blank");
        }
        return answer;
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

    private void sendText(WebSocketSession session, String text) {
        if (!StringUtils.hasText(text)) {
            return;
        }
        for (int start = 0; start < text.length(); start += TEXT_CHUNK_SIZE) {
            int end = Math.min(start + TEXT_CHUNK_SIZE, text.length());
            sendUnchecked(session, StreamMessage.delta(text.substring(start, end)));
        }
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

    private record InterviewStreamRequest(
            String token,
            String anonymousSessionId,
            String action,
            UUID interviewId,
            UUID questionId,
            String answer,
            InterviewSession.Direction direction,
            InterviewSession.Difficulty difficulty) {
    }
}
