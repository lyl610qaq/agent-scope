package com.example.demoscope.biz.interview.question;

import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.evidence.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.interview.QuestionReviewResult.Verdict;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class QuestionReviewBiz {
    @FunctionalInterface public interface DraftGenerator {
        GeneratedQuestion generate(QuestionReviewResult feedback, List<EvidenceItem> evidence, QuestionReviewBudget budget);
    }
    @FunctionalInterface public interface EvidenceSupplement {
        EvidenceAnalysisResult retrieve(QuestionReviewRequest request, GeneratedQuestion draft, QuestionReviewBudget budget);
    }
    private static final Logger log = LoggerFactory.getLogger(QuestionReviewBiz.class);
    private final int attempts;
    private final String ruleVersion;
    private final QuestionRuleValidator rules;
    private final QuestionSimilarity similarity;
    private final QuestionReviewAgent agent;
    private final QuestionReviewValidator validator;
    public QuestionReviewBiz(QuestionReviewProperties properties, QuestionRuleValidator rules,
            QuestionSimilarity similarity, QuestionReviewAgent agent, QuestionReviewValidator validator) {
        properties.validate();
        attempts = properties.getMaxAttempts(); ruleVersion = properties.getRuleVersion();
        this.rules = Objects.requireNonNull(rules); this.similarity = Objects.requireNonNull(similarity);
        this.agent = Objects.requireNonNull(agent); this.validator = Objects.requireNonNull(validator);
    }

    public GeneratedQuestion approve(QuestionReviewRequest request, EvidenceAnalysisResult initial,
            DraftGenerator generator, EvidenceSupplement supplement, QuestionReviewBudget budget) {
        List<String> rejected = new ArrayList<>();
        Map<String,float[]> cache = new HashMap<>();
        EvidenceAnalysisResult evidence = Objects.requireNonNull(initial);
        QuestionReviewResult feedback = null;
        boolean supplemented = false;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            budget.requireOpen();
            GeneratedQuestion draft = generator.generate(feedback, evidence.selectedEvidence(), budget);
            budget.requireOpen();
            var failures = rules.check(request, draft, rejected);
            QuestionReviewResult result;
            if (!failures.isEmpty()) {
                result = new QuestionReviewResult(Verdict.REVISE, failures, failures.toString());
            } else {
                var comparisons = similarity.compare(draft.question(),
                        request.snapshot().questions().stream().map(InterviewQuestion::text).toList(), rejected, cache);
                budget.requireOpen();
                var assessment = agent.review(request, draft, evidence, comparisons, budget);
                budget.requireOpen();
                if (assessment == null) throw new QuestionReviewFailure(QuestionReviewCode.INVALID_REVIEW);
                result = validator.validate(request, draft, assessment, evidence);
                log.info("event=QUESTION_COMPARISON sessionId={} degraded={}",
                        request.snapshot().session().id(), comparisons.degraded());
            }
            budget.requireOpen();
            log.info("event=QUESTION_REVIEW sessionId={} type={} ruleVersion={} attempt={} verdict={} codes={}",
                    request.snapshot().session().id(), request.type(), ruleVersion, attempt, result.verdict(), result.codes());
            if (result.verdict() == Verdict.PASS) return draft;
            if (result.verdict() == Verdict.REJECT)
                throw new QuestionReviewFailure(result.codes().get(0));
            // Evidence-only failure does not make the unchanged question text intrinsically invalid.
            if (draft != null && result.verdict() == Verdict.REVISE) rejected.add(draft.question());
            if (result.verdict() == Verdict.INSUFFICIENT_EVIDENCE) {
                if (supplemented || attempt == attempts)
                    throw new QuestionReviewFailure(QuestionReviewCode.EVIDENCE_REQUIRED);
                supplemented = true;
                EvidenceAnalysisResult next = Objects.requireNonNull(supplement.retrieve(request, draft, budget));
                budget.requireOpen();
                if (!validator.hasNewUsableEvidence(evidence, next))
                    throw new QuestionReviewFailure(QuestionReviewCode.EVIDENCE_REQUIRED);
                evidence = next;
            }
            feedback = result;
        }
        throw new QuestionReviewFailure(QuestionReviewCode.REJECTED);
    }
}
