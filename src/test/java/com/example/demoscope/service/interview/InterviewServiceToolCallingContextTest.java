package com.example.demoscope.service.interview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallContextHolder;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.interview.InterviewAiContracts;
import com.example.demoscope.domain.interview.InterviewAnswerEvaluator;
import com.example.demoscope.domain.interview.InterviewQuestionGenerator;
import com.example.demoscope.domain.interview.InterviewReportGenerator;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.testsupport.interview.MutableInterviewRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class InterviewServiceToolCallingContextTest {

    private static final String USER_ID = "user-42";
    private static final Instant NOW = Instant.parse("2026-06-16T00:00:00Z");
    private static final UUID INTERVIEW_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000101");
    private static final UUID QUESTION_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000102");

    @Test
    void generationRunsWithInterviewToolContextAndRestoresHolder() {
        MutableInterviewRepository repository = new MutableInterviewRepository();
        InterviewQuestionGenerator generator = mock(InterviewQuestionGenerator.class);
        AtomicReference<ToolCallContext> seen = new AtomicReference<>();
        when(generator.generate(any(), eq(1))).thenAnswer(invocation -> {
            seen.set(ToolCallContextHolder.current());
            return new InterviewAiContracts.GeneratedQuestion(
                    "Explain HashMap",
                    List.of("JAVA"),
                    List.of());
        });
        InterviewService service = com.example.demoscope.testsupport.interview.QuestionTurnFixtures.service(
                repository,
                generator,
                mock(InterviewAnswerEvaluator.class),
                mock(InterviewReportGenerator.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new SequenceUuidSupplier(INTERVIEW_ID, QUESTION_ID),
                5,
                2);
        ToolCallEventSink sink = new TestSink();

        ToolCallContextHolder.runWithContext(
                new ToolCallContext(USER_ID, null, "INTERVIEW", null, sink),
                () -> service.createOrResume(
                        USER_ID,
                        InterviewSession.Direction.JAVA_BACKEND,
                        InterviewSession.Difficulty.MIDDLE));

        assertEquals("INTERVIEW", seen.get().businessType());
        assertEquals(USER_ID, seen.get().userId());
        assertEquals(INTERVIEW_ID.toString(), seen.get().businessId());
        assertSame(sink, seen.get().eventSink());
        assertEquals("UNKNOWN", ToolCallContextHolder.current().businessType());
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

    private static final class SequenceUuidSupplier implements Supplier<UUID> {

        private final List<UUID> values;
        private int index;

        private SequenceUuidSupplier(UUID... values) {
            this.values = List.of(values);
        }

        @Override
        public UUID get() {
            return values.get(index++);
        }
    }
}
