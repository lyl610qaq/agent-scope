package com.example.demoscope.biz.evidence;

import java.util.Objects;
import java.util.UUID;

public record EvidenceSearchRecord(
        UUID toolCallId,
        String componentCode,
        String searchType,
        String queryText,
        String rawRequestJson,
        String rawResponseJson,
        String matchedUrlsJson) {

    public EvidenceSearchRecord {
        componentCode = requireNonBlank(componentCode, "componentCode");
        searchType = requireNonBlank(searchType, "searchType");
        queryText = requireNonBlank(queryText, "queryText");
        rawRequestJson = Objects.requireNonNull(rawRequestJson, "rawRequestJson");
        rawResponseJson = Objects.requireNonNull(rawResponseJson, "rawResponseJson");
        matchedUrlsJson = Objects.requireNonNull(matchedUrlsJson, "matchedUrlsJson");
    }

    private static String requireNonBlank(String value, String fieldName) {
        String nonNullValue = Objects.requireNonNull(value, fieldName);
        if (nonNullValue.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return nonNullValue.strip();
    }
}
