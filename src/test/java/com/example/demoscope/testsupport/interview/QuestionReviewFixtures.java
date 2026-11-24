package com.example.demoscope.testsupport.interview;

import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class QuestionReviewFixtures {
    public static final UUID SESSION_ID = UUID.fromString("00000000-0000-0000-0000-000000000701");

    private QuestionReviewFixtures() {}

    public static InterviewQuestion question(String text) {
        return InterviewQuestion.main(UUID.randomUUID(), SESSION_ID, 1,
                text, List.of("JAVA"), List.of(), Instant.EPOCH);
    }

    public static InterviewSnapshot snapshot(List<InterviewQuestion> questions) {
        var session = new InterviewSession(SESSION_ID, "review-user",
                InterviewSession.Direction.JAVA_BACKEND, InterviewSession.Difficulty.MIDDLE,
                questions.isEmpty() ? InterviewSession.Status.QUESTION_GENERATION_PENDING
                        : InterviewSession.Status.IN_PROGRESS,
                questions.isEmpty() ? 0 : 1,
                questions.isEmpty() ? null : questions.get(questions.size() - 1).id(),
                0, 0, Instant.EPOCH, Instant.EPOCH, null);
        return new InterviewSnapshot(session, questions, List.of(), null);
    }
}
