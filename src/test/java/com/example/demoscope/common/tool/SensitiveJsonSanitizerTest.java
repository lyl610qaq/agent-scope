package com.example.demoscope.common.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    void conservativelySanitizesMalformedBodies() {
        SensitiveJsonSanitizer sanitizer = new SensitiveJsonSanitizer(
                OBJECT_MAPPER,
                200_000);

        String sanitized = sanitizer.sanitize(
                "gateway Authorization: Bearer bearer-secret, token=token-secret {");

        assertThat(sanitized)
                .contains("[REDACTED]")
                .doesNotContain("bearer-secret")
                .doesNotContain("token-secret");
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
}
