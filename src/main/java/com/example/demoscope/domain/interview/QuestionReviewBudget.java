package com.example.demoscope.domain.interview;

import com.example.demoscope.constant.interview.QuestionReviewCode;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

public final class QuestionReviewBudget {
    private final LongSupplier clock;
    private final long start;
    private final long timeout;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    public QuestionReviewBudget(Duration timeout, LongSupplier clock) {
        Objects.requireNonNull(timeout, "timeout");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(10)) > 0)
            throw new IllegalArgumentException("timeout must be positive and at most 10 minutes");
        this.timeout = timeout.toNanos();
        this.start = clock.getAsLong();
    }
    public Duration remaining() {
        long elapsed = clock.getAsLong() - start;
        if (cancelled.get() || elapsed < 0 || elapsed >= timeout)
            throw new QuestionReviewFailure(QuestionReviewCode.BUDGET_EXHAUSTED);
        return Duration.ofNanos(timeout - elapsed);
    }
    public void requireOpen() { remaining(); }
    public void cancel() { cancelled.set(true); }
}
