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
            log.warn(
                    "MODEL_REQUEST_LOG_FAILED purpose={} stream={} model={}",
                    ModelCallPurposeContextHolder.current(),
                    stream,
                    modelName);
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
                  -H "Content-Type: application/json" \\
                  -H "Authorization: Bearer %s" \\
                  -d '%s'
                """.formatted(
                purpose,
                stream,
                modelName,
                toolCount,
                completionsUrl,
                maskApiKey(apiKey),
                sanitizer.sanitize(requestBody));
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
