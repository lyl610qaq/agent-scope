package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.*;
import com.example.demoscope.common.tool.*;
import com.example.demoscope.domain.interview.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class QuestionReviewExecutorTest {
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
