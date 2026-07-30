package com.example.demoscope.common.tool;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class SensitiveJsonSanitizer {

    public static final int DEFAULT_MAX_LENGTH = 200_000;

    private static final String REDACTED = "[REDACTED]";
    private static final String TRUNCATED = "[TRUNCATED]";
    private static final int MAX_NORMALIZED_KEY_LENGTH = 32;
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
    private static final Set<String> AUTHORIZATION_KEYS = Set.of(
            "authorization",
            "proxyauthorization");
    private static final List<String> AUTH_SCHEMES = List.of(
            "Bearer",
            "Basic",
            "Digest",
            "Token",
            "ApiKey");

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
        try (JsonParser parser = objectMapper.getFactory().createParser(nonNullValue)) {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            root = objectMapper.readTree(parser);
            if (root == null || parser.nextToken() != null) {
                return TRUNCATED;
            }
        }
        catch (IOException | RuntimeException exception) {
            return TRUNCATED;
        }

        JsonNode sanitized = sanitizeNode(root);
        return serializeBounded(sanitized);
    }

    public String sanitizePlainText(String value) {
        return sanitizeText(Objects.requireNonNull(value, "value"));
    }

    private JsonNode sanitizeNode(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> fieldNames = new ArrayList<>();
            object.fieldNames().forEachRemaining(fieldNames::add);
            for (String fieldName : fieldNames) {
                JsonNode child = object.get(fieldName);
                if (isSensitiveKey(fieldName)) {
                    object.set(fieldName, TextNode.valueOf(REDACTED));
                }
                else {
                    object.set(fieldName, sanitizeNode(child));
                }
            }
            return object;
        }
        if (node.isArray()) {
            ArrayNode array = (ArrayNode) node;
            for (int index = 0; index < array.size(); index++) {
                array.set(index, sanitizeNode(array.get(index)));
            }
            return array;
        }
        if (node.isTextual()) {
            String sanitized = sanitizeText(node.textValue());
            if (!sanitized.equals(node.textValue())) {
                return TextNode.valueOf(sanitized);
            }
        }
        return node;
    }

    private boolean isSensitiveKey(String key) {
        return SENSITIVE_KEYS.contains(normalizeKey(key, 0, key.length()));
    }

    private String sanitizeText(String value) {
        String bounded = truncate(value);
        StringBuilder sanitized = null;
        int copyFrom = 0;
        int index = 0;
        while (index < bounded.length()) {
            SensitiveAssignment assignment =
                    sensitiveAssignmentAt(bounded, index);
            if (assignment != null) {
                sanitized = outputBuffer(sanitized, bounded.length());
                sanitized.append(bounded, copyFrom, assignment.valueStart());
                sanitized.append('"').append(REDACTED).append('"');
                copyFrom = assignment.valueEnd();
                index = Math.max(assignment.valueEnd(), index + 1);
                continue;
            }

            int credentialEnd = authorizationCredentialEndAt(bounded, index);
            if (credentialEnd >= 0) {
                sanitized = outputBuffer(sanitized, bounded.length());
                sanitized.append(bounded, copyFrom, index).append(REDACTED);
                copyFrom = credentialEnd;
                index = credentialEnd;
                continue;
            }

            int skCredentialEnd = bareSkCredentialEndAt(bounded, index);
            if (skCredentialEnd >= 0) {
                sanitized = outputBuffer(sanitized, bounded.length());
                sanitized.append(bounded, copyFrom, index).append(REDACTED);
                copyFrom = skCredentialEnd;
                index = skCredentialEnd;
                continue;
            }
            index++;
        }
        if (sanitized == null) {
            return bounded;
        }
        sanitized.append(bounded, copyFrom, bounded.length());
        return truncate(sanitized.toString());
    }

    private StringBuilder outputBuffer(StringBuilder output, int inputLength) {
        return output != null
                ? output
                : new StringBuilder(Math.min(maxLength, inputLength));
    }

    private SensitiveAssignment sensitiveAssignmentAt(
            String value,
            int start) {
        if (!isKeyBoundary(value, start)) {
            return null;
        }
        if (start > 0
                && value.charAt(start) == '\\'
                && value.charAt(start - 1) == '\\') {
            return null;
        }

        int cursor = start;
        char quote = 0;
        int openingBackslashes = consecutiveBackslashesAt(value, cursor);
        int openingQuote = cursor + openingBackslashes;
        boolean invalidOpening = false;
        if (openingBackslashes > 0
                && openingQuote < value.length()
                && isQuote(value.charAt(openingQuote))) {
            quote = value.charAt(openingQuote);
            invalidOpening = !isRepeatedEscapeLevel(openingBackslashes);
            cursor = openingQuote + 1;
        }
        else if (isQuote(value.charAt(cursor))) {
            quote = value.charAt(cursor);
            openingBackslashes = 0;
            cursor++;
        }
        else {
            openingBackslashes = 0;
        }

        int keyStart = cursor;
        while (cursor < value.length()
                && isKeyCharacter(value.charAt(cursor))
                && cursor - keyStart <= 64) {
            cursor++;
        }
        if (cursor == keyStart || cursor - keyStart > 64) {
            return null;
        }
        String normalizedKey = normalizeKey(value, keyStart, cursor);
        if (!SENSITIVE_KEYS.contains(normalizedKey)) {
            return null;
        }

        if (quote != 0) {
            if (invalidOpening) {
                return failClosedAssignment(start, value.length());
            }
            int closingBackslashes =
                    consecutiveBackslashesAt(value, cursor);
            int closingQuote = cursor + closingBackslashes;
            if (closingQuote >= value.length()
                    || value.charAt(closingQuote) != quote
                    || !closesRepeatedlyEscapedQuote(
                            closingBackslashes,
                            openingBackslashes)) {
                return failClosedAssignment(start, value.length());
            }
            cursor = closingQuote + 1;
        }
        while (cursor < value.length()
                && Character.isWhitespace(value.charAt(cursor))) {
            cursor++;
        }
        if (cursor >= value.length()
                || (value.charAt(cursor) != ':'
                && value.charAt(cursor) != '=')) {
            return null;
        }
        cursor++;
        while (cursor < value.length()
                && Character.isWhitespace(value.charAt(cursor))) {
            cursor++;
        }

        int valueEnd = sensitiveValueEnd(
                value,
                cursor,
                AUTHORIZATION_KEYS.contains(normalizedKey));
        return new SensitiveAssignment(cursor, valueEnd);
    }

    private int sensitiveValueEnd(
            String value,
            int start,
            boolean authorization) {
        if (authorization) {
            int cursor = start;
            while (cursor < value.length()
                    && value.charAt(cursor) != '\r'
                    && value.charAt(cursor) != '\n') {
                cursor++;
            }
            return cursor;
        }
        if (start >= value.length()) {
            return start;
        }

        char first = value.charAt(start);
        if (isQuote(first)) {
            return quotedValueEnd(value, start + 1, first);
        }
        int openingBackslashes = consecutiveBackslashesAt(value, start);
        int openingQuote = start + openingBackslashes;
        if (openingBackslashes > 0
                && openingQuote < value.length()
                && isQuote(value.charAt(openingQuote))) {
            if (!isRepeatedEscapeLevel(openingBackslashes)) {
                return value.length();
            }
            return escapedQuotedValueEnd(
                    value,
                    openingQuote + 1,
                    value.charAt(openingQuote),
                    openingBackslashes);
        }

        int credentialEnd = authorizationCredentialEndAt(value, start);
        if (credentialEnd >= 0) {
            return credentialEnd;
        }

        int cursor = start;
        while (cursor < value.length()
                && !isAssignmentValueDelimiter(value.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    private int quotedValueEnd(String value, int start, char quote) {
        boolean escaped = false;
        for (int cursor = start; cursor < value.length(); cursor++) {
            char current = value.charAt(cursor);
            if (escaped) {
                escaped = false;
            }
            else if (current == '\\') {
                escaped = true;
            }
            else if (current == quote) {
                return cursor + 1;
            }
        }
        return value.length();
    }

    private int escapedQuotedValueEnd(
            String value,
            int start,
            char quote,
            int openingBackslashes) {
        int consecutiveBackslashes = 0;
        for (int cursor = start; cursor < value.length(); cursor++) {
            char current = value.charAt(cursor);
            if (current == '\\') {
                consecutiveBackslashes++;
                continue;
            }
            if (current == quote
                    && closesRepeatedlyEscapedQuote(
                            consecutiveBackslashes,
                            openingBackslashes)) {
                return cursor + 1;
            }
            consecutiveBackslashes = 0;
        }
        return value.length();
    }

    private int consecutiveBackslashesAt(String value, int start) {
        int cursor = start;
        while (cursor < value.length() && value.charAt(cursor) == '\\') {
            cursor++;
        }
        return cursor - start;
    }

    private boolean isRepeatedEscapeLevel(int backslashCount) {
        return (backslashCount & (backslashCount + 1)) == 0;
    }

    private boolean closesRepeatedlyEscapedQuote(
            int closingBackslashes,
            int openingBackslashes) {
        int escapePeriod = 2 * (openingBackslashes + 1);
        return closingBackslashes % escapePeriod == openingBackslashes;
    }

    private SensitiveAssignment failClosedAssignment(
            int start,
            int end) {
        return new SensitiveAssignment(start, end);
    }

    private int authorizationCredentialEndAt(String value, int start) {
        if (!isCredentialBoundary(value, start)) {
            return -1;
        }
        for (String scheme : AUTH_SCHEMES) {
            if (!value.regionMatches(
                    true,
                    start,
                    scheme,
                    0,
                    scheme.length())) {
                continue;
            }
            int cursor = start + scheme.length();
            if (cursor >= value.length()
                    || !Character.isWhitespace(value.charAt(cursor))) {
                continue;
            }
            while (cursor < value.length()
                    && Character.isWhitespace(value.charAt(cursor))) {
                cursor++;
            }
            int credentialStart = cursor;
            while (cursor < value.length()
                    && !isAuthorizationCredentialDelimiter(
                    value.charAt(cursor))) {
                cursor++;
            }
            if (cursor > credentialStart) {
                return cursor;
            }
        }
        return -1;
    }

    private int bareSkCredentialEndAt(String value, int start) {
        if (!isCredentialBoundary(value, start)
                || start + 3 > value.length()
                || value.charAt(start) != 's'
                || value.charAt(start + 1) != 'k'
                || value.charAt(start + 2) != '-') {
            return -1;
        }
        int cursor = start + 3;
        while (cursor < value.length()
                && isCredentialCharacter(value.charAt(cursor))) {
            cursor++;
        }
        return cursor - (start + 3) >= 6 ? cursor : -1;
    }

    private boolean isKeyBoundary(String value, int index) {
        return index == 0 || !isKeyCharacter(value.charAt(index - 1));
    }

    private boolean isCredentialBoundary(String value, int index) {
        return index == 0 || !isCredentialCharacter(value.charAt(index - 1));
    }

    private boolean isKeyCharacter(char value) {
        return value >= 'a' && value <= 'z'
                || value >= 'A' && value <= 'Z'
                || value >= '0' && value <= '9'
                || value == '_'
                || value == '-';
    }

    private boolean isCredentialCharacter(char value) {
        return isKeyCharacter(value);
    }

    private boolean isQuote(char value) {
        return value == '"' || value == '\'';
    }

    private boolean isAssignmentValueDelimiter(char value) {
        return Character.isWhitespace(value)
                || value == ','
                || value == ';'
                || value == '}'
                || value == ']';
    }

    private boolean isAuthorizationCredentialDelimiter(char value) {
        return Character.isWhitespace(value)
                || value == ','
                || value == ';'
                || value == '"'
                || value == '\''
                || value == '}'
                || value == ']';
    }

    private String normalizeKey(String value, int start, int end) {
        StringBuilder normalized = new StringBuilder(
                Math.min(MAX_NORMALIZED_KEY_LENGTH, end - start));
        for (int index = start; index < end; index++) {
            char current = value.charAt(index);
            boolean normalizedCharacter =
                    current >= 'A' && current <= 'Z'
                            || current >= 'a' && current <= 'z'
                            || current >= '0' && current <= '9';
            if (!normalizedCharacter) {
                continue;
            }
            if (normalized.length() == MAX_NORMALIZED_KEY_LENGTH) {
                return "";
            }
            if (current >= 'A' && current <= 'Z') {
                normalized.append((char) (current + ('a' - 'A')));
            }
            else {
                normalized.append(current);
            }
        }
        return normalized.toString();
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

    private record SensitiveAssignment(int valueStart, int valueEnd) {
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

}
