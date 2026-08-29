package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class RuleBasedEvidenceFilter {

    public static final String BLANK_CONTENT = "BLANK_CONTENT";
    public static final String DUPLICATE_CONTENT = "DUPLICATE_CONTENT";
    public static final String INPUT_LIMIT_EXCEEDED =
            "INPUT_LIMIT_EXCEEDED";

    public EvidenceFilterResult filter(
            List<EvidenceItem> items,
            int maxInputItems) {
        Objects.requireNonNull(items, "items");
        if (maxInputItems < 1) {
            throw new IllegalArgumentException(
                    "maxInputItems must be positive");
        }

        List<EvidenceItem> candidates = new ArrayList<>();
        Map<UUID, String> rejections = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (EvidenceItem item : items) {
            Objects.requireNonNull(item, "item");
            if (item.rawContent().isBlank()) {
                rejections.put(item.id(), BLANK_CONTENT);
                continue;
            }
            String deduplicationKey =
                    item.sourceType() + ":" + item.contentHash();
            if (!seen.add(deduplicationKey)) {
                rejections.put(item.id(), DUPLICATE_CONTENT);
                continue;
            }
            if (candidates.size() >= maxInputItems) {
                rejections.put(item.id(), INPUT_LIMIT_EXCEEDED);
                continue;
            }
            candidates.add(item);
        }
        return new EvidenceFilterResult(candidates, rejections);
    }
}
