package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RuleBasedEvidenceFilterTest {

    @Test
    void preservesEveryItemButFiltersBlankDuplicateAndOverflowCandidates() {
        EvidenceNormalizer normalizer = new EvidenceNormalizer(
                UUID::randomUUID);
        List<EvidenceItem> items = normalizer.normalize(List.of(
                raw(EvidenceSourceType.RAG, "a.md", "same"),
                raw(EvidenceSourceType.RAG, "b.md", " same "),
                raw(EvidenceSourceType.MEMORY, "m-1", ""),
                raw(EvidenceSourceType.DATABASE, "q#1", "row"),
                raw(EvidenceSourceType.TAVILY, "web-1", "official")));

        EvidenceFilterResult filtered =
                new RuleBasedEvidenceFilter().filter(items, 2);

        assertThat(items).hasSize(5);
        assertThat(filtered.candidates())
                .extracting(EvidenceItem::sourceRef)
                .containsExactly("a.md", "q#1");
        assertThat(filtered.rejections()).containsValues(
                "DUPLICATE_CONTENT",
                "BLANK_CONTENT",
                "INPUT_LIMIT_EXCEEDED");
    }

    @Test
    void deduplicatesWithinSourceTypeOnly() {
        EvidenceNormalizer normalizer = new EvidenceNormalizer(
                UUID::randomUUID);
        List<EvidenceItem> items = normalizer.normalize(List.of(
                raw(EvidenceSourceType.RAG, "rag", "same"),
                raw(EvidenceSourceType.TAVILY, "web", "same")));

        EvidenceFilterResult filtered =
                new RuleBasedEvidenceFilter().filter(items, 2);

        assertThat(filtered.candidates()).hasSize(2);
        assertThat(filtered.rejections()).isEmpty();
    }

    private RawEvidence raw(
            EvidenceSourceType type,
            String ref,
            String content) {
        return new RawEvidence(
                type,
                ref,
                null,
                content,
                Map.of(),
                null,
                null);
    }
}
