package com.example.demoscope.domain.interview;

import com.example.demoscope.constant.interview.QuestionReviewCode;

public final class QuestionReviewFailure extends RuntimeException {
    private final QuestionReviewCode code;
    public QuestionReviewFailure(QuestionReviewCode code) {
        super("Question review failed: " + code.name());
        this.code = code;
    }
    public QuestionReviewCode code() { return code; }
}
