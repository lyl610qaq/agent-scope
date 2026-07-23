package com.example.demoscope.service.interview;

import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(
        name = "agentscope.interview.enabled",
        havingValue = "true")
public class InterviewStreamingFacade {

    private final InterviewService interviewService;
    private final InterviewStreamTextRenderer textRenderer;

    public InterviewStreamingFacade(
            InterviewService interviewService,
            InterviewStreamTextRenderer textRenderer) {
        this.interviewService = interviewService;
        this.textRenderer = textRenderer;
    }

    public StreamedInterviewResult create(
            String userId,
            InterviewSession.Direction direction,
            InterviewSession.Difficulty difficulty) {
        return create(userId, direction, difficulty, ToolCallEventSink.noop());
    }

    public StreamedInterviewResult create(
            String userId,
            InterviewSession.Direction direction,
            InterviewSession.Difficulty difficulty,
            ToolCallEventSink eventSink) {
        return withToolCallContext(
                userId,
                null,
                eventSink,
                () -> result(interviewService.createOrResume(
                        userId,
                        direction,
                        difficulty)));
    }

    public StreamedInterviewResult current(String userId) {
        return current(userId, ToolCallEventSink.noop());
    }

    public StreamedInterviewResult current(
            String userId,
            ToolCallEventSink eventSink) {
        return withToolCallContext(
                userId,
                null,
                eventSink,
                () -> result(interviewService.current(userId)));
    }

    public StreamedInterviewResult get(String userId, UUID interviewId) {
        return get(userId, interviewId, ToolCallEventSink.noop());
    }

    public StreamedInterviewResult get(
            String userId,
            UUID interviewId,
            ToolCallEventSink eventSink) {
        return withToolCallContext(
                userId,
                interviewId,
                eventSink,
                () -> result(interviewService.get(userId, interviewId)));
    }

    public StreamedInterviewResult answer(
            String userId,
            UUID interviewId,
            UUID questionId,
            String answer) {
        return answer(
                userId,
                interviewId,
                questionId,
                answer,
                ToolCallEventSink.noop());
    }

    public StreamedInterviewResult answer(
            String userId,
            UUID interviewId,
            UUID questionId,
            String answer,
            ToolCallEventSink eventSink) {
        return withToolCallContext(
                userId,
                interviewId,
                eventSink,
                () -> result(interviewService.answer(
                        userId,
                        interviewId,
                        questionId,
                        answer)));
    }

    public StreamedInterviewResult finish(String userId, UUID interviewId) {
        return finish(userId, interviewId, ToolCallEventSink.noop());
    }

    public StreamedInterviewResult finish(
            String userId,
            UUID interviewId,
            ToolCallEventSink eventSink) {
        return withToolCallContext(
                userId,
                interviewId,
                eventSink,
                () -> result(interviewService.finish(userId, interviewId)));
    }

    private StreamedInterviewResult result(InterviewSnapshot snapshot) {
        return new StreamedInterviewResult(textRenderer.render(snapshot), snapshot);
    }

    private <T> T withToolCallContext(
            String userId,
            UUID interviewId,
            ToolCallEventSink eventSink,
            Supplier<T> operation) {
        ToolCallEventSink safeEventSink = eventSink == null
                ? ToolCallEventSink.noop()
                : eventSink;
        ToolCallContext context = new ToolCallContext(
                userId,
                null,
                "INTERVIEW",
                interviewId == null ? null : interviewId.toString(),
                safeEventSink);
        AtomicReference<T> result = new AtomicReference<>();
        ToolCallContextHolder.runWithContext(
                context,
                () -> result.set(operation.get()));
        return result.get();
    }
}
