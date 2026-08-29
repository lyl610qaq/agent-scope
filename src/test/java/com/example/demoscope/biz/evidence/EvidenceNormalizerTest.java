package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvidenceNormalizerTest {

    @Test
    void assignsIdsTrimsReferencesAndHashesNormalizedContent() {
        UUID firstId = UUID.fromString(
                "00000000-0000-0000-0000-000000000101");
        UUID secondId = UUID.fromString(
                "00000000-0000-0000-0000-000000000102");
        Queue<UUID> ids = new ArrayDeque<>(List.of(firstId, secondId));
        EvidenceNormalizer normalizer = new EvidenceNormalizer(ids::remove);

        List<EvidenceItem> items = normalizer.normalize(List.of(
                raw(EvidenceSourceType.RAG, " guide.md ", "alpha\n beta"),
                raw(EvidenceSourceType.RAG, null, " alpha   beta ")));

        assertThat(items).extracting(EvidenceItem::id)
                .containsExactly(firstId, secondId);
        assertThat(items.get(0).sourceRef()).isEqualTo("guide.md");
        assertThat(items.get(1).sourceRef()).isNull();
        assertThat(items.get(0).contentHash())
                .isEqualTo(items.get(1).contentHash())
                .matches("[0-9a-f]{64}");
        assertThat(items.get(0).rawContent()).isEqualTo("alpha\n beta");
    }

    @Test
    void skipsNullEntriesAndReturnsAnImmutableList() {
        EvidenceNormalizer normalizer = new EvidenceNormalizer(
                UUID::randomUUID);

        List<EvidenceItem> items = normalizer.normalize(
                java.util.Arrays.asList(null, raw(
                        EvidenceSourceType.MEMORY,
                        "memory-1",
                        "context")));

        assertThat(items).hasSize(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> items.clear())
                .isInstanceOf(UnsupportedOperationException.class);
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
