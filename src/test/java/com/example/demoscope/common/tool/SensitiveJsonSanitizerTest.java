package com.example.demoscope.common.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SensitiveJsonSanitizerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void recursivelyRedactsSensitiveKeysAndSensitiveStringPatterns() throws Exception {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);
        String input = """
                {
                  "safe": "unchanged",
                  "Authorization": "Bearer stored-secret",
                  "nested": {
                    "api_key": "api-secret",
                    "items": [
                      {"password": "password-secret"},
                      "gateway token=message-secret"
                    ]
                  }
                }
                """;

        String sanitized = sanitizer.sanitize(input);
        JsonNode root = OBJECT_MAPPER.readTree(sanitized);

        assertThat(root.path("safe").asText()).isEqualTo("unchanged");
        assertThat(root.path("Authorization").asText()).isEqualTo("[REDACTED]");
        assertThat(root.path("nested").path("api_key").asText())
                .isEqualTo("[REDACTED]");
        assertThat(root.path("nested").path("items").get(0).path("password").asText())
                .isEqualTo("[REDACTED]");
        assertThat(root.path("nested").path("items").get(1).asText())
                .doesNotContain("message-secret")
                .contains("[REDACTED]");
        assertThat(sanitized)
                .doesNotContain("stored-secret")
                .doesNotContain("api-secret")
                .doesNotContain("password-secret")
                .doesNotContain("message-secret");
    }

    @Test
    void failsClosedForShortMalformedBodies() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);

        String sanitized = sanitizer.sanitize(
                "gateway Authorization: Bearer bearer-secret, token=token-secret {");

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain("bearer-secret")
                .doesNotContain("token-secret");
    }

    @Test
    void failsClosedForJsonWithTrailingContent() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "{} password=hunter2 "
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = sanitizer.sanitize(input);

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain("hunter2");
    }

    @Test
    void failsClosedForSecondRootToken() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);

        String sanitized = sanitizer.sanitize(
                "{\"safe\":true} {\"password\":\"hunter2\"}");

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain("hunter2");
    }

    @Test
    void failsClosedForDuplicateJsonKeys() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = """
                {"password":"hunter2","password":"safe"}
                """.strip();

        String sanitized = sanitizer.sanitize(input);

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain("hunter2");
    }

    @Test
    void failsClosedForShortMalformedNestedSensitiveJson() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "{\"payload\":\"{\\\"password\\\":\\\"hunter2\\\","
                + "\\\"token\\\":\\\"token-secret\\\","
                + "\\\"note\\\":\\\"sk-live-secret\\\"}\"";

        String sanitized = sanitizer.sanitize(input);

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain(
                        "hunter2",
                        "token-secret",
                        "sk-live-secret");
    }

    @Test
    void leavesSafeJsonUntouchedAndTruncatesWithoutRetainingTheRemainder() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                64);
        String safe = "{\"query\":\"Spring WebSocket\",\"count\":2}";

        assertThat(sanitizer.sanitize(safe)).isEqualTo(safe);

        String tailSecret = "tail-must-not-remain";
        String truncated = sanitizer.sanitize("x".repeat(100) + tailSecret);
        assertThat(truncated)
                .hasSizeLessThanOrEqualTo(64)
                .endsWith("[TRUNCATED]")
                .doesNotContain(tailSecret);
    }

    @Test
    void serializesValidatedSafeJsonInsteadOfReturningOriginalText() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);
        String input = """
                {
                  "safe": "value"
                }
                """;

        assertThat(sanitizer.sanitize(input))
                .isEqualTo("{\"safe\":\"value\"}");
    }

    @Test
    void sanitizesPlainAuditTextAndDatabasePasswordAliases() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);

        String text = sanitizer.sanitizePlainText(
                "query token=query-secret database_password=db-secret");
        String json = sanitizer.sanitize(
                "{\"db_password\":\"db-secret\",\"jdbc-password\":\"jdbc-secret\"}");

        assertThat(text)
                .contains("[REDACTED]")
                .doesNotContain("query-secret")
                .doesNotContain("db-secret");
        assertThat(json)
                .doesNotContain("db-secret")
                .doesNotContain("jdbc-secret");
    }

    @Test
    void redactsAuthorizationVariantsAndEscapedQuotedAssignments() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);

        String text = sanitizer.sanitizePlainText(
                "Authorization: Basic dXNlcjpwYXNz "
                        + "password=\"prefix\\\"LEAK-SUFFIX\"");
        String digest = sanitizer.sanitizePlainText(
                "Authorization: Digest username=\"Mufasa\", nonce=\"secret-nonce\"");
        String json = sanitizer.sanitize("""
                {
                  "x-auth-token": "token-secret",
                  "Proxy-Authorization": "Basic proxy-secret"
                }
                """);

        assertThat(text)
                .doesNotContain("dXNlcjpwYXNz")
                .doesNotContain("LEAK-SUFFIX")
                .contains("[REDACTED]");
        assertThat(digest)
                .doesNotContain("Mufasa")
                .doesNotContain("secret-nonce")
                .contains("[REDACTED]");
        assertThat(json)
                .doesNotContain("token-secret")
                .doesNotContain("proxy-secret");
    }

    @Test
    void redactsBareSkCredentialsInsideJsonStrings() throws Exception {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);

        String sanitized = sanitizer.sanitize("""
                {
                  "message": "use sk-live-secret",
                  "tool": {"description": "call with sk-tool_secret-123"}
                }
                """);
        JsonNode root = OBJECT_MAPPER.readTree(sanitized);

        assertThat(root.path("message").asText()).isEqualTo("use [REDACTED]");
        assertThat(root.path("tool").path("description").asText())
                .isEqualTo("call with [REDACTED]");
        assertThat(sanitized)
                .doesNotContain("sk-live-secret")
                .doesNotContain("sk-tool_secret-123");
    }

    @Test
    void leavesShortSkLabelsUntouched() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);
        String safe = "{\"message\":\"use sk-demo as a label\"}";

        assertThat(sanitizer.sanitize(safe)).isEqualTo(safe);
    }

    @Test
    void sanitizesValidJsonBeforeBoundingSerializedOutput() throws Exception {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String nestedJson = """
                {"password":"hunter2","token":"token-secret","note":"use sk-live-secret"}
                """.strip();
        var inputNode = OBJECT_MAPPER.createObjectNode();
        inputNode.put("payload", nestedJson);
        inputNode.put(
                "padding",
                "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH));
        String input = OBJECT_MAPPER.writeValueAsString(inputNode);

        String sanitized = sanitizer.sanitize(input);

        assertThat(input.length())
                .isGreaterThan(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);
        assertThat(sanitized)
                .hasSizeLessThanOrEqualTo(
                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH)
                .endsWith("[TRUNCATED]")
                .contains("[REDACTED]")
                .doesNotContain(
                        "hunter2",
                        "token-secret",
                        "sk-live-secret");
    }

    @Test
    void failsClosedForUnparseableInputOverTheLengthLimit() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "{\"payload\":\"{\\\"password\\\":\\\"hunter2\\\","
                + "\\\"token\\\":\\\"token-secret\\\","
                + "\\\"note\\\":\\\"sk-live-secret\\\"}\""
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = sanitizer.sanitize(input);

        assertThat(sanitized)
                .isEqualTo("[TRUNCATED]")
                .doesNotContain(
                        "hunter2",
                        "token-secret",
                        "sk-live-secret");
    }

    @Test
    void sanitizesLongUnclosedDoubleQuotedAssignmentWithoutThrowing() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "password=\"prefix TOPSECRET "
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitizePlainText(input));

        assertBoundedAndRedacted(sanitized, "prefix", "TOPSECRET");
    }

    @Test
    void sanitizesLongEscapedUnclosedDoubleQuotedAssignmentWithoutThrowing() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "password=\\\"prefix TOPSECRET "
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitizePlainText(input));

        assertBoundedAndRedacted(sanitized, "prefix", "TOPSECRET");
    }

    @Test
    void sanitizesLongUnclosedSingleQuotedAssignmentWithoutThrowing() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "token='prefix TOPSECRET "
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitizePlainText(input));

        assertBoundedAndRedacted(sanitized, "prefix", "TOPSECRET");
    }

    @Test
    void sanitizesLongAuthorizationCredentialWithoutThrowing() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "Authorization: Bearer TOPSECRET"
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitizePlainText(input));

        assertBoundedAndRedacted(sanitized, "Bearer", "TOPSECRET");
    }

    @Test
    void sanitizesLongBareSkCredentialWithoutThrowing() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "use sk-live-"
                + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitizePlainText(input));

        assertBoundedAndRedacted(sanitized, "sk-live-");
    }

    @Test
    void sanitizesLongSensitiveTextNodesInValidJsonWithoutThrowing()
            throws Exception {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        var input = OBJECT_MAPPER.createArrayNode()
                .add("password=\"prefix TOPSECRET "
                        + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH))
                .add("token='prefix TOPSECRET "
                        + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH))
                .add("Authorization: Bearer TOPSECRET"
                        + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH))
                .add("use sk-live-"
                        + "x".repeat(SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH));

        String sanitized = assertDoesNotThrow(
                () -> sanitizer.sanitize(OBJECT_MAPPER.writeValueAsString(input)));

        assertBoundedAndRedacted(
                sanitized,
                "prefix",
                "TOPSECRET",
                "Bearer",
                "sk-live-");
    }

    @Test
    void sanitizesEscapedDoubleQuotedValueAcrossStructuralCharacters() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "password=\\\"SECRET_A,SECRET_B;{SECRET_C}[value]\\\""
                + ", safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]", "safe=VISIBLE")
                .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
    }

    @Test
    void sanitizesEscapedSingleQuotedValueAcrossStructuralCharacters() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "token=\\'SECRET_A,SECRET_B;{SECRET_C}[value]\\'"
                + ", safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]", "safe=VISIBLE")
                .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
    }

    @Test
    void distinguishesNestedAndClosingEscapedDoubleQuotes() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "password=\\\"SECRET_A"
                + "\\".repeat(3)
                + "\"SECRET_B,;{SECRET_C}[value]"
                + "\\".repeat(5)
                + "\", safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]", "safe=VISIBLE")
                .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
    }

    @Test
    void distinguishesNestedAndClosingEscapedSingleQuotes() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "token=\\'SECRET_A"
                + "\\".repeat(3)
                + "'SECRET_B,;{SECRET_C}[value]"
                + "\\".repeat(5)
                + "', safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]", "safe=VISIBLE")
                .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
    }

    @Test
    void onlyModFourOneBackslashRunsEndEscapedDoubleQuotedValues() {
        assertEscapedQuoteBackslashTable("password", '"');
    }

    @Test
    void onlyModFourOneBackslashRunsEndEscapedSingleQuotedValues() {
        assertEscapedQuoteBackslashTable("token", '\'');
    }

    @Test
    void sanitizesRepeatedlyEscapedDoubleQuotedValues() {
        assertRepeatedlyEscapedQuoteLevels("password", '"');
    }

    @Test
    void sanitizesRepeatedlyEscapedSingleQuotedValues() {
        assertRepeatedlyEscapedQuoteLevels("token", '\'');
    }

    @Test
    void sanitizesRepeatedlyEscapedDoubleQuotedKeys() {
        assertRepeatedlyEscapedQuotedKeyLevels('"');
    }

    @Test
    void sanitizesRepeatedlyEscapedSingleQuotedKeys() {
        assertRepeatedlyEscapedQuotedKeyLevels('\'');
    }

    @Test
    void consumesInvalidOrMismatchedEscapedSensitiveKeys() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        for (char quote : new char[] {'"', '\''}) {
            for (int backslashCount : new int[] {2, 4, 5, 6}) {
                String input = "\\".repeat(backslashCount)
                        + quote
                        + "password"
                        + "\\".repeat(backslashCount)
                        + quote
                        + ":SECRET_A, safe=VISIBLE";

                assertThat(sanitizer.sanitizePlainText(input))
                        .as("invalid opening level %s", backslashCount)
                        .contains("[REDACTED]")
                        .doesNotContain("SECRET_A", "safe=VISIBLE");
            }

            String mismatched = "\\".repeat(3)
                    + quote
                    + "password\\"
                    + quote
                    + ":SECRET_B, safe=VISIBLE";
            assertThat(sanitizer.sanitizePlainText(mismatched))
                    .as("mismatched closing level for quote %s", quote)
                    .contains("[REDACTED]")
                    .doesNotContain("SECRET_B", "safe=VISIBLE");
        }
    }

    @Test
    void scansLongBackslashRunsWithinLinearTime() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "\\".repeat(
                SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH);

        String sanitized = assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> sanitizer.sanitizePlainText(input));

        assertThat(sanitized).isEqualTo(input);
    }

    @Test
    void consumesAmbiguousEscapedOpeningsToTheBoundedEnd() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        for (char quote : new char[] {'"', '\''}) {
            for (int backslashCount : new int[] {2, 4, 5, 6}) {
                String input = "password="
                        + "\\".repeat(backslashCount)
                        + quote
                        + "SECRET_A,SECRET_B"
                        + quote
                        + ", safe=VISIBLE";

                String sanitized = sanitizer.sanitizePlainText(input);

                assertThat(sanitized)
                        .as("quote %s, opening backslashes %s",
                                quote, backslashCount)
                        .contains("[REDACTED]")
                        .doesNotContain(
                                "SECRET_A",
                                "SECRET_B",
                                "safe=VISIBLE");
            }
        }
    }

    @Test
    void consumesUnclosedEscapedDoubleQuotedValueToTheBoundedEnd() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "password=\\\"SECRET_A,SECRET_B;{SECRET_C}[value]"
                + " safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]")
                .doesNotContain(
                        "SECRET_A",
                        "SECRET_B",
                        "SECRET_C",
                        "safe=VISIBLE");
    }

    @Test
    void consumesUnclosedEscapedSingleQuotedValueToTheBoundedEnd() {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        String input = "token=\\'SECRET_A,SECRET_B;{SECRET_C}[value]"
                + " safe=VISIBLE";

        String sanitized = sanitizer.sanitizePlainText(input);

        assertThat(sanitized)
                .contains("[REDACTED]")
                .doesNotContain(
                        "SECRET_A",
                        "SECRET_B",
                        "SECRET_C",
                        "safe=VISIBLE");
    }

    private static void assertBoundedAndRedacted(
            String value,
            String... sensitiveValues) {
        assertThat(value)
                .hasSizeLessThanOrEqualTo(
                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH)
                .contains("[REDACTED]")
                .doesNotContain(sensitiveValues);
    }

    private static void assertEscapedQuoteBackslashTable(
            String key,
            char quote) {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        for (int backslashCount = 0; backslashCount <= 7; backslashCount++) {
            String input = key + "=\\" + quote + "SECRET_A"
                    + "\\".repeat(backslashCount)
                    + quote
                    + "AFTER_CANDIDATE,;{}[]"
                    + "\\"
                    + quote
                    + ", safe=VISIBLE";

            String sanitized = sanitizer.sanitizePlainText(input);

            assertThat(sanitized)
                    .as("backslash count %s", backslashCount)
                    .contains("[REDACTED]", "safe=VISIBLE")
                    .doesNotContain("SECRET_A");
            if (backslashCount % 4 == 1) {
                assertThat(sanitized)
                        .as("backslash count %s ends the value", backslashCount)
                        .contains("AFTER_CANDIDATE");
            }
            else {
                assertThat(sanitized)
                        .as("backslash count %s remains value content", backslashCount)
                        .doesNotContain("AFTER_CANDIDATE");
            }
        }
    }

    private static void assertRepeatedlyEscapedQuoteLevels(
            String key,
            char quote) {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        for (int depth = 0; depth <= 3; depth++) {
            int backslashCount = (1 << depth) - 1;
            String input = key + "="
                    + "\\".repeat(backslashCount)
                    + quote
                    + "SECRET_A,SECRET_B;{SECRET_C}[value]"
                    + "\\".repeat(backslashCount)
                    + quote
                    + ", safe=VISIBLE";

            String sanitized = sanitizer.sanitizePlainText(input);

            assertThat(sanitized)
                    .as("escape depth %s", depth)
                    .contains("[REDACTED]", "safe=VISIBLE")
                    .doesNotContain("SECRET_A", "SECRET_B", "SECRET_C");
        }
    }

    private static void assertRepeatedlyEscapedQuotedKeyLevels(char quote) {
        SensitiveJsonSanitizer sanitizer =
                new SensitiveJsonSanitizer(OBJECT_MAPPER);
        for (int depth = 0; depth <= 3; depth++) {
            int backslashCount = (1 << depth) - 1;
            String escapedQuote = "\\".repeat(backslashCount) + quote;
            String input = escapedQuote
                    + "password"
                    + escapedQuote
                    + ":"
                    + escapedQuote
                    + "SECRET_A,SECRET_B"
                    + escapedQuote
                    + ", safe=VISIBLE";

            String sanitized = sanitizer.sanitizePlainText(input);

            assertThat(sanitized)
                    .as("key escape depth %s", depth)
                    .contains("[REDACTED]", "safe=VISIBLE")
                    .doesNotContain("SECRET_A", "SECRET_B");
        }
    }
}
