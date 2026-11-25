package com.example.demoscope.domain.interview;

import com.example.demoscope.constant.interview.QuestionReviewCode;
import java.util.List;
import java.util.Objects;

public record QuestionReviewResult(Verdict verdict, List<QuestionReviewCode> codes, String revisionInstructions) {
    public enum Verdict { PASS, REVISE, INSUFFICIENT_EVIDENCE, REJECT }
    public QuestionReviewResult {
        Objects.requireNonNull(verdict);
        codes = List.copyOf(codes);
        Objects.requireNonNull(revisionInstructions);
        if (codes.size() > 16 || revisionInstructions.length() > 2000
                || (verdict == Verdict.PASS && !codes.isEmpty())
                || (verdict != Verdict.PASS && codes.isEmpty()))
            throw new IllegalArgumentException("inconsistent review result");
    }
    public static QuestionReviewResult decision(Verdict verdict, QuestionReviewCode code) {
        return new QuestionReviewResult(verdict, List.of(code), code.name());
    }
}
