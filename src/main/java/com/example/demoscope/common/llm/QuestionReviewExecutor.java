package com.example.demoscope.common.llm;

import com.example.demoscope.common.tool.*;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.*;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class QuestionReviewExecutor implements AutoCloseable {
    private static final ThreadLocal<Boolean> WORKER = new ThreadLocal<>();
    private final ThreadPoolExecutor executor;
    private final Semaphore slots;
    private final Set<QuestionReviewBudget> active = ConcurrentHashMap.newKeySet();

    public QuestionReviewExecutor(int concurrency) {
        if (concurrency < 1 || concurrency > 32) throw new IllegalArgumentException("invalid concurrency");
        var sequence = new AtomicInteger();
        // A completed Future can wake its caller before the worker polls for its next task.
        // Buffer that handoff, but never admit more reviews than there are workers.
        slots = new Semaphore(concurrency);
        executor = new ThreadPoolExecutor(concurrency, concurrency, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(concurrency), task -> {
                    var thread = new Thread(task, "question-review-" + sequence.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    public <T> T call(QuestionReviewBudget budget, Supplier<T> action) {
        budget.requireOpen();
        if (Boolean.TRUE.equals(WORKER.get()))
            throw new QuestionReviewFailure(QuestionReviewCode.UPSTREAM_UNAVAILABLE);
        var usage = TokenUsageContextHolder.current();
        var metadata = com.example.demoscope.common.request.RequestMetadataContextHolder.current();
        var purpose = ModelCallPurposeContextHolder.current();
        var original = ToolCallContextHolder.current();
        var context = new ToolCallContext(original.userId(), original.conversationId(), original.businessType(),
                original.businessId(), original.toolCallId(), safeEvents(original.eventSink(), budget));
        if (!slots.tryAcquire()) {
            budget.cancel();
            throw new QuestionReviewFailure(QuestionReviewCode.UPSTREAM_UNAVAILABLE);
        }
        var claimed = new AtomicBoolean();
        active.add(budget);
        Future<T> future = null;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true))
                    throw new QuestionReviewFailure(QuestionReviewCode.BUDGET_EXHAUSTED);
                WORKER.set(true);
                try {
                    budget.requireOpen();
                    return TokenUsageContextHolder.callWithContext(usage, () ->
                            ModelCallPurposeContextHolder.callWithPurpose(purpose, () -> {
                                var result = new AtomicReference<T>();
                                Supplier<T> work = () -> {
                                    ToolCallContextHolder.runWithContext(context, () ->
                                            result.set(QuestionReviewBudgetContext.call(budget, action)));
                                    return result.get();
                                };
                                if (metadata.isPresent()) return com.example.demoscope.common.request.RequestMetadataContextHolder
                                        .callWithContext(metadata.get(), work);
                                return work.get();
                            }));
                } finally {
                    WORKER.remove();
                    slots.release();
                }
            });
            T value = future.get(budget.remaining().toNanos(), TimeUnit.NANOSECONDS);
            budget.requireOpen();
            return value;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            budget.cancel();
            throw new QuestionReviewFailure(QuestionReviewCode.BUDGET_EXHAUSTED);
        } catch (TimeoutException | CancellationException ex) {
            budget.cancel();
            throw new QuestionReviewFailure(QuestionReviewCode.BUDGET_EXHAUSTED);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof QuestionReviewFailure failure) throw failure;
            throw new QuestionReviewFailure(QuestionReviewCode.UPSTREAM_UNAVAILABLE);
        } catch (RejectedExecutionException ex) {
            budget.cancel();
            throw new QuestionReviewFailure(QuestionReviewCode.UPSTREAM_UNAVAILABLE);
        } finally {
            if (future != null && !future.isDone()) { budget.cancel(); future.cancel(true); }
            // Rejection or cancellation before start leaves the permit with the caller.
            if (claimed.compareAndSet(false, true)) slots.release();
            active.remove(budget);
        }
    }

    private static ToolCallEventSink safeEvents(ToolCallEventSink target, QuestionReviewBudget budget) {
        return new ToolCallEventSink() {
            private void emit(Runnable event) {
                try { budget.requireOpen(); } catch (QuestionReviewFailure ignored) { return; }
                event.run();
            }
            private String name(String tool) {
                return Set.of("search_component_evidence", "query_rag_knowledge", "query_database")
                        .contains(tool == null ? "" : tool) ? tool : "tool";
            }
            public void started(String tool, String message) {
                emit(() -> target.started(name(tool), "Tool processing"));
            }
            public void finished(String tool, ToolCallStatus status, int count) {
                emit(() -> target.finished(name(tool), status, count));
            }
            public void started(UUID id, String tool, String message) {
                emit(() -> target.started(id, name(tool), "Tool processing"));
            }
            public void finished(UUID id, String tool, ToolCallStatus status, int count) {
                emit(() -> target.finished(id, name(tool), status, count));
            }
            public void started(UUID batch, int round, int sources, int items) {
                emit(() -> target.started(batch, round, sources, items));
            }
            public void completed(UUID batch, int selected, int conflicts, long duration) {
                emit(() -> target.completed(batch, selected, conflicts, duration));
            }
            public void degraded(UUID batch, EvidenceAnalysisFailureCode reason, int selected, long duration) {
                emit(() -> target.degraded(batch, reason, selected, duration));
            }
        };
    }
    public void close() {
        active.forEach(QuestionReviewBudget::cancel);
        for (Runnable pending : executor.shutdownNow()) {
            if (pending instanceof Future<?> future) future.cancel(false);
        }
    }
}
