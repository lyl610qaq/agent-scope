package com.example.demoscope.common.tavily;

public record TavilySearchResult(
        String title,
        String url,
        String content,
        double score) {

    public TavilySearchResult {
        title = requireText(title, "title");
        url = requireText(url, "url");
        content = requireText(content, "content");
        if (!Double.isFinite(score)) {
            throw new IllegalArgumentException("score must be finite");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
