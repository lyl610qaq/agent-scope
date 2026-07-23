package com.example.demoscope.common.tavily;

import java.util.List;
import java.util.Objects;

public record TavilySearchRequest(
        String query,
        List<String> includeDomains,
        int maxResults) {

    public TavilySearchRequest {
        query = requireText(query, "query");
        Objects.requireNonNull(includeDomains, "includeDomains");
        if (includeDomains.isEmpty()) {
            throw new IllegalArgumentException("includeDomains must not be empty");
        }
        if (includeDomains.size() > 300) {
            throw new IllegalArgumentException("includeDomains must contain at most 300 entries");
        }
        includeDomains = includeDomains.stream()
                .map(domain -> requireText(domain, "includeDomains entry"))
                .toList();
        if (maxResults < 1 || maxResults > 20) {
            throw new IllegalArgumentException("maxResults must be between 1 and 20");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
