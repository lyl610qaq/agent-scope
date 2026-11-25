package com.example.demoscope.testsupport.interview;

import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.*;
import com.example.demoscope.service.interview.InterviewService;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Isolates service unit tests from model review. Never used by production wiring. */
public final class QuestionTurnFixtures {
    private QuestionTurnFixtures() {}
    public static InterviewService service(InterviewRepository repository, InterviewQuestionGenerator generator,
            InterviewAnswerEvaluator evaluator, InterviewReportGenerator reports, Clock clock,
            Supplier<UUID> ids, int mainLimit, int followUpLimit) {
        return new InterviewService(repository, new InterviewQuestionTurn() {
            public PreparedInterviewTurn<GeneratedQuestion> prepareMain(InterviewSnapshot snapshot, int number) {
                var value = generator.generate(snapshot, number);
                return new PreparedInterviewTurn<>(value, value.evidenceIds(), value.skillTags(), budget(), s -> {});
            }
            public PreparedInterviewTurn<AnswerEvaluation> prepareAnswer(InterviewSnapshot snapshot,
                    InterviewQuestion question, String answer, boolean mayPublishFollowUp) {
                var value = evaluator.evaluate(snapshot, question, answer);
                return new PreparedInterviewTurn<>(value, question.evidenceIds(), value.abilityTags(), budget(), s -> {});
            }
            private Optional<QuestionReviewBudget> budget() {
                return Optional.of(new QuestionReviewBudget(Duration.ofSeconds(30), System::nanoTime));
            }
        }, reports, clock, ids, mainLimit, followUpLimit);
    }
}
