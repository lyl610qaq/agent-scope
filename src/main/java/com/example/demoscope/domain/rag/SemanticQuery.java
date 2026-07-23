package com.example.demoscope.domain.rag;

import java.util.Objects;

public record SemanticQuery(String text, float[] embedding, String domain) {

    public SemanticQuery(String text, float[] embedding) {
        this(text, embedding, null);
    }

    public SemanticQuery {
        text = Objects.requireNonNull(text, "text");
        embedding = Objects.requireNonNull(embedding, "embedding").clone();
        domain = normalizeDomain(domain);
    }

    @Override
    public float[] embedding() {
        return embedding.clone();
    }

    private static String normalizeDomain(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip();
        return normalized.isEmpty() ? null : normalized;
    }
}
