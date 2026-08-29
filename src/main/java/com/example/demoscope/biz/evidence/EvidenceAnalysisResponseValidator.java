package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceConflict;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class EvidenceAnalysisResponseValidator {

    private static final Set<String> TOP_LEVEL_FIELDS = Set.of(
            "summary",
            "keyFacts",
            "conflicts",
            "gaps",
            "evidenceAssessments",
            "selectedEvidenceIds",
            "rejectedEvidence");

    private final ObjectMapper objectMapper;
    private final double minRelevanceScore;
    private final int maxSelectedItems;

    public EvidenceAnalysisResponseValidator(
            ObjectMapper objectMapper,
            double minRelevanceScore,
            int maxSelectedItems) {
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "objectMapper");
        if (!Double.isFinite(minRelevanceScore)
                || minRelevanceScore < 0.0
                || minRelevanceScore > 1.0) {
            throw new IllegalArgumentException(
                    "minRelevanceScore must be between 0 and 1");
        }
        if (maxSelectedItems < 1) {
            throw new IllegalArgumentException(
                    "maxSelectedItems must be positive");
        }
        this.minRelevanceScore = minRelevanceScore;
        this.maxSelectedItems = maxSelectedItems;
    }

    public ValidatedEvidenceAnalysis validate(
            String content,
            List<EvidenceItem> evidence) {
        List<EvidenceItem> copiedEvidence = List.copyOf(
                Objects.requireNonNull(evidence, "evidence"));
        JsonNode root = parse(content);
        requireObject(root, "response");
        requireExactFields(root, TOP_LEVEL_FIELDS, "response");

        Map<UUID, EvidenceItem> inputById = new LinkedHashMap<>();
        for (EvidenceItem item : copiedEvidence) {
            if (inputById.put(item.id(), item) != null) {
                throw invalid("input contains duplicate evidence id");
            }
        }
        Set<UUID> inputIds = inputById.keySet();

        String summary = requireText(root.get("summary"), "summary");
        List<EvidenceKeyFact> keyFacts = parseKeyFacts(
                root.get("keyFacts"),
                inputIds);
        List<EvidenceConflict> conflicts = parseConflicts(
                root.get("conflicts"),
                inputIds);
        List<String> gaps = parseTextArray(root.get("gaps"), "gaps");
        Map<UUID, Double> scores = parseAssessments(
                root.get("evidenceAssessments"),
                inputIds);
        Set<UUID> selected = parseSelected(
                root.get("selectedEvidenceIds"),
                inputIds,
                scores);
        Map<UUID, String> rejected = parseRejected(
                root.get("rejectedEvidence"),
                inputIds);
        requireCompletePartition(inputIds, selected, rejected.keySet());

        return new ValidatedEvidenceAnalysis(
                summary,
                keyFacts,
                conflicts,
                gaps,
                scores,
                selected,
                rejected);
    }

    private JsonNode parse(String content) {
        if (content == null || content.isBlank()) {
            throw invalid("response is blank");
        }
        try {
            return objectMapper.readTree(content);
        } catch (JsonProcessingException exception) {
            throw invalid("response is not valid JSON");
        }
    }

    private List<EvidenceKeyFact> parseKeyFacts(
            JsonNode node,
            Set<UUID> inputIds) {
        requireArray(node, "keyFacts");
        List<EvidenceKeyFact> facts = new ArrayList<>();
        for (JsonNode fact : node) {
            requireObject(fact, "keyFact");
            requireExactFields(
                    fact,
                    Set.of("statement", "evidenceIds", "confidence"),
                    "keyFact");
            List<UUID> ids = parseIdArray(
                    fact.get("evidenceIds"),
                    "keyFact.evidenceIds",
                    inputIds,
                    true);
            facts.add(new EvidenceKeyFact(
                    requireText(fact.get("statement"), "keyFact.statement"),
                    ids,
                    requireScore(fact.get("confidence"),
                            "keyFact.confidence")));
        }
        return List.copyOf(facts);
    }

    private List<EvidenceConflict> parseConflicts(
            JsonNode node,
            Set<UUID> inputIds) {
        requireArray(node, "conflicts");
        List<EvidenceConflict> conflicts = new ArrayList<>();
        for (JsonNode conflict : node) {
            requireObject(conflict, "conflict");
            requireExactFields(
                    conflict,
                    Set.of("topic", "evidenceIds", "resolution", "reason"),
                    "conflict");
            List<UUID> ids = parseIdArray(
                    conflict.get("evidenceIds"),
                    "conflict.evidenceIds",
                    inputIds,
                    true);
            if (ids.size() < 2) {
                throw invalid(
                        "conflict must reference at least two evidence ids");
            }
            conflicts.add(new EvidenceConflict(
                    requireText(conflict.get("topic"), "conflict.topic"),
                    ids,
                    requireText(
                            conflict.get("resolution"),
                            "conflict.resolution"),
                    requireText(conflict.get("reason"), "conflict.reason")));
        }
        return List.copyOf(conflicts);
    }

    private List<String> parseTextArray(JsonNode node, String name) {
        requireArray(node, name);
        List<String> values = new ArrayList<>();
        for (JsonNode value : node) {
            values.add(requireText(value, name + " item"));
        }
        return List.copyOf(values);
    }

    private Map<UUID, Double> parseAssessments(
            JsonNode node,
            Set<UUID> inputIds) {
        requireArray(node, "evidenceAssessments");
        Map<UUID, Double> scores = new LinkedHashMap<>();
        for (JsonNode assessment : node) {
            requireObject(assessment, "evidenceAssessment");
            requireExactFields(
                    assessment,
                    Set.of("evidenceId", "relevanceScore"),
                    "evidenceAssessment");
            UUID id = requireKnownId(
                    assessment.get("evidenceId"),
                    "evidenceAssessment.evidenceId",
                    inputIds);
            Double previous = scores.put(
                    id,
                    requireScore(
                            assessment.get("relevanceScore"),
                            "evidenceAssessment.relevanceScore"));
            if (previous != null) {
                throw invalid("duplicate evidence assessment");
            }
        }
        if (!scores.keySet().equals(inputIds)) {
            throw invalid("every evidence item must be assessed exactly once");
        }
        return scores;
    }

    private Set<UUID> parseSelected(
            JsonNode node,
            Set<UUID> inputIds,
            Map<UUID, Double> scores) {
        List<UUID> ids = parseIdArray(
                node,
                "selectedEvidenceIds",
                inputIds,
                false);
        if (ids.size() > maxSelectedItems) {
            throw invalid("selected evidence limit exceeded");
        }
        for (UUID id : ids) {
            if (scores.get(id) < minRelevanceScore) {
                throw invalid("selected evidence score is below threshold");
            }
        }
        return new LinkedHashSet<>(ids);
    }

    private Map<UUID, String> parseRejected(
            JsonNode node,
            Set<UUID> inputIds) {
        requireArray(node, "rejectedEvidence");
        Map<UUID, String> rejected = new LinkedHashMap<>();
        for (JsonNode rejection : node) {
            requireObject(rejection, "rejectedEvidence item");
            requireExactFields(
                    rejection,
                    Set.of("evidenceId", "reason"),
                    "rejectedEvidence item");
            UUID id = requireKnownId(
                    rejection.get("evidenceId"),
                    "rejectedEvidence.evidenceId",
                    inputIds);
            String previous = rejected.put(
                    id,
                    requireText(
                            rejection.get("reason"),
                            "rejectedEvidence.reason"));
            if (previous != null) {
                throw invalid("duplicate rejected evidence id");
            }
        }
        return rejected;
    }

    private void requireCompletePartition(
            Set<UUID> inputIds,
            Set<UUID> selected,
            Set<UUID> rejected) {
        Set<UUID> overlap = new HashSet<>(selected);
        overlap.retainAll(rejected);
        if (!overlap.isEmpty()) {
            throw invalid("evidence cannot be both selected and rejected");
        }
        Set<UUID> covered = new HashSet<>(selected);
        covered.addAll(rejected);
        if (!covered.equals(inputIds)) {
            throw invalid("selection decisions must cover all evidence");
        }
    }

    private List<UUID> parseIdArray(
            JsonNode node,
            String name,
            Set<UUID> inputIds,
            boolean requireNonEmpty) {
        requireArray(node, name);
        List<UUID> ids = new ArrayList<>();
        Set<UUID> unique = new HashSet<>();
        for (JsonNode idNode : node) {
            UUID id = requireKnownId(idNode, name + " item", inputIds);
            if (!unique.add(id)) {
                throw invalid(name + " contains duplicate id");
            }
            ids.add(id);
        }
        if (requireNonEmpty && ids.isEmpty()) {
            throw invalid(name + " must not be empty");
        }
        return List.copyOf(ids);
    }

    private UUID requireKnownId(
            JsonNode node,
            String name,
            Set<UUID> inputIds) {
        String value = requireText(node, name);
        UUID id;
        try {
            id = UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw invalid(name + " must be a UUID");
        }
        if (!inputIds.contains(id)) {
            throw invalid(name + " references unknown evidence");
        }
        return id;
    }

    private double requireScore(JsonNode node, String name) {
        if (node == null || !node.isNumber()) {
            throw invalid(name + " must be numeric");
        }
        double value = node.doubleValue();
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            throw invalid(name + " must be between 0 and 1");
        }
        return value;
    }

    private String requireText(JsonNode node, String name) {
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw invalid(name + " must be non-blank text");
        }
        return node.asText().strip();
    }

    private void requireArray(JsonNode node, String name) {
        if (node == null || !node.isArray()) {
            throw invalid(name + " must be an array");
        }
    }

    private void requireObject(JsonNode node, String name) {
        if (node == null || !node.isObject()) {
            throw invalid(name + " must be an object");
        }
    }

    private void requireExactFields(
            JsonNode node,
            Set<String> expected,
            String name) {
        Set<String> actual = new HashSet<>();
        Iterator<String> fields = node.fieldNames();
        fields.forEachRemaining(actual::add);
        if (!actual.equals(expected)) {
            throw invalid(name + " has unexpected or missing fields");
        }
    }

    private EvidenceAnalysisModelException invalid(String reason) {
        return new EvidenceAnalysisModelException(
                EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE,
                "Invalid evidence analysis response: " + reason);
    }
}
