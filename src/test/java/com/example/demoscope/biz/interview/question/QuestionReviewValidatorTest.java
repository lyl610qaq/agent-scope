package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.*;
import static com.example.demoscope.testsupport.interview.QuestionReviewFixtures.*;
import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.evidence.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class QuestionReviewValidatorTest {
    private final QuestionReviewValidator validator = new QuestionReviewValidator(
            new QuestionReviewProperties(), item -> "OFFICIAL_DOC".equals(item.metadata().get("authorityType")));
    private final QuestionReviewRequest request = new QuestionReviewRequest(snapshot(List.of()),
            InterviewQuestion.Type.MAIN, 1, null);

    @Test void permitsUnreferencedFoundationButNotVersionClaimsMisclassifiedAsFoundation() {
        var plain = new GeneratedQuestion("Explain a thread safe counter", List.of("JAVA"), List.of());
        assertThat(validator.validate(request, plain, assessment(plain.question(), "FOUNDATION",
                List.of(), List.of()), evidence(List.of())).verdict()).isEqualTo(QuestionReviewResult.Verdict.PASS);
        var version = new GeneratedQuestion("Explain Java 17 records", List.of("JAVA"), List.of());
        assertThat(validator.validate(request, version, assessment(version.question(), "FOUNDATION",
                List.of(), List.of()), evidence(List.of())).verdict()).isNotEqualTo(QuestionReviewResult.Verdict.PASS);
    }
    @Test void rejectsInventedIdsAndInventedQuestionQuotesEvenWhenModelSaysPass() {
        var draft = new GeneratedQuestion("Explain Spring configuration", List.of("SPRING"),
                List.of(UUID.randomUUID().toString()));
        assertThat(validator.validate(request, draft, assessment(draft.question(), "SOURCE_REQUIRED",
                List.of("configuration"), List.of()), evidence(List.of())).codes())
                .contains(QuestionReviewCode.INVALID_REFERENCE);
        var plain = new GeneratedQuestion("Explain a thread safe counter", List.of("JAVA"), List.of());
        assertThat(validator.validate(request, plain, assessment("invented quote", "FOUNDATION",
                List.of(), List.of()), evidence(List.of())).verdict()).isNotEqualTo(QuestionReviewResult.Verdict.PASS);
    }
    @Test void requiresOriginalOfficialQuoteMatchingVersionAndSupportedClaim() {
        for (String authority : List.of("OFFICIAL_DOC", "STACK_OVERFLOW")) {
            var item = item(authority, "Java 17 records provide immutable data carriers");
            var draft = new GeneratedQuestion("Explain Java 17 records", List.of("JAVA"), List.of(item.id().toString()));
            var support = new QuestionReviewAssessment.ClaimSupport("records", item.id(),
                    item.rawContent(), "Java 17", true);
            var result = validator.validate(request, draft, assessment(draft.question(), "SOURCE_REQUIRED",
                    List.of("records"), List.of(support)), evidence(List.of(item)));
            assertThat(result.verdict()).isEqualTo(authority.equals("OFFICIAL_DOC")
                    ? QuestionReviewResult.Verdict.PASS : QuestionReviewResult.Verdict.INSUFFICIENT_EVIDENCE);
        }
    }
    @Test void rejectsUnsupportedWrongVersionAndFabricatedEvidenceQuotes() {
        var item = item("OFFICIAL_DOC", "Java 11 has immutable data carriers");
        var draft = new GeneratedQuestion("Explain Java 17 records", List.of("JAVA"), List.of(item.id().toString()));
        for (var support : List.of(
                new QuestionReviewAssessment.ClaimSupport("records", item.id(), item.rawContent(), "Java 11", true),
                new QuestionReviewAssessment.ClaimSupport("records", item.id(), "invented Java 17", "Java 17", true),
                new QuestionReviewAssessment.ClaimSupport("records", item.id(), item.rawContent(), "Java 17", false))) {
            assertThat(validator.validate(request, draft, assessment(draft.question(), "SOURCE_REQUIRED",
                    List.of("records"), List.of(support)), evidence(List.of(item))).verdict())
                    .isNotEqualTo(QuestionReviewResult.Verdict.PASS);
        }
    }
    @Test void qualityAndTechnicalScopeCannotBeOverruledByPassVerdict() {
        var draft = new GeneratedQuestion("Do you like Spring", List.of("JAVA"), List.of());
        var wrong = new QuestionReviewAssessment(pass(), "PERSONAL_PREFERENCE",
                QuestionReviewAssessment.TaskType.EXPLAIN, List.of("preference"), draft.question(),
                QuestionReviewAssessment.EvidenceClass.FOUNDATION, List.of(), List.of(), false, true);
        assertThat(validator.validate(request, draft, wrong, evidence(List.of())).codes())
                .contains(QuestionReviewCode.NOT_TECHNICAL);
        var duplicate = new QuestionReviewAssessment(pass(), "JAVA", QuestionReviewAssessment.TaskType.EXPLAIN,
                List.of("counter"), draft.question(), QuestionReviewAssessment.EvidenceClass.FOUNDATION,
                List.of(), List.of(), true, false);
        assertThat(validator.validate(request, draft, duplicate, evidence(List.of())).verdict())
                .isNotEqualTo(QuestionReviewResult.Verdict.PASS);
    }
    @Test void explicitRejectCannotBeDowngradedByDuplicateOrQualityChecks() {
        var draft = new GeneratedQuestion("Explain a thread safe counter", List.of("JAVA"), List.of());
        var rejected = new QuestionReviewAssessment(QuestionReviewResult.decision(QuestionReviewResult.Verdict.REJECT,
                QuestionReviewCode.REJECTED), "JAVA", QuestionReviewAssessment.TaskType.EXPLAIN,
                List.of("counter"), draft.question(), QuestionReviewAssessment.EvidenceClass.FOUNDATION,
                List.of(), List.of(), true, false);
        assertThat(validator.validate(request, draft, rejected, evidence(List.of())).verdict())
                .isEqualTo(QuestionReviewResult.Verdict.REJECT);
    }
    @Test void foundationQuotesMustStillBeAuthentic() {
        var item = item("OFFICIAL_DOC", "A real source paragraph");
        var draft = new GeneratedQuestion("Explain a thread safe counter", List.of("JAVA"), List.of(item.id().toString()));
        var forged = new QuestionReviewAssessment.ClaimSupport("counter", item.id(), "fabricated quote", "general", true);
        assertThat(validator.validate(request, draft, assessment(draft.question(), "FOUNDATION", List.of(), List.of(forged)),
                evidence(List.of(item))).verdict()).isEqualTo(QuestionReviewResult.Verdict.REJECT);
    }
    @Test void comparisonQuestionsCanUseSeparateOfficialSourcesForEachVersion() {
        var old = item("OFFICIAL_DOC", "Redis 6.2 behavior before change");
        var latest = item("OFFICIAL_DOC", "Redis 7.0 behavior after change");
        var draft = new GeneratedQuestion("Compare Redis 6.2 and Redis 7.0 behavior", List.of("REDIS"),
                List.of(old.id().toString(), latest.id().toString()));
        var supports = List.of(new QuestionReviewAssessment.ClaimSupport("Redis 6.2 behavior", old.id(), old.rawContent(), "Redis 6.2", true),
                new QuestionReviewAssessment.ClaimSupport("Redis 7.0 behavior", latest.id(), latest.rawContent(), "Redis 7.0", true));
        assertThat(validator.validate(request, draft, assessment(draft.question(), "SOURCE_REQUIRED",
                List.of("Redis 6.2 behavior", "Redis 7.0 behavior"), supports), evidence(List.of(old, latest))).verdict())
                .isEqualTo(QuestionReviewResult.Verdict.PASS);
    }
    @Test void applicableVersionMayComeFromOriginalEvidenceContextRatherThanRepeatedQuote() {
        var old = item("OFFICIAL_DOC", "Redis 6.2 release reference\nThe old behavior uses strategy A.");
        var latest = item("OFFICIAL_DOC", "Redis 7.0 release reference\nThe new behavior uses strategy B.");
        var draft = new GeneratedQuestion("Compare Redis 6.2 and Redis 7.0 behavior", List.of("REDIS"),
                List.of(old.id().toString(), latest.id().toString()));
        var supports = List.of(new QuestionReviewAssessment.ClaimSupport("Redis 6.2 behavior", old.id(),
                "The old behavior uses strategy A.", "Redis 6.2", true),
                new QuestionReviewAssessment.ClaimSupport("Redis 7.0 behavior", latest.id(),
                        "The new behavior uses strategy B.", "Redis 7.0", true));
        assertThat(validator.validate(request, draft, assessment(draft.question(), "SOURCE_REQUIRED",
                List.of("Redis 6.2 behavior", "Redis 7.0 behavior"), supports), evidence(List.of(old, latest))).verdict())
                .isEqualTo(QuestionReviewResult.Verdict.PASS);
    }
    static QuestionReviewAssessment assessment(String quote, String category, List<String> claims,
            List<QuestionReviewAssessment.ClaimSupport> supports) {
        return new QuestionReviewAssessment(pass(), "JAVA", QuestionReviewAssessment.TaskType.EXPLAIN,
                List.of("mechanism"), quote, QuestionReviewAssessment.EvidenceClass.valueOf(category),
                claims, supports, false, true);
    }
    static QuestionReviewResult pass() { return new QuestionReviewResult(
            QuestionReviewResult.Verdict.PASS, List.of(), ""); }
    static EvidenceItem item(String authority, String text) {
        return new EvidenceItem(UUID.randomUUID(), EvidenceSourceType.TAVILY, "https://docs.example.org/java",
                "Official reference", text, Map.of("authorityType", authority), "a".repeat(64), 1, 1.0);
    }
    static EvidenceAnalysisResult evidence(List<EvidenceItem> items) {
        return new EvidenceAnalysisResult(UUID.randomUUID(), items.isEmpty() ? EvidenceAnalysisStatus.EMPTY
                : EvidenceAnalysisStatus.SUCCESS, "", List.of(), List.of(), List.of(),
                items.stream().map(i -> new EvidenceDecision(i, 1.0, true, "selected")).toList(),
                "test", 0, null, null);
    }
}
