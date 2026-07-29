package com.example.demoscope.common.llm;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class OpenAiRequestLoggerTest {

    private static final String UNSAFE_MODEL_NAME =
            "model name=sk-live-model-secret\r\nforged=true"
                    + "\u0000\u001b\u0085\u2028\u2029"
                    + "x".repeat(2_000);

    @Test
    void requestPreviewLabelsPurposeTransportAndActualBody() {
        OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();
        String requestBody = """
                {"model":"qwen3:8b","stream":true,"messages":[{"role":"system","content":"real system"},{"role":"user","content":"real user"}],"tools":[{"type":"function"}]}
                """.strip();

        String preview = requestLogger.buildRequestPreview(
                ModelCallPurpose.CHAT_RESPONSE,
                "ollama",
                "http://127.0.0.1:11434/v1/chat/completions",
                "qwen3:8b",
                true,
                1,
                requestBody);

        assertTrue(preview.contains(
                "MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP "
                        + "stream=true model=qwen3:8b tools=1"));
        assertTrue(preview.contains(
                "--url 'http://127.0.0.1:11434/v1/chat/completions'"));
        assertTrue(preview.contains("-H 'Content-Type: application/json'"));
        assertTrue(preview.contains("\"content\":\"real system\""));
        assertTrue(preview.contains("\"content\":\"real user\""));
        assertTrue(preview.contains("-d '" + requestBody + "'"));
        assertFalse(preview.contains(
                "\"content\":\"You are a helpful AI assistant.\""));
    }

    @Test
    void requestPreviewMasksApiKeyAndSensitiveBodyFields() {
        OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

        String preview = requestLogger.buildRequestPreview(
                ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
                "sk-1234567890abcdef",
                "https://api.siliconflow.cn/v1/chat/completions",
                "model",
                false,
                0,
                "{\"token\":\"secret-token\",\"password\":\"hunter2\","
                        + "\"message\":\"safe\","
                        + "\"messages\":[{\"role\":\"user\","
                        + "\"content\":\"use sk-live-secret\"}],"
                        + "\"tools\":[{\"function\":{\"description\":"
                        + "\"call with sk-tool_secret-123\"}}]}");

        assertTrue(preview.contains(
                "MODEL_REQUEST purpose=LONG_TERM_MEMORY_EXTRACTION "
                        + "transport=HTTP stream=false model=model tools=0"));
        assertTrue(preview.contains(
                "--url 'https://api.siliconflow.cn/v1/chat/completions'"));
        assertTrue(preview.contains(
                "-H 'Authorization: Bearer sk-1...cdef'"));
        assertFalse(preview.contains("sk-1234567890abcdef"));
        assertFalse(preview.contains("secret-token"));
        assertFalse(preview.contains("hunter2"));
        assertFalse(preview.contains("sk-live-secret"));
        assertFalse(preview.contains("sk-tool_secret-123"));
        assertTrue(preview.contains("\"token\":\"[REDACTED]\""));
        assertTrue(preview.contains("\"password\":\"[REDACTED]\""));
        assertTrue(preview.contains("\"message\":\"safe\""));
    }

    @Test
    void requestPreviewShellQuotesDynamicCurlArguments() {
        OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();
        String requestBody =
                "{\"messages\":[{\"content\":\"Bob's answer\"}]}";

        String preview = requestLogger.buildRequestPreview(
                ModelCallPurpose.CHAT_RESPONSE,
                "sk-1234567890abcdef",
                "https://example.invalid/v1/chat/completions?x=1&y=2",
                "model",
                false,
                0,
                requestBody);

        assertTrue(preview.contains(
                "--url 'https://example.invalid/v1/chat/completions?x=1&y=2'"));
        assertTrue(preview.contains("-H 'Content-Type: application/json'"));
        assertTrue(preview.contains(
                "-H 'Authorization: Bearer sk-1...cdef'"));
        assertTrue(preview.contains(
                "-d '{\"messages\":[{\"content\":\"Bob'\"'\"'s answer\"}]}'"));
        assertFalse(preview.contains(
                "--url https://example.invalid/v1/chat/completions?x=1&y=2"));
        assertFalse(preview.contains("\"content\":\"Bob's answer\""));
    }

    @Test
    void requestPreviewEncodesUnsafeModelNameAsBoundedSingleLineField() {
        OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

        String preview = requestLogger.buildRequestPreview(
                ModelCallPurpose.CHAT_RESPONSE,
                "test-api-key",
                "https://example.invalid/v1/chat/completions",
                UNSAFE_MODEL_NAME,
                false,
                0,
                "{\"messages\":[{\"content\":\"safe\"}]}");
        String header = preview.lines().findFirst().orElseThrow();

        assertTrue(header.startsWith(
                "MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP "
                        + "stream=false model=\""));
        assertTrue(header.endsWith("\" tools=0"));
        assertTrue(header.contains("[REDACTED]"));
        assertTrue(header.contains("[TRUNCATED]"));
        assertTrue(header.contains(
                "\\r\\nforged=true\\u0000\\u001B\\u0085\\u2028\\u2029"));
        assertFalse(header.contains("sk-live-model-secret"));
        assertSafeBoundedLogLine(header);
    }

    @Test
    void failureWarningEncodesUnsafeModelNameAsBoundedSingleLineField() {
        Logger logger = (Logger) LoggerFactory.getLogger(OpenAiRequestLogger.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

            requestLogger.logModelRequest(
                    "test-api-key",
                    "https://example.invalid/v1/chat/completions",
                    UNSAFE_MODEL_NAME,
                    false,
                    0,
                    null);

            String warning = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .findFirst()
                    .orElseThrow()
                    .getFormattedMessage();
            assertTrue(warning.startsWith(
                    "MODEL_REQUEST_LOG_FAILED purpose=UNSPECIFIED "
                            + "stream=false model=\""));
            assertTrue(warning.endsWith("\""));
            assertTrue(warning.contains("[REDACTED]"));
            assertTrue(warning.contains("[TRUNCATED]"));
            assertTrue(warning.contains(
                    "\\r\\nforged=true\\u0000\\u001B\\u0085\\u2028\\u2029"));
            assertFalse(warning.contains("sk-live-model-secret"));
            assertSafeBoundedLogLine(warning);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void loggingFailureDoesNotEscape() {
        OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

        assertDoesNotThrow(() -> requestLogger.logModelRequest(
                "test-api-key",
                "https://example.invalid/v1/chat/completions",
                "model",
                false,
                0,
                null));
    }

    @Test
    void warningAppenderFailureDoesNotEscape() {
        Logger logger = (Logger) LoggerFactory.getLogger(OpenAiRequestLogger.class);
        ThrowingAppender throwingAppender = new ThrowingAppender();
        logger.addAppender(throwingAppender);
        try {
            OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

            assertDoesNotThrow(() -> requestLogger.logModelRequest(
                    "test-api-key",
                    "https://example.invalid/v1/chat/completions",
                    "model",
                    false,
                    0,
                    null));
        } finally {
            logger.detachAppender(throwingAppender);
        }
    }

    @Test
    void longUnclosedSensitiveValueDoesNotEscapeOrLeakThroughLogging() {
        Logger logger = (Logger) LoggerFactory.getLogger(OpenAiRequestLogger.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();
            String requestBody =
                    "{\"messages\":[{\"content\":\"password=\\\"prefix TOPSECRET "
                            + "x".repeat(200_000)
                            + "\"}]}";

            assertDoesNotThrow(() -> requestLogger.logModelRequest(
                    "test-api-key",
                    "https://example.invalid/v1/chat/completions",
                    "model",
                    false,
                    0,
                    requestBody));

            String message = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.INFO)
                    .findFirst()
                    .orElseThrow()
                    .getFormattedMessage();
            assertTrue(message.contains("[REDACTED]"));
            assertFalse(message.contains("TOPSECRET"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private static final class ThrowingAppender
            extends AppenderBase<ILoggingEvent> {

        @Override
        public void doAppend(ILoggingEvent eventObject) {
            throw new IllegalStateException("appender failed");
        }

        @Override
        protected void append(ILoggingEvent eventObject) {
        }
    }

    private static void assertSafeBoundedLogLine(String value) {
        assertTrue(value.length() <= 1_200);
        assertTrue(value.codePoints().noneMatch(codePoint ->
                Character.isISOControl(codePoint)
                        || codePoint == 0x0085
                        || codePoint == 0x2028
                        || codePoint == 0x2029));
    }
}
