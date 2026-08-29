package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceConflict;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record ValidatedEvidenceAnalysis(
        String summary,
        List<EvidenceKeyFact> keyFacts,
        List<EvidenceConflict> conflicts,
        List<String> gaps,
        Map<UUID, Double> relevanceScores,
        Set<UUID> selectedIds,
        Map<UUID, String> rejectionReasons) {

    public ValidatedEvidenceAnalysis {
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be blank");
        }
        summary = summary.strip();
        keyFacts = List.copyOf(
                Objects.requireNonNull(keyFacts, "keyFacts"));
        conflicts = List.copyOf(
                Objects.requireNonNull(conflicts, "conflicts"));
        gaps = List.copyOf(Objects.requireNonNull(gaps, "gaps"));
        relevanceScores = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(
                        relevanceScores,
                        "relevanceScores")));
        selectedIds = Collections.unmodifiableSet(
                new LinkedHashSet<>(Objects.requireNonNull(
                        selectedIds,
                        "selectedIds")));
        rejectionReasons = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(
                        rejectionReasons,
                        "rejectionReasons")));
    }
}
