package com.example.demoscope.common.tavily;

import java.util.List;
import java.util.Objects;

public record TavilySearchResponse(
        List<TavilySearchResult> results,
        String rawResponseJson) {

    public TavilySearchResponse {
        results = List.copyOf(Objects.requireNonNull(results, "results"));
    }

    public TavilySearchResponse(List<TavilySearchResult> results) {
        this(results, null);
    }
}
