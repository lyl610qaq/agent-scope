package com.example.demoscope.domain.user;

public record SessionToken(String rawToken, String digest) {

    public SessionToken {
        rawToken = requireText(rawToken, "rawToken");
        digest = requireText(digest, "digest");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
