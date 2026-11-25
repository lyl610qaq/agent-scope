package com.example.demoscope.domain.interview;

import static org.assertj.core.api.Assertions.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class QuestionReviewBudgetTest {
    @Test void countsDownAndNeverResetsOrAcceptsLateResults() {
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(2), nanos::get);
        nanos.set(1_000_000_000);
        assertThat(budget.remaining()).isEqualTo(Duration.ofSeconds(1));
        nanos.set(2_000_000_000);
        assertThatThrownBy(budget::requireOpen).isInstanceOf(QuestionReviewFailure.class);
    }
    @Test void cancellationAndInvalidTimeoutsFailClosed() {
        var budget = new QuestionReviewBudget(Duration.ofSeconds(2), System::nanoTime);
        budget.cancel();
        assertThatThrownBy(budget::requireOpen).isInstanceOf(QuestionReviewFailure.class);
        assertThatThrownBy(() -> new QuestionReviewBudget(Duration.ZERO, System::nanoTime))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
