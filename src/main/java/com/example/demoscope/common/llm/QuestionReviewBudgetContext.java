package com.example.demoscope.common.llm;

import com.example.demoscope.domain.interview.QuestionReviewBudget;
import java.time.Duration;
import java.util.function.Supplier;
import java.util.*;
import com.example.demoscope.domain.evidence.*;

public final class QuestionReviewBudgetContext {
    private static final ThreadLocal<QuestionReviewBudget> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<List<EvidenceAnalysisResult>> EVIDENCE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> DRAFT = new ThreadLocal<>();
    private QuestionReviewBudgetContext() {}
    public static void check() {
        var budget = CURRENT.get();
        if (budget != null) budget.requireOpen();
    }
    public static Duration timeout(Duration maximum) {
        var budget = CURRENT.get();
        if (budget == null) return maximum;
        var remaining = budget.remaining();
        return remaining.compareTo(maximum) < 0 ? remaining : maximum;
    }
    public static <T> T call(QuestionReviewBudget budget, Supplier<T> action) {
        var previous = CURRENT.get();
        var previousEvidence = EVIDENCE.get();
        CURRENT.set(budget);
        if (previous != budget) EVIDENCE.set(new ArrayList<>());
        try { budget.requireOpen(); T result = action.get(); budget.requireOpen(); return result; }
        finally {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
            if (previousEvidence == null) EVIDENCE.remove(); else EVIDENCE.set(previousEvidence);
        }
    }
    public static boolean drafting() { return CURRENT.get() != null && Boolean.TRUE.equals(DRAFT.get()); }
    public static <T> T draft(Supplier<T> action) {
        var previous = DRAFT.get(); DRAFT.set(true);
        try { check(); return action.get(); }
        finally { if (previous == null) DRAFT.remove(); else DRAFT.set(previous); }
    }
    public static void recordEvidence(EvidenceAnalysisResult result) {
        if (CURRENT.get() == null) return;
        check();
        var items = EVIDENCE.get();
        if (items.size() >= 16) throw new com.example.demoscope.domain.interview.QuestionReviewFailure(
                com.example.demoscope.constant.interview.QuestionReviewCode.INVALID_REVIEW);
        items.add(Objects.requireNonNull(result));
    }
    public static EvidenceAnalysisResult augment(EvidenceAnalysisResult initial) {
        if (CURRENT.get() == null || EVIDENCE.get().isEmpty()) return initial;
        check();
        var decisions = new LinkedHashMap<UUID,EvidenceDecision>();
        var conflicts = new ArrayList<>(initial.conflicts());
        initial.decisions().forEach(d -> decisions.put(d.evidence().id(), d));
        for (var batch : EVIDENCE.get()) {
            for (var decision : batch.decisions()) {
                var old = decisions.get(decision.evidence().id());
                if (old != null && !old.evidence().equals(decision.evidence()))
                    throw new com.example.demoscope.domain.interview.QuestionReviewFailure(
                            com.example.demoscope.constant.interview.QuestionReviewCode.INVALID_REFERENCE);
                decisions.put(decision.evidence().id(), decision);
            }
            conflicts.addAll(batch.conflicts());
        }
        if (decisions.size() > 100) throw new com.example.demoscope.domain.interview.QuestionReviewFailure(
                com.example.demoscope.constant.interview.QuestionReviewCode.INVALID_REVIEW);
        return new EvidenceAnalysisResult(initial.batchId(), initial.status(), initial.summary(), initial.keyFacts(),
                conflicts, initial.gaps(), List.copyOf(decisions.values()), initial.modelName(), initial.durationMs(),
                initial.failureCode(), initial.errorMessage());
    }
}
