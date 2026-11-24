package com.example.demoscope.domain.interview;

import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;

public record QuestionReviewRequest(
        InterviewSnapshot snapshot, InterviewQuestion.Type type,
        int mainQuestionNumber, InterviewQuestion parent) {

    public QuestionReviewRequest {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(type, "type");
        if (mainQuestionNumber < 1 || mainQuestionNumber > 5) {
            throw new IllegalArgumentException("mainQuestionNumber must be between 1 and 5");
        }
        var ids = new HashSet<UUID>();
        if (snapshot.questions().size() > 15 || snapshot.questions().stream().anyMatch(question ->
                !question.interviewId().equals(snapshot.session().id()) || !ids.add(question.id()))) {
            throw new IllegalArgumentException("history must be bounded and belong to this interview");
        }
        if (type == InterviewQuestion.Type.MAIN) {
            if (parent != null) {
                throw new IllegalArgumentException("main question must not have a parent");
            }
        } else if (parent == null
                || !snapshot.questions().contains(parent)
                || !parent.interviewId().equals(snapshot.session().id())
                || parent.mainQuestionNumber() != mainQuestionNumber
                || !parent.id().equals(snapshot.session().currentQuestionId())
                || snapshot.session().status() != InterviewSession.Status.IN_PROGRESS
                || parent.status() != InterviewQuestion.Status.WAITING_FOR_ANSWER
                || parent.followUpNumber() >= 2) {
            throw new IllegalArgumentException("follow-up requires the actual eligible current parent");
        }
    }
}
