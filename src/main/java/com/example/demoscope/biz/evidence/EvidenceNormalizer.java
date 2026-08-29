package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.RawEvidence;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class EvidenceNormalizer {

    private final Supplier<UUID> idSupplier;

    public EvidenceNormalizer(Supplier<UUID> idSupplier) {
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
    }

    public List<EvidenceItem> normalize(List<RawEvidence> rawEvidence) {
        Objects.requireNonNull(rawEvidence, "rawEvidence");
        List<EvidenceItem> result = new ArrayList<>();
        for (RawEvidence raw : rawEvidence) {
            if (raw == null) {
                continue;
            }
            String normalized = normalizeContent(raw.rawContent());
            result.add(new EvidenceItem(
                    Objects.requireNonNull(idSupplier.get(), "generated id"),
                    raw.sourceType(),
                    trimToNull(raw.sourceRef()),
                    trimToNull(raw.sourceTitle()),
                    raw.rawContent(),
                    raw.metadata(),
                    sha256(normalized),
                    raw.retrievalRank(),
                    raw.retrievalScore()));
        }
        return List.copyOf(result);
    }

    private String normalizeContent(String content) {
        return content.strip().replaceAll("\\s+", " ");
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
