package com.example.demoscope.biz.interview.question;

import com.example.demoscope.domain.interview.QuestionReviewResult;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record QuestionReviewAssessment(
        QuestionReviewResult result, String technicalDomain, TaskType taskType,
        List<String> assessmentTargets, String questionQuote, EvidenceClass evidenceClass,
        List<String> claimsRequiringEvidence, List<ClaimSupport> supports,
        boolean semanticDuplicate, boolean qualityPassed) {
    public enum TaskType { EXPLAIN, ANALYZE, COMPARE, DESIGN, DIAGNOSE, IMPLEMENT, VERIFY }
    public enum EvidenceClass { FOUNDATION, SOURCE_REQUIRED, UNCERTAIN }
    public record ClaimSupport(String claim, UUID evidenceId, String sourceQuote,
            String applicability, boolean supportsClaim) {
        public ClaimSupport {
            text(claim); Objects.requireNonNull(evidenceId);
            text(sourceQuote); text(applicability);
        }
    }
    public QuestionReviewAssessment {
        Objects.requireNonNull(result); Objects.requireNonNull(taskType);
        Objects.requireNonNull(evidenceClass); text(technicalDomain); text(questionQuote);
        assessmentTargets = List.copyOf(assessmentTargets);
        claimsRequiringEvidence = List.copyOf(claimsRequiringEvidence);
        supports = List.copyOf(supports);
        if (assessmentTargets.size() > 20 || claimsRequiringEvidence.size() > 30 || supports.size() > 60)
            throw new IllegalArgumentException("review exceeds limits");
        assessmentTargets.forEach(QuestionReviewAssessment::text);
        claimsRequiringEvidence.forEach(QuestionReviewAssessment::text);
    }
    private static void text(String value) {
        if (value == null || value.isBlank() || value.length() > 6000)
            throw new IllegalArgumentException("review text must be bounded and non-blank");
    }
}
