package com.example.demoscope.domain.interview;

import com.example.demoscope.domain.interview.InterviewAiContracts.*;

public interface InterviewQuestionTurn {
    PreparedInterviewTurn<GeneratedQuestion> prepareMain(InterviewSnapshot snapshot, int number);
    PreparedInterviewTurn<AnswerEvaluation> prepareAnswer(InterviewSnapshot snapshot,
            InterviewQuestion parent, String answer, boolean mayPublishFollowUp);
}
