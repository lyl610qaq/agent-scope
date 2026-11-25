package com.example.demoscope.biz.interview.question;

import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.evidence.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.interview.QuestionReviewResult.Verdict;
import com.google.re2j.Pattern;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public final class QuestionReviewValidator {
    private final Set<String> domains;
    private final Predicate<EvidenceItem> authoritative;
    private static final Pattern VERSION = Pattern.compile(
            "(?i)(?:java|jdk|spring|redis|mysql|postgresql|kafka)[ \\t]{0,8}(?:version[ \\t]{0,8})?([0-9]{1,3}(?:\\.[0-9]{1,3}){0,3})|([0-9]{1,3}\\.[0-9]{1,3}(?:\\.[0-9]{1,3}){0,2})");

    public QuestionReviewValidator(QuestionReviewProperties properties, Predicate<EvidenceItem> authoritative) {
        properties.validate();
        domains = Set.copyOf(properties.getAllowedDomains());
        this.authoritative = Objects.requireNonNull(authoritative);
    }
    public QuestionReviewResult validate(QuestionReviewRequest request, GeneratedQuestion draft,
            QuestionReviewAssessment assessment, EvidenceAnalysisResult analysis) {
        Map<UUID, EvidenceItem> selected = new LinkedHashMap<>();
        for (var item : analysis.selectedEvidence()) {
            if (selected.put(item.id(), item) != null) return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REFERENCE);
        }
        try {
            for (String id : draft.evidenceIds())
                if (!selected.containsKey(UUID.fromString(id))) return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REFERENCE);
            for (var support : assessment.supports())
                if (!selected.containsKey(support.evidenceId())) return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REFERENCE);
        } catch (IllegalArgumentException ex) {
            return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REFERENCE);
        }
        for (var support : assessment.supports()) {
            if (!selected.get(support.evidenceId()).rawContent().contains(support.sourceQuote()))
                return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REFERENCE);
        }
        if (assessment.result().verdict() == Verdict.REJECT) return assessment.result();
        if (!domains.contains(assessment.technicalDomain()) || assessment.assessmentTargets().isEmpty())
            return fail(Verdict.REVISE, QuestionReviewCode.NOT_TECHNICAL);
        if (!draft.question().contains(assessment.questionQuote()))
            return fail(Verdict.REJECT, QuestionReviewCode.INVALID_REVIEW);
        if (assessment.semanticDuplicate()) return fail(Verdict.REVISE, QuestionReviewCode.SEMANTIC_DUPLICATE);
        if (!assessment.qualityPassed()) return fail(Verdict.REVISE, QuestionReviewCode.QUALITY_MISMATCH);
        Set<String> versions = versions(draft.question());
        boolean required = assessment.evidenceClass() != QuestionReviewAssessment.EvidenceClass.FOUNDATION
                || !versions.isEmpty() || !assessment.claimsRequiringEvidence().isEmpty();
        if (required) {
            if (assessment.claimsRequiringEvidence().isEmpty())
                return fail(Verdict.INSUFFICIENT_EVIDENCE, QuestionReviewCode.EVIDENCE_REQUIRED);
            if (analysis.conflicts().stream().anyMatch(c -> c.resolution().isBlank()
                    || c.evidenceIds().stream().filter(selected::containsKey).count() > 1))
                return fail(Verdict.INSUFFICIENT_EVIDENCE, QuestionReviewCode.EVIDENCE_REQUIRED);
            Set<String> coveredVersions = new HashSet<>();
            for (String claim : assessment.claimsRequiringEvidence()) {
                boolean supported = false;
                Set<String> claimVersions = versions(claim);
                Set<String> coveredClaim = new HashSet<>();
                for (var support : assessment.supports()) {
                    var item = selected.get(support.evidenceId());
                    String source = item.sourceRef() == null ? "" : item.sourceRef();
                    Set<String> scope = versions(support.applicability());
                    if (scope.isEmpty() && claimVersions.size() == 1) scope = claimVersions;
                    if (scope.isEmpty() && versions.size() == 1) scope = versions;
                    boolean applicable = versions.isEmpty() || (!scope.isEmpty() && versions.containsAll(scope));
                    String versionContext = item.rawContent() + " " + item.sourceTitle() + " " + source;
                    boolean sourceMatches = scope.stream().allMatch(v -> containsVersion(versionContext, v));
                    if (claim.equals(support.claim()) && support.supportsClaim()
                            && draft.evidenceIds().contains(item.id().toString()) && authoritative.test(item)
                            && applicable && sourceMatches) {
                        supported = true;
                        coveredClaim.addAll(scope);
                        coveredVersions.addAll(scope);
                    }
                }
                if (!supported || !coveredClaim.containsAll(claimVersions))
                    return fail(Verdict.INSUFFICIENT_EVIDENCE, QuestionReviewCode.EVIDENCE_REQUIRED);
            }
            if (!coveredVersions.containsAll(versions))
                return fail(Verdict.INSUFFICIENT_EVIDENCE, QuestionReviewCode.EVIDENCE_REQUIRED);
        }
        return assessment.result();
    }
    private static boolean containsVersion(String text, String version) {
        return Pattern.compile("(^|[^0-9.])" + Pattern.quote(version) + "([^0-9.]|$)").matcher(text).find();
    }
    private static Set<String> versions(String text) {
        var result = new LinkedHashSet<String>();
        var matcher = VERSION.matcher(text);
        while (matcher.find()) result.add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1));
        return result;
    }
    public boolean hasNewUsableEvidence(EvidenceAnalysisResult previous, EvidenceAnalysisResult next) {
        var previousKeys = previous.selectedEvidence().stream()
                .map(i -> i.contentHash() + ":" + i.sourceRef()).collect(Collectors.toSet());
        return next.selectedEvidence().stream().anyMatch(i -> authoritative.test(i)
                && !previousKeys.contains(i.contentHash() + ":" + i.sourceRef()));
    }
    private static QuestionReviewResult fail(Verdict verdict, QuestionReviewCode code) {
        return QuestionReviewResult.decision(verdict, code);
    }
}
