package com.example.demoscope.biz.interview.question;

import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;

@FunctionalInterface
public interface QuestionReviewAgent {
    QuestionReviewAssessment review(QuestionReviewRequest request, GeneratedQuestion draft,
            EvidenceAnalysisResult evidence, QuestionSimilarity.Result comparisons, QuestionReviewBudget budget);
}
