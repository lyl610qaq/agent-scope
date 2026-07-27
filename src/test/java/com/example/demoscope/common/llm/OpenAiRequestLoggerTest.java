package com.example.demoscope.common.llm;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OpenAiRequestLoggerTest {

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
                "--url http://127.0.0.1:11434/v1/chat/completions"));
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
                        + "\"message\":\"safe\"}");

        assertTrue(preview.contains(
                "MODEL_REQUEST purpose=LONG_TERM_MEMORY_EXTRACTION "
                        + "transport=HTTP stream=false model=model tools=0"));
        assertTrue(preview.contains(
                "--url https://api.siliconflow.cn/v1/chat/completions"));
        assertTrue(preview.contains("Authorization: Bearer sk-1...cdef"));
        assertFalse(preview.contains("sk-1234567890abcdef"));
        assertFalse(preview.contains("secret-token"));
        assertFalse(preview.contains("hunter2"));
        assertTrue(preview.contains("\"token\":\"[REDACTED]\""));
        assertTrue(preview.contains("\"password\":\"[REDACTED]\""));
        assertTrue(preview.contains("\"message\":\"safe\""));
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
}
