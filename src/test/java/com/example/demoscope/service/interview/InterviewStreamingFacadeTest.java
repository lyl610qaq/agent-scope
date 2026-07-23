package com.example.demoscope.service.interview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InterviewStreamingFacadeTest {

    private static final String USER_ID = "user-42";
    private static final UUID INTERVIEW_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000101");
    private static final Instant NOW = Instant.parse("2026-06-16T00:00:00Z");

    @Test
    void createWithEventSinkMakesSinkAvailableToService() {
        InterviewService service = mock(InterviewService.class);
        InterviewStreamTextRenderer renderer = mock(InterviewStreamTextRenderer.class);
        InterviewSnapshot snapshot = snapshot();
        AtomicReference<ToolCallContext> seen = new AtomicReference<>();
        when(service.createOrResume(
                USER_ID,
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE))
                .thenAnswer(invocation -> {
                    seen.set(ToolCallContextHolder.current());
                    return snapshot;
                });
        when(renderer.render(snapshot)).thenReturn("stream text");
        InterviewStreamingFacade facade =
                new InterviewStreamingFacade(service, renderer);
        ToolCallEventSink sink = new TestSink();

        StreamedInterviewResult result = facade.create(
                USER_ID,
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                sink);

        assertEquals("stream text", result.text());
        assertEquals(USER_ID, seen.get().userId());
        assertEquals("INTERVIEW", seen.get().businessType());
        assertEquals(null, seen.get().businessId());
        assertSame(sink, seen.get().eventSink());
        assertEquals("UNKNOWN", ToolCallContextHolder.current().businessType());
    }

    private InterviewSnapshot snapshot() {
        InterviewSession session = new InterviewSession(
                INTERVIEW_ID,
                USER_ID,
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                InterviewSession.Status.QUESTION_GENERATION_PENDING,
                0,
                null,
                0,
                0,
                NOW,
                NOW,
                null);
        return new InterviewSnapshot(session, List.of(), List.of(), null);
    }

    private static final class TestSink implements ToolCallEventSink {

        @Override
        public void started(String toolName, String message) {
        }

        @Override
        public void finished(
                String toolName,
                ToolCallStatus status,
                int evidenceCount) {
        }
    }
}
