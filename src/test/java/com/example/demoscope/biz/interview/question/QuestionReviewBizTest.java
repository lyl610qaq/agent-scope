package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.*;
import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.*;
import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.evidence.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class QuestionReviewBizTest {
    private final QuestionReviewRequest request = new QuestionReviewRequest(snapshot(List.of()),
            InterviewQuestion.Type.MAIN, 1, null);
    private final GeneratedQuestion draft = new GeneratedQuestion("Explain a thread safe counter", List.of("JAVA"), List.of());

    private QuestionReviewBiz biz(QuestionReviewAgent agent) {
        var props = new QuestionReviewProperties();
        return new QuestionReviewBiz(props, new QuestionRuleValidator(props),
                new QuestionSimilarity(t -> new float[]{1,0}, props), agent,
                new QuestionReviewValidator(props, i -> "OFFICIAL_DOC".equals(i.metadata().get("authorityType"))));
    }
    private QuestionReviewBudget budget() { return new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime); }

    @Test void firstPassHasNoPublicationSideEffects() {
        var generated = new AtomicInteger();
        var result = biz((r,d,e,s,b) -> QuestionReviewValidatorTest.assessment(d.question(), "FOUNDATION", List.of(), List.of()))
                .approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) -> {
                    generated.incrementAndGet(); return draft;
                }, (r,d,b) -> { throw new AssertionError("no supplement"); }, budget());
        assertThat(result).isEqualTo(draft);
        assertThat(generated).hasValue(1);
    }
    @Test void patternFailureRevisesWithoutCallingReviewerForRejectedDraft() {
        var generated = new AtomicInteger();
        var reviews = new AtomicInteger();
        var result = biz((r,d,e,s,b) -> {
            reviews.incrementAndGet();
            return QuestionReviewValidatorTest.assessment(d.question(), "FOUNDATION", List.of(), List.of());
        }).approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) ->
                generated.incrementAndGet() == 1
                        ? new GeneratedQuestion("Explain {{placeholder}}", List.of("JAVA"), List.of()) : draft,
                (r,d,b) -> { throw new AssertionError(); }, budget());
        assertThat(result).isEqualTo(draft);
        assertThat(generated).hasValue(2);
        assertThat(reviews).hasValue(1);
    }
    @Test void neverExceedsThreeCandidatesOrRepeatsRejectedText() {
        var generated = new AtomicInteger();
        var reviews = new AtomicInteger();
        assertThatThrownBy(() -> biz((r,d,e,s,b) -> {
            reviews.incrementAndGet();
            var assessment = QuestionReviewValidatorTest.assessment(d.question(), "FOUNDATION", List.of(), List.of());
            return new QuestionReviewAssessment(QuestionReviewResult.decision(QuestionReviewResult.Verdict.REVISE,
                    QuestionReviewCode.QUALITY_MISMATCH), assessment.technicalDomain(), assessment.taskType(),
                    assessment.assessmentTargets(), assessment.questionQuote(), assessment.evidenceClass(),
                    List.of(), List.of(), false, false);
        }).approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) -> {
            generated.incrementAndGet(); return draft;
        }, (r,d,b) -> { throw new AssertionError(); }, budget())).isInstanceOf(QuestionReviewFailure.class);
        assertThat(generated).hasValue(3);
        assertThat(reviews).hasValue(1);
    }
    @Test void supplementsOnceAndRegeneratesWithNewSelectedIds() {
        var item = QuestionReviewValidatorTest.item("OFFICIAL_DOC", "Java 17 records are data carriers");
        var generated = new AtomicInteger(); var supplements = new AtomicInteger();
        var result = biz((r,d,e,s,b) -> e.selectedEvidence().isEmpty()
                ? QuestionReviewValidatorTest.assessment(d.question(), "SOURCE_REQUIRED", List.of("records"), List.of())
                : QuestionReviewValidatorTest.assessment(d.question(), "SOURCE_REQUIRED", List.of("records"),
                        List.of(new QuestionReviewAssessment.ClaimSupport("records", item.id(), item.rawContent(), "Java 17", true))))
                .approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) -> {
                    generated.incrementAndGet();
                    return new GeneratedQuestion("Explain Java 17 records", List.of("JAVA"),
                            e.stream().map(i -> i.id().toString()).toList());
                }, (r,d,b) -> { supplements.incrementAndGet(); return QuestionReviewValidatorTest.evidence(List.of(item)); }, budget());
        assertThat(result.evidenceIds()).containsExactly(item.id().toString());
        assertThat(generated).hasValue(2);
        assertThat(supplements).hasValue(1);
    }
    @Test void missingNewEvidenceStopsWithoutAnotherGeneration() {
        var generated = new AtomicInteger(); var supplements = new AtomicInteger();
        assertThatThrownBy(() -> biz((r,d,e,s,b) -> QuestionReviewValidatorTest.assessment(
                d.question(), "SOURCE_REQUIRED", List.of("records"), List.of()))
                .approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) -> {
                    generated.incrementAndGet(); return draft;
                }, (r,d,b) -> { supplements.incrementAndGet(); return QuestionReviewValidatorTest.evidence(List.of()); },
                        budget())).isInstanceOf(QuestionReviewFailure.class);
        assertThat(generated).hasValue(1); assertThat(supplements).hasValue(1);
    }
    @Test void lateGenerationIsDiscardedWithoutCallingReview() {
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(1), nanos::get);
        assertThatThrownBy(() -> biz((r,d,e,s,b) -> { throw new AssertionError("late review"); })
                .approve(request, QuestionReviewValidatorTest.evidence(List.of()), (f,e,b) -> {
                    nanos.set(1_000_000_000); return draft;
                }, (r,d,b) -> { throw new AssertionError(); }, budget))
                .isInstanceOf(QuestionReviewFailure.class);
    }
}
