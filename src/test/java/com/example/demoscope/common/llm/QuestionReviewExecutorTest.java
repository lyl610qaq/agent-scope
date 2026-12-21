package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.*;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.common.tool.*;
import com.example.demoscope.domain.interview.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class QuestionReviewExecutorTest {
    @Test void acceptsBackToBackCallsAsSoonAsThePreviousCallReturns() {
        try (var executor = new QuestionReviewExecutor(1)) {
            for (int i = 0; i < 1000; i++) {
                int expected = i;
                assertThat(executor.call(new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime),
                        () -> expected)).isEqualTo(i);
            }
        }
    }

    @Test void rejectsExcessWorkWhileTheOnlyWorkerIsBusy() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = new QuestionReviewExecutor(1)) {
            var first = CompletableFuture.supplyAsync(() -> executor.call(
                    new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime), () -> {
                        started.countDown();
                        try { release.await(); }
                        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                        return "first";
                    }));
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> executor.call(
                        new QuestionReviewBudget(Duration.ofSeconds(2), System::nanoTime), () -> "extra"))
                        .isInstanceOfSatisfying(QuestionReviewFailure.class,
                                failure -> assertThat(failure.code()).isEqualTo(QuestionReviewCode.UPSTREAM_UNAVAILABLE));
            } finally {
                release.countDown();
            }
            assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo("first");
        }
    }

    @Test void keepsTheSlotUntilAnInterruptedActionActuallyExits() throws Exception {
        var started = new CountDownLatch(1);
        var release = new Semaphore(0);
        try (var executor = new QuestionReviewExecutor(1)) {
            var caller = new FutureTask<>(() -> executor.call(
                    new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime), () -> {
                        started.countDown();
                        release.acquireUninterruptibly();
                        return "late";
                    }));
            var thread = new Thread(caller);
            thread.start();
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                thread.interrupt();
                assertThatThrownBy(() -> caller.get(3, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(QuestionReviewFailure.class);
                assertThatThrownBy(() -> executor.call(
                        new QuestionReviewBudget(Duration.ofSeconds(2), System::nanoTime), () -> "extra"))
                        .isInstanceOfSatisfying(QuestionReviewFailure.class,
                                failure -> assertThat(failure.code()).isEqualTo(QuestionReviewCode.UPSTREAM_UNAVAILABLE));
            } finally {
                release.release();
            }
        }
    }

    @Test void preservesRequestMetadataWithoutLeakingItToTheNextRequest() {
        try (var executor = new QuestionReviewExecutor(1)) {
            var metadata = com.example.demoscope.domain.request.RequestMetadata.create(java.time.Clock.systemUTC());
            var result = com.example.demoscope.common.request.RequestMetadataContextHolder.callWithContext(metadata,
                    () -> executor.call(new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime),
                            () -> com.example.demoscope.common.request.RequestMetadataContextHolder.current().orElseThrow()));
            assertThat(result).isEqualTo(metadata);
            assertThat(executor.call(new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime),
                    () -> com.example.demoscope.common.request.RequestMetadataContextHolder.current().isEmpty())).isTrue();
        }
    }
    @Test void propagatesAndRestoresContextsOnReusableWorker() {
        try (var executor = new QuestionReviewExecutor(1)) {
            var usage = new TokenUsageContext("u", null, "INTERVIEW", "i");
            var value = TokenUsageContextHolder.callWithContext(usage, () -> executor.call(
                    new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime),
                    () -> TokenUsageContextHolder.current().userId()));
            assertThat(value).isEqualTo("u");
            assertThat(executor.call(new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime),
                    () -> TokenUsageContextHolder.current().businessType())).isEqualTo("UNKNOWN");
        }
    }
    @Test void cancelsLateWorkAndRejectsNestedScheduling() throws Exception {
        var later = new AtomicInteger();
        var finished = new CountDownLatch(1);
        try (var executor = new QuestionReviewExecutor(1)) {
            var budget = new QuestionReviewBudget(Duration.ofMillis(100), System::nanoTime);
            assertThatThrownBy(() -> executor.call(budget, () -> {
                try { new CountDownLatch(1).await(); }
                catch (InterruptedException expected) { Thread.currentThread().interrupt(); }
                try { QuestionReviewBudgetContext.check(); later.incrementAndGet(); }
                finally { finished.countDown(); }
                return "late";
            })).isInstanceOf(QuestionReviewFailure.class);
            assertThat(finished.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(later).hasValue(0);
            var another = new QuestionReviewBudget(Duration.ofSeconds(3), System::nanoTime);
            assertThatThrownBy(() -> executor.call(another,
                    () -> executor.call(another, () -> "nested"))).isInstanceOf(QuestionReviewFailure.class);
        }
    }
}
