package com.example.demoscope.biz.evidence;

import com.example.demoscope.domain.evidence.EvidenceItem;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record EvidenceFilterResult(
        List<EvidenceItem> candidates,
        Map<UUID, String> rejections) {

    public EvidenceFilterResult {
        candidates = List.copyOf(
                Objects.requireNonNull(candidates, "candidates"));
        rejections = Map.copyOf(
                Objects.requireNonNull(rejections, "rejections"));
    }
}
