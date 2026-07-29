package com.example.demoscope.common.llm;

import com.example.demoscope.common.tool.SensitiveJsonSanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class OpenAiRequestLogger {

    private static final Logger log = LoggerFactory.getLogger(OpenAiRequestLogger.class);
    private static final int MAX_STRUCTURED_FIELD_LENGTH = 1_024;
    private static final String TRUNCATED = "[TRUNCATED]";
    private final SensitiveJsonSanitizer sanitizer =
            new SensitiveJsonSanitizer(new ObjectMapper());

    public void logModelRequest(
            String apiKey,
            String completionsUrl,
            String modelName,
            boolean stream,
            int toolCount,
            String requestBody) {
        try {
            log.info("{}",
                    buildRequestPreview(
                            ModelCallPurposeContextHolder.current(),
                            apiKey,
                            completionsUrl,
                            modelName,
                            stream,
                            toolCount,
                            requestBody));
        }
        catch (RuntimeException exception) {
            try {
                log.warn(
                        "MODEL_REQUEST_LOG_FAILED purpose={} stream={} model={}",
                        ModelCallPurposeContextHolder.current(),
                        stream,
                        structuredModelName(modelName));
            }
            catch (RuntimeException ignored) {
                // Request logging must never affect the model call.
            }
        }
    }

    String buildRequestPreview(
            ModelCallPurpose purpose,
            String apiKey,
            String completionsUrl,
            String modelName,
            boolean stream,
            int toolCount,
            String requestBody) {
        return """
                MODEL_REQUEST purpose=%s transport=HTTP stream=%s model=%s tools=%d
                curl --request POST \\
                  --url %s \\
                  -H %s \\
                  -H %s \\
                  -d %s
                """.formatted(
                purpose,
                stream,
                structuredModelName(modelName),
                toolCount,
                shellQuote(completionsUrl),
                shellQuote("Content-Type: application/json"),
                shellQuote("Authorization: Bearer " + maskApiKey(apiKey)),
                shellQuote(sanitizer.sanitize(requestBody)));
    }

    private String structuredModelName(String value) {
        String sanitized = sanitizer.sanitizePlainText(
                value == null ? "null" : value);
        return encodeLogValue(
                sanitized,
                requiresStructuredLogQuoting(sanitized));
    }

    private boolean requiresStructuredLogQuoting(String value) {
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            if (requiresLogEscape(codePoint)
                    || Character.isWhitespace(codePoint)
                    || codePoint == '='
                    || codePoint == '"'
                    || codePoint == '\\') {
                return true;
            }
            index += Character.charCount(codePoint);
        }
        return false;
    }

    private String encodeLogValue(String value, boolean quoted) {
        int encodedLength = quoted ? 2 : 0;
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            encodedLength += encodedCodePointLength(codePoint, quoted);
            index += Character.charCount(codePoint);
        }

        boolean truncated = encodedLength > MAX_STRUCTURED_FIELD_LENGTH;
        String source = truncated && value.endsWith(TRUNCATED)
                ? value.substring(0, value.length() - TRUNCATED.length())
                : value;
        int contentLimit = MAX_STRUCTURED_FIELD_LENGTH
                - (quoted ? 2 : 0)
                - (truncated ? TRUNCATED.length() : 0);
        StringBuilder encoded = new StringBuilder(
                Math.min(MAX_STRUCTURED_FIELD_LENGTH, encodedLength));
        if (quoted) {
            encoded.append('"');
        }
        int contentLength = 0;
        for (int index = 0; index < source.length();) {
            int codePoint = source.codePointAt(index);
            int codePointLength = encodedCodePointLength(codePoint, quoted);
            if (contentLength + codePointLength > contentLimit) {
                truncated = true;
                break;
            }
            appendEncodedCodePoint(encoded, codePoint, quoted);
            contentLength += codePointLength;
            index += Character.charCount(codePoint);
        }
        if (truncated) {
            encoded.append(TRUNCATED);
        }
        if (quoted) {
            encoded.append('"');
        }
        return encoded.toString();
    }

    private int encodedCodePointLength(int codePoint, boolean quoted) {
        if ((quoted && (codePoint == '"' || codePoint == '\\'))
                || codePoint == '\b'
                || codePoint == '\t'
                || codePoint == '\n'
                || codePoint == '\f'
                || codePoint == '\r') {
            return 2;
        }
        if (requiresLogEscape(codePoint)) {
            return 6;
        }
        return Character.charCount(codePoint);
    }

    private void appendEncodedCodePoint(
            StringBuilder encoded,
            int codePoint,
            boolean quoted) {
        if (quoted && (codePoint == '"' || codePoint == '\\')) {
            encoded.append('\\').appendCodePoint(codePoint);
            return;
        }
        switch (codePoint) {
            case '\b' -> encoded.append("\\b");
            case '\t' -> encoded.append("\\t");
            case '\n' -> encoded.append("\\n");
            case '\f' -> encoded.append("\\f");
            case '\r' -> encoded.append("\\r");
            default -> {
                if (requiresLogEscape(codePoint)) {
                    encoded.append("\\u");
                    String hex = Integer.toHexString(codePoint).toUpperCase();
                    encoded.append("0".repeat(4 - hex.length())).append(hex);
                }
                else {
                    encoded.appendCodePoint(codePoint);
                }
            }
        }
    }

    private boolean requiresLogEscape(int codePoint) {
        return Character.isISOControl(codePoint)
                || codePoint == 0x0085
                || codePoint == 0x2028
                || codePoint == 0x2029;
    }

    private String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private String maskApiKey(String apiKey) {
        if (!StringUtils.hasText(apiKey)) {
            return "(empty)";
        }

        String value = apiKey.trim();
        if (value.length() <= 8) {
            return "****";
        }

        return value.substring(0, 4) + "..." + value.substring(value.length() - 4);
    }
}
