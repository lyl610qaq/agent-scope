package com.example.demoscope.biz.evidence;

import java.util.List;
import java.util.Objects;

public record ComponentKnowledgeConfig(
        String componentCode,
        String componentName,
        List<String> aliases,
        List<String> officialDomains,
        List<String> officialEntryUrls,
        List<String> stackOverflowTags,
        List<String> backendKeywords,
        int priority,
        boolean enabled) {

    public ComponentKnowledgeConfig {
        componentCode = requireNonBlank(componentCode, "componentCode");
        componentName = requireNonBlank(componentName, "componentName");
        aliases = immutableStrings(aliases, "aliases");
        officialDomains = immutableStrings(officialDomains, "officialDomains");
        officialEntryUrls = immutableStrings(officialEntryUrls, "officialEntryUrls");
        stackOverflowTags = immutableStrings(stackOverflowTags, "stackOverflowTags");
        backendKeywords = immutableStrings(backendKeywords, "backendKeywords");
        if (enabled && officialDomains.isEmpty()) {
            throw new IllegalArgumentException(
                    "officialDomains must not be empty for an enabled component");
        }
        if (enabled && backendKeywords.isEmpty()) {
            throw new IllegalArgumentException(
                    "backendKeywords must not be empty for an enabled component");
        }
    }

    private static String requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName);
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private static List<String> immutableStrings(
            List<String> values,
            String fieldName) {
        Objects.requireNonNull(values, fieldName);
        return values.stream()
                .map(value -> requireNonBlank(value, fieldName + " element"))
                .toList();
    }
}
