package com.example.demoscope.service.interview;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.*;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.testsupport.interview.MutableInterviewRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class InterviewReviewedPublicationTest {
    private final MutableInterviewRepository repository = new MutableInterviewRepository();
    private final InterviewQuestionTurn turn = mock(InterviewQuestionTurn.class);
    private final InterviewService service = new InterviewService(repository, turn,
            mock(InterviewReportGenerator.class), Clock.systemUTC(), UUID::randomUUID, 5, 2);
    private final AtomicInteger remembered = new AtomicInteger();

    private InterviewSnapshot create() {
        when(turn.prepareMain(any(), eq(1))).thenAnswer(invocation -> new PreparedInterviewTurn<>(
                new GeneratedQuestion("Explain HashMap resizing", List.of("JAVA"), List.of()),
                List.of(), List.of("JAVA"), Optional.of(new QuestionReviewBudget(Duration.ofSeconds(30), System::nanoTime)),
                snapshot -> {
                    assertThat(snapshot.currentQuestion()).isPresent();
                    assertThat(com.example.demoscope.common.llm.TokenUsageContextHolder.current().userId())
                            .isEqualTo("review-user");
                    assertThat(com.example.demoscope.common.llm.TokenUsageContextHolder.current().businessId())
                            .isEqualTo(snapshot.session().id().toString());
                    remembered.incrementAndGet();
                }));
        return service.createOrResume("review-user", InterviewSession.Direction.JAVA_BACKEND, InterviewSession.Difficulty.MIDDLE);
    }
    @Test void mainFailureNeverCreatesAQuestionOrMemory() {
        when(turn.prepareMain(any(), anyInt())).thenThrow(new QuestionReviewFailure(QuestionReviewCode.NOT_TECHNICAL));
        assertThatThrownBy(() -> service.createOrResume("review-user", InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE)).isInstanceOf(InterviewServiceException.class);
        assertThat(service.current("review-user").questions()).isEmpty();
        assertThat(remembered).hasValue(0);
    }
    @Test void writesMemoryOnlyAfterMainCommit() {
        var snapshot = create();
        assertThat(snapshot.questions()).hasSize(1);
        assertThat(remembered).hasValue(1);
    }
    @Test void followUpFailureLeavesOriginalWaitingQuestionAndAnswerUnchanged() {
        var snapshot = create(); var parent = snapshot.currentQuestion().orElseThrow();
        when(turn.prepareAnswer(any(), any(), anyString(), eq(true)))
                .thenThrow(new QuestionReviewFailure(QuestionReviewCode.REJECTED));
        assertThatThrownBy(() -> service.answer("review-user", snapshot.session().id(), parent.id(), "candidate answer"))
                .isInstanceOf(InterviewServiceException.class);
        var unchanged = service.current("review-user");
        assertThat(unchanged.answers()).isEmpty();
        assertThat(unchanged.currentQuestion().orElseThrow().status()).isEqualTo(InterviewQuestion.Status.WAITING_FOR_ANSWER);
        assertThat(remembered).hasValue(1);
    }
    @Test void approvedFollowUpUsesItsOwnReferencesAndCommitsBeforeMemory() {
        var snapshot = create(); var parent = snapshot.currentQuestion().orElseThrow();
        when(turn.prepareAnswer(any(), any(), anyString(), eq(true))).thenReturn(new PreparedInterviewTurn<>(
                new AnswerEvaluation("technical evaluation", List.of("UNLISTED"), InterviewAnswer.Decision.FOLLOW_UP,
                        "Analyze concurrent HashMap writes", "deepen understanding"),
                List.of("approved-follow-up-reference"), List.of("JAVA"),
                Optional.of(new QuestionReviewBudget(Duration.ofSeconds(30), System::nanoTime)),
                latest -> { assertThat(latest.answers()).hasSize(1); remembered.incrementAndGet(); }));
        var result = service.answer("review-user", snapshot.session().id(), parent.id(), "candidate answer");
        assertThat(result.currentQuestion().orElseThrow().evidenceIds()).containsExactly("approved-follow-up-reference");
        assertThat(result.currentQuestion().orElseThrow().skillTags()).containsExactly("JAVA");
        assertThat(remembered).hasValue(2);
    }
    @Test void expiredPreparedResultNeverCommits() {
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(1), nanos::get);
        when(turn.prepareMain(any(), anyInt())).thenAnswer(invocation -> {
            nanos.set(1_000_000_000);
            return new PreparedInterviewTurn<>(new GeneratedQuestion("Explain HashMap resizing", List.of("JAVA"), List.of()),
                    List.of(), List.of("JAVA"), Optional.of(budget), s -> remembered.incrementAndGet());
        });
        assertThatThrownBy(() -> service.createOrResume("review-user", InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE)).isInstanceOf(InterviewServiceException.class);
        assertThat(service.current("review-user").questions()).isEmpty();
        assertThat(remembered).hasValue(0);
    }
}
