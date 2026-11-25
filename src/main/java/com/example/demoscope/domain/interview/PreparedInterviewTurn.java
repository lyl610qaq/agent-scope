package com.example.demoscope.domain.interview;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

public record PreparedInterviewTurn<T>(T value, List<String> evidenceIds, List<String> questionTags,
        Optional<QuestionReviewBudget> publicationBudget, Consumer<InterviewSnapshot> afterCommit) {
    public PreparedInterviewTurn {
        Objects.requireNonNull(value); evidenceIds = List.copyOf(evidenceIds);
        questionTags = List.copyOf(questionTags);
        Objects.requireNonNull(publicationBudget); Objects.requireNonNull(afterCommit);
    }
}
