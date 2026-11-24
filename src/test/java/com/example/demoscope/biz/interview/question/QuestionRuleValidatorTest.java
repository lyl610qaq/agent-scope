package com.example.demoscope.biz.interview.question;

import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.question;
import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.snapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.QuestionReviewRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuestionRuleValidatorTest {
    private final QuestionReviewProperties properties = new QuestionReviewProperties();

    @Test
    void rejectsNullDraftOutOfRangeTextAndUnknownOrMissingTags() {
        var rules = new QuestionRuleValidator(properties);
        assertThat(rules.check(request(), null, List.of())).containsExactly(QuestionReviewCode.INVALID_SHAPE);
        for (String text : List.of("Short", "x".repeat(2001))) {
            assertThat(rules.check(request(), draft(text), List.of()))
                    .containsExactly(QuestionReviewCode.INVALID_SHAPE);
        }
        assertThat(rules.check(request(), new GeneratedQuestion("Explain Java collections",
                List.of("UNTRUSTED"), List.of()), List.of())).containsExactly(QuestionReviewCode.TAG_NOT_ALLOWED);
        assertThat(rules.check(request(), new GeneratedQuestion("Explain Java collections",
                List.of(), List.of()), List.of())).containsExactly(QuestionReviewCode.TAG_NOT_ALLOWED);
    }

    @Test
    void blocksTemplateResidueAndExplicitAnswerSections() {
        var rules = new QuestionRuleValidator(properties);
        for (String text : List.of("Explain {{component}} in Java", "Explain ${version} behavior",
                "Explain HashMap\nAnswer: resize doubles its capacity",
                "Explain JVM\n\u53c2\u8003\u7b54\u6848\uff1a memory layout")) {
            assertThat(rules.check(request(), draft(text), List.of())).as(text)
                    .contains(QuestionReviewCode.PATTERN_MATCH);
        }
    }

    @Test
    void comparesNormalizedHistoryAndRejectedDraftsWithoutDroppingCodeOrNegation() {
        var parent = question("Explain Java\r\nHashMap resizing");
        var request = new QuestionReviewRequest(snapshot(List.of(parent)), InterviewQuestion.Type.MAIN, 2, null);
        var rules = new QuestionRuleValidator(properties);
        assertThat(rules.check(request, draft("  Explain Java\nHashMap resizing  "), List.of()))
                .containsExactly(QuestionReviewCode.EXACT_DUPLICATE);
        assertThat(rules.check(request(), draft("Explain JVM collections"), List.of("Explain JVM collections")))
                .containsExactly(QuestionReviewCode.EXACT_DUPLICATE);
        for (String other : List.of("Explain Java\nHashMap resizing?", "Explain Java\nHashMap Resizing",
                "Explain Java 17 HashMap resizing", "Explain why Java HashMap does not resize",
                "Explain Java\nHashMap resizing when n < 8")) {
            assertThat(rules.check(request, draft(other), List.of())).as(other).isEmpty();
        }
    }

    @Test
    void rejectsAnExactCopyOfTheParentButDoesNotHardRejectRelatedFollowUps() {
        var parent = question("Explain HashMap resizing");
        var request = new QuestionReviewRequest(snapshot(List.of(parent)), InterviewQuestion.Type.FOLLOW_UP, 1, parent);
        var rules = new QuestionRuleValidator(properties);
        assertThat(rules.check(request, draft(parent.text()), List.of()))
                .containsExactly(QuestionReviewCode.EXACT_DUPLICATE);
        assertThat(rules.check(request, draft("Analyze HashMap resizing under concurrent writes"), List.of())).isEmpty();
    }

    @Test
    void doesNotTreatKeywordsOrQuestionMarksAsTechnicalApproval() {
        var rules = new QuestionRuleValidator(properties);
        assertThat(rules.check(request(), draft("Do you like Spring"), List.of())).isEmpty();
        assertThat(rules.check(request(), draft("Implement a thread-safe counter using long n = 0;"), List.of())).isEmpty();
        assertThat(rules.check(request(), draft("Explain how an answer cache works"), List.of())).isEmpty();
    }

    @Test
    void measuresCodePointsAndFreezesTheValidatedDeploymentPolicy() {
        properties.setMinLength(8);
        properties.setMaxLength(8);
        var rules = new QuestionRuleValidator(properties);
        properties.setMaxLength(100);
        properties.setAllowedTags(List.of("OTHER"));
        assertThat(rules.check(request(), draft("\uD83D\uDE00".repeat(8)), List.of())).isEmpty();
        assertThat(rules.check(request(), draft("\uD83D\uDE00".repeat(9)), List.of()))
                .containsExactly(QuestionReviewCode.INVALID_SHAPE);
    }

    @Test
    void returnsImmutableFailuresAndRejectsInvalidTrustedInputs() {
        var rules = new QuestionRuleValidator(properties);
        var failures = rules.check(request(), null, List.of());
        assertThatThrownBy(() -> failures.add(QuestionReviewCode.REJECTED))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> rules.check(null, draft("Explain Java collections"), List.of()))
                .isInstanceOf(NullPointerException.class);
        properties.setMaxLength(0);
        assertThatThrownBy(() -> new QuestionRuleValidator(properties))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsOversizedComparisonsBeforeNormalizationAndHashing() {
        var rules = new QuestionRuleValidator(properties);
        assertThatThrownBy(() -> rules.check(request(), draft("Explain Java collections"),
                List.of("x".repeat(2001)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.check(request(), draft("Explain Java collections"),
                java.util.Collections.nCopies(4, "A previously rejected question")))
                .isInstanceOf(IllegalArgumentException.class);
        var old = question("x".repeat(2001));
        var request = new QuestionReviewRequest(snapshot(List.of(old)), InterviewQuestion.Type.MAIN, 2, null);
        assertThatThrownBy(() -> rules.check(request, draft("Explain Java collections"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static QuestionReviewRequest request() {
        return new QuestionReviewRequest(snapshot(List.of()), InterviewQuestion.Type.MAIN, 1, null);
    }

    private static GeneratedQuestion draft(String text) {
        return new GeneratedQuestion(text, List.of("JAVA"), List.of());
    }
}
