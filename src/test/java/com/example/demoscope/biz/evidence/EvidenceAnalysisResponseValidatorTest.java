package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class EvidenceAnalysisResponseValidatorTest {

    private static final UUID FIRST_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000311");
    private static final UUID SECOND_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000312");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EvidenceAnalysisResponseValidator validator =
            new EvidenceAnalysisResponseValidator(objectMapper, 0.55, 1);
    private final List<EvidenceItem> evidence = List.of(
            evidence(FIRST_ID, "first"),
            evidence(SECOND_ID, "second"));

    @Test
    void validatesCompleteResponse() throws Exception {
        ValidatedEvidenceAnalysis result = validator.validate(
                validJson(),
                evidence);

        assertThat(result.summary()).isEqualTo("summary");
        assertThat(result.selectedIds()).containsExactly(FIRST_ID);
        assertThat(result.rejectionReasons())
                .containsEntry(SECOND_ID, "not relevant");
        assertThat(result.relevanceScores())
                .containsEntry(FIRST_ID, 0.91)
                .containsEntry(SECOND_ID, 0.12);
        assertThat(result.keyFacts()).hasSize(1);
    }

    @Test
    void rejectsInvalidJsonWithoutEchoingRawResponse() {
        assertThatThrownBy(() -> validator.validate(
                "not-json-with-secret",
                evidence))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .hasMessageNotContaining("secret")
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(
                        EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE);
    }

    @Test
    void rejectsExtraTopLevelField() throws Exception {
        assertInvalid(root -> root.put("finalAnswer", "guess"));
    }

    @Test
    void rejectsUnknownAndDuplicateAssessmentIds() throws Exception {
        assertInvalid(root -> ((ObjectNode) root
                .withArray("evidenceAssessments").get(0))
                .put("evidenceId", UUID.randomUUID().toString()));
        assertInvalid(root -> ((ObjectNode) root
                .withArray("evidenceAssessments").get(1))
                .put("evidenceId", FIRST_ID.toString()));
    }

    @Test
    void rejectsMissingAssessmentAndInvalidScore() throws Exception {
        assertInvalid(root -> root.withArray("evidenceAssessments")
                .remove(1));
        assertInvalid(root -> ((ObjectNode) root
                .withArray("evidenceAssessments").get(0))
                .put("relevanceScore", 1.01));
    }

    @Test
    void rejectsSelectionBelowThresholdAndTooManySelections()
            throws Exception {
        assertInvalid(root -> ((ObjectNode) root
                .withArray("evidenceAssessments").get(0))
                .put("relevanceScore", 0.54));
        assertInvalid(root -> {
            root.withArray("selectedEvidenceIds").add(SECOND_ID.toString());
            root.withArray("rejectedEvidence").removeAll();
        });
    }

    @Test
    void rejectsOverlapAndIncompleteDecisionCoverage() throws Exception {
        assertInvalid(root -> root.withArray("rejectedEvidence")
                .addObject()
                .put("evidenceId", FIRST_ID.toString())
                .put("reason", "also rejected"));
        assertInvalid(root -> root.withArray("rejectedEvidence")
                .removeAll());
    }

    @Test
    void rejectsKeyFactsWithoutEvidenceAndConflictsWithOneSource()
            throws Exception {
        assertInvalid(root -> ((ObjectNode) root
                .withArray("keyFacts").get(0))
                .withArray("evidenceIds")
                .removeAll());
        assertInvalid(root -> {
            ArrayNode conflicts = root.withArray("conflicts");
            ObjectNode conflict = conflicts.addObject();
            conflict.put("topic", "version");
            conflict.putArray("evidenceIds").add(FIRST_ID.toString());
            conflict.put("resolution", "unknown");
            conflict.put("reason", "insufficient sources");
        });
    }

    private void assertInvalid(Consumer<ObjectNode> mutation)
            throws Exception {
        ObjectNode root = (ObjectNode) objectMapper.readTree(validJson());
        mutation.accept(root);

        assertThatThrownBy(() -> validator.validate(
                objectMapper.writeValueAsString(root),
                evidence))
                .isInstanceOf(EvidenceAnalysisModelException.class)
                .extracting(error ->
                        ((EvidenceAnalysisModelException) error).code())
                .isEqualTo(
                        EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE);
    }

    private String validJson() throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("summary", "summary");

        ObjectNode fact = root.putArray("keyFacts").addObject();
        fact.put("statement", "fact");
        fact.putArray("evidenceIds").add(FIRST_ID.toString());
        fact.put("confidence", 0.9);

        root.putArray("conflicts");
        root.putArray("gaps").add("remaining gap");

        ObjectNode firstAssessment =
                root.putArray("evidenceAssessments").addObject();
        firstAssessment.put("evidenceId", FIRST_ID.toString());
        firstAssessment.put("relevanceScore", 0.91);
        ObjectNode secondAssessment =
                root.withArray("evidenceAssessments").addObject();
        secondAssessment.put("evidenceId", SECOND_ID.toString());
        secondAssessment.put("relevanceScore", 0.12);

        root.putArray("selectedEvidenceIds").add(FIRST_ID.toString());
        ObjectNode rejected = root.putArray("rejectedEvidence").addObject();
        rejected.put("evidenceId", SECOND_ID.toString());
        rejected.put("reason", "not relevant");
        return objectMapper.writeValueAsString(root);
    }

    private EvidenceItem evidence(UUID id, String content) {
        return new EvidenceItem(
                id,
                EvidenceSourceType.RAG,
                content + ".md",
                content,
                content,
                Map.of(),
                content.equals("first") ? "a".repeat(64) : "b".repeat(64),
                null,
                null);
    }
}
