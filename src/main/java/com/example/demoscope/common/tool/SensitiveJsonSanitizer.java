package com.example.demoscope.common.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SensitiveJsonSanitizer {

    public static final int DEFAULT_MAX_LENGTH = 200_000;

    private static final String REDACTED = "[REDACTED]";
    private static final String TRUNCATED = "[TRUNCATED]";
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "authorization",
            "proxyauthorization",
            "apikey",
            "xapikey",
            "xauthtoken",
            "password",
            "passwd",
            "accesstoken",
            "refreshtoken",
            "token",
            "secret",
            "clientsecret",
            "databasepassword",
            "dbpassword",
            "jdbcpassword",
            "cookie",
            "setcookie");
    private static final String SENSITIVE_KEY_PATTERN =
            "authorization|proxy[-_]?authorization|api[-_]?key|x[-_]?api[-_]?key|"
                    + "x[-_]?auth[-_]?token|password|passwd|"
                    + "access[-_]?token|refresh[-_]?token|token|secret|client[-_]?secret|"
                    + "database[-_]?password|db[-_]?password|jdbc[-_]?password|"
                    + "cookie|set[-_]?cookie";
    private static final String AUTH_SCHEME_PATTERN =
            "(?:Bearer|Basic|Digest|Token|ApiKey)\\s+[^\\s,;\"'\\}\\]]+";
    private static final Pattern KEY_VALUE_PATTERN = Pattern.compile(
            "(?i)(\"?(?:"
                    + SENSITIVE_KEY_PATTERN
                    + ")\"?\\s*[:=]\\s*)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|"
                    + AUTH_SCHEME_PATTERN
                    + "|"
                    + "[^\\s,;\\}\\]]+)");
    private static final Pattern AUTH_CREDENTIAL_PATTERN = Pattern.compile(
            "(?i)\\b(" + AUTH_SCHEME_PATTERN + ")");
    private static final Pattern BARE_SK_CREDENTIAL_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])sk-[A-Za-z0-9_-]{6,}(?![A-Za-z0-9_-])");
    private static final Pattern AUTHORIZATION_ASSIGNMENT_PATTERN = Pattern.compile(
            "(?i)(\\b(?:proxy[-_]?authorization|authorization)\\b\\s*[:=]\\s*)"
                    + "[^\\r\\n]*");

    private final ObjectMapper objectMapper;
    private final int maxLength;

    public SensitiveJsonSanitizer(ObjectMapper objectMapper) {
        this(objectMapper, DEFAULT_MAX_LENGTH);
    }

    public SensitiveJsonSanitizer(
            ObjectMapper objectMapper,
            int maxLength) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (maxLength <= TRUNCATED.length()) {
            throw new IllegalArgumentException(
                    "maxLength must be greater than the truncation marker");
        }
        this.maxLength = maxLength;
    }

    public String sanitize(String value) {
        String nonNullValue = Objects.requireNonNull(value, "value");
        JsonNode root;
        try {
            root = objectMapper.readTree(nonNullValue);
        }
        catch (JsonProcessingException exception) {
            return nonNullValue.length() > maxLength
                    ? TRUNCATED
                    : sanitizePlainText(nonNullValue);
        }
        if (root == null) {
            return nonNullValue.length() > maxLength
                    ? TRUNCATED
                    : nonNullValue;
        }

        Change change = new Change();
        JsonNode sanitized = sanitizeNode(root, change);
        if (!change.changed) {
            return truncate(nonNullValue);
        }
        return serializeBounded(sanitized);
    }

    public String sanitizePlainText(String value) {
        return truncate(sanitizeText(truncate(Objects.requireNonNull(value, "value"))));
    }

    private JsonNode sanitizeNode(JsonNode node, Change change) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> fieldNames = new ArrayList<>();
            object.fieldNames().forEachRemaining(fieldNames::add);
            for (String fieldName : fieldNames) {
                JsonNode child = object.get(fieldName);
                if (isSensitiveKey(fieldName)) {
                    object.set(fieldName, TextNode.valueOf(REDACTED));
                    change.changed = true;
                }
                else {
                    object.set(fieldName, sanitizeNode(child, change));
                }
            }
            return object;
        }
        if (node.isArray()) {
            ArrayNode array = (ArrayNode) node;
            for (int index = 0; index < array.size(); index++) {
                array.set(index, sanitizeNode(array.get(index), change));
            }
            return array;
        }
        if (node.isTextual()) {
            String sanitized = sanitizeText(node.textValue());
            if (!sanitized.equals(node.textValue())) {
                change.changed = true;
                return TextNode.valueOf(sanitized);
            }
        }
        return node;
    }

    private boolean isSensitiveKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", "");
        return SENSITIVE_KEYS.contains(normalized);
    }

    private String sanitizeText(String value) {
        String authorizationSanitized = AUTHORIZATION_ASSIGNMENT_PATTERN.matcher(value)
                .replaceAll(match -> Matcher.quoteReplacement(
                        match.group(1) + "\"" + REDACTED + "\""));
        String keySanitized = replaceSensitiveAssignments(authorizationSanitized);
        String authCredentialSanitized = AUTH_CREDENTIAL_PATTERN.matcher(keySanitized)
                .replaceAll(Matcher.quoteReplacement(REDACTED));
        return BARE_SK_CREDENTIAL_PATTERN.matcher(authCredentialSanitized)
                .replaceAll(Matcher.quoteReplacement(REDACTED));
    }

    private String replaceSensitiveAssignments(String value) {
        Matcher matcher = KEY_VALUE_PATTERN.matcher(value);
        StringBuffer sanitized = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(
                    sanitized,
                    Matcher.quoteReplacement(matcher.group(1) + "\"" + REDACTED + "\""));
        }
        matcher.appendTail(sanitized);
        return sanitized.toString();
    }

    private String serializeBounded(JsonNode value) {
        BoundedWriter writer = new BoundedWriter(maxLength);
        try {
            objectMapper.writeValue(writer, value);
            return writer.value();
        }
        catch (IOException | RuntimeException exception) {
            return TRUNCATED;
        }
    }

    private String truncate(String value) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - TRUNCATED.length()) + TRUNCATED;
    }

    private static final class BoundedWriter extends Writer {

        private final int maxLength;
        private final StringBuilder output;
        private boolean truncated;

        BoundedWriter(int maxLength) {
            this.maxLength = maxLength;
            this.output = new StringBuilder(Math.min(maxLength, 8_192));
        }

        @Override
        public void write(char[] buffer, int offset, int length) {
            Objects.checkFromIndexSize(offset, length, buffer.length);
            if (length == 0 || truncated) {
                return;
            }
            int accepted = Math.min(length, maxLength - output.length());
            output.append(buffer, offset, accepted);
            if (accepted < length) {
                markTruncated();
            }
        }

        @Override
        public void write(String value, int offset, int length) {
            Objects.requireNonNull(value, "value");
            Objects.checkFromIndexSize(offset, length, value.length());
            if (length == 0 || truncated) {
                return;
            }
            int accepted = Math.min(length, maxLength - output.length());
            output.append(value, offset, offset + accepted);
            if (accepted < length) {
                markTruncated();
            }
        }

        @Override
        public void write(int value) {
            if (truncated) {
                return;
            }
            if (output.length() < maxLength) {
                output.append((char) value);
                return;
            }
            markTruncated();
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        String value() {
            return output.toString();
        }

        private void markTruncated() {
            truncated = true;
            output.setLength(maxLength - TRUNCATED.length());
            output.append(TRUNCATED);
        }
    }

    private static final class Change {

        private boolean changed;
    }
}
