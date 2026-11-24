package com.example.demoscope.domain.interview;

import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.question;
import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.snapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuestionReviewRequestTest {
    @Test
    void acceptsMainAndTheActualCurrentParent() {
        var main = new QuestionReviewRequest(snapshot(List.of()), InterviewQuestion.Type.MAIN, 1, null);
        var parent = question("Explain HashMap resizing");
        var followUp = new QuestionReviewRequest(snapshot(List.of(parent)),
                InterviewQuestion.Type.FOLLOW_UP, 1, parent);
        assertThat(main.parent()).isNull();
        assertThat(followUp.parent()).isEqualTo(parent);
    }

    @Test
    void rejectsMissingContextAndInvalidQuestionNumbers() {
        assertThatThrownBy(() -> new QuestionReviewRequest(null, InterviewQuestion.Type.MAIN, 1, null))
                .isInstanceOf(NullPointerException.class);
        for (int number : new int[] {0, 6}) {
            assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of()),
                    InterviewQuestion.Type.MAIN, number, null)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of()), null, 1, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsForeignMissingForgedAndMismatchedParents() {
        var parent = question("Explain HashMap resizing");
        var state = snapshot(List.of(parent));
        var foreign = InterviewQuestion.main(UUID.randomUUID(), UUID.randomUUID(), 1,
                parent.text(), List.of("JAVA"), List.of(), Instant.EPOCH);
        var forged = InterviewQuestion.main(parent.id(), parent.interviewId(), 1,
                "Modified parent question", parent.skillTags(), List.of(), Instant.EPOCH);
        for (var invalid : List.of(foreign, forged, question("An absent parent question"))) {
            assertThatThrownBy(() -> new QuestionReviewRequest(state,
                    InterviewQuestion.Type.FOLLOW_UP, 1, invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new QuestionReviewRequest(state,
                InterviewQuestion.Type.FOLLOW_UP, 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuestionReviewRequest(state,
                InterviewQuestion.Type.FOLLOW_UP, 2, parent)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuestionReviewRequest(state,
                InterviewQuestion.Type.MAIN, 2, parent)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsStaleParentAndExhaustedFollowUpDepth() {
        var first = question("First main question");
        var current = question("Current main question");
        assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of(first, current)),
                InterviewQuestion.Type.FOLLOW_UP, 1, first)).isInstanceOf(IllegalArgumentException.class);
        var finalFollowUp = InterviewQuestion.followUp(UUID.randomUUID(), first.interviewId(), 1, 2,
                first.id(), "A second follow up question", List.of("JAVA"), List.of(), Instant.EPOCH);
        assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of(first, finalFollowUp)),
                InterviewQuestion.Type.FOLLOW_UP, 1, finalFollowUp)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsCrossSessionAndDuplicateHistoryEntries() {
        var parent = question("Explain HashMap resizing");
        var foreign = InterviewQuestion.main(UUID.randomUUID(), UUID.randomUUID(), 1,
                "Another session question", List.of("JAVA"), List.of(), Instant.EPOCH);
        assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of(foreign)),
                InterviewQuestion.Type.MAIN, 2, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuestionReviewRequest(snapshot(List.of(parent, parent)),
                InterviewQuestion.Type.MAIN, 2, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
