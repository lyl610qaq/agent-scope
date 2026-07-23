package com.example.demoscope.biz.database;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record DatabaseQueryConfig(
        String queryCode,
        String businessType,
        String description,
        String tableName,
        List<String> allowedFields,
        List<String> allowedFilterFields,
        List<String> requiredFilterFields,
        String userScopeField,
        String defaultOrderBy,
        int maxLimit,
        boolean enabled) {

    private static final Pattern SAFE_IDENTIFIER =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern SAFE_ORDER_BY =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\s+(?i:ASC|DESC))?");
    private static final Set<String> SENSITIVE_IDENTIFIER_SEGMENTS = Set.of(
            "password",
            "passwd",
            "pwd",
            "secret",
            "credential",
            "credentials",
            "token",
            "authorization",
            "cookie");
    private static final Set<String> SAFE_TOKEN_COUNTER_IDENTIFIERS = Set.of(
            "token_count",
            "prompt_tokens",
            "completion_tokens",
            "total_tokens");

    public DatabaseQueryConfig {
        queryCode = requiredText(queryCode, "queryCode");
        businessType = requiredText(businessType, "businessType");
        description = requiredText(description, "description");
        tableName = requiredIdentifier(tableName, "tableName");
        allowedFields = identifiers(allowedFields, "allowedFields", true);
        allowedFilterFields =
                identifiers(allowedFilterFields, "allowedFilterFields", false);
        requiredFilterFields =
                identifiers(requiredFilterFields, "requiredFilterFields", false);
        if (!allowedFilterFields.containsAll(requiredFilterFields)) {
            throw new IllegalArgumentException(
                    "requiredFilterFields must be included in allowedFilterFields");
        }
        userScopeField = optionalIdentifier(userScopeField, "userScopeField");
        defaultOrderBy = optionalOrderBy(defaultOrderBy);
        if (maxLimit <= 0) {
            throw new IllegalArgumentException("maxLimit must be greater than zero");
        }
        if (enabled
                && !"COMMON".equalsIgnoreCase(businessType)
                && userScopeField == null) {
            throw new IllegalArgumentException(
                    "userScopeField is required unless businessType is COMMON");
        }
    }

    private static String requiredText(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName);
        String normalized = value.strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return normalized;
    }

    private static String requiredIdentifier(String value, String fieldName) {
        String normalized = requiredText(value, fieldName);
        if (!SAFE_IDENTIFIER.matcher(normalized).matches()) {
            throw new IllegalArgumentException(fieldName + " must be a safe SQL identifier");
        }
        return normalized;
    }

    private static String optionalIdentifier(String value, String fieldName) {
        if (value == null) {
            return null;
        }
        String identifier = requiredIdentifier(value, fieldName);
        rejectSensitiveIdentifier(identifier, fieldName);
        return identifier;
    }

    private static List<String> identifiers(
            List<String> values,
            String fieldName,
            boolean required) {
        Objects.requireNonNull(values, fieldName);
        Set<String> unique = new LinkedHashSet<>();
        for (String value : values) {
            String identifier = requiredIdentifier(value, fieldName + " element");
            rejectSensitiveIdentifier(identifier, fieldName + " element");
            unique.add(identifier);
        }
        if (required && unique.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must not be empty");
        }
        return Collections.unmodifiableList(new ArrayList<>(unique));
    }

    private static void rejectSensitiveIdentifier(
            String identifier,
            String fieldName) {
        String normalized = identifier.toLowerCase(java.util.Locale.ROOT);
        if (SAFE_TOKEN_COUNTER_IDENTIFIERS.contains(normalized)) {
            return;
        }
        String compact = normalized.replace("_", "");
        if (compact.contains("password")
                || compact.contains("passwd")
                || compact.contains("credential")
                || compact.contains("secret")
                || compact.contains("token")
                || compact.contains("authorization")
                || compact.contains("cookie")
                || compact.contains("apikey")
                || compact.contains("privatekey")
                || compact.startsWith("pwd")
                || Arrays.stream(normalized.split("_"))
                        .anyMatch(SENSITIVE_IDENTIFIER_SEGMENTS::contains)) {
            throw new IllegalArgumentException(
                    fieldName + " must not reference a sensitive field");
        }
    }

    private static String optionalOrderBy(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            return null;
        }
        if (!SAFE_ORDER_BY.matcher(normalized).matches()) {
            throw new IllegalArgumentException(
                    "defaultOrderBy must contain one safe identifier and optional ASC or DESC");
        }
        return normalized;
    }
}
