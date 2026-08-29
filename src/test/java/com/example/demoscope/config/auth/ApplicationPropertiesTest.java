package com.example.demoscope.config.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;

class ApplicationPropertiesTest {

    @Test
    void interviewsAreOptInByDefault() throws Exception {
        Properties properties = loadProperties();

        assertEquals(
                "${AGENTSCOPE_INTERVIEW_ENABLED:false}",
                properties.getProperty("agentscope.interview.enabled"));
    }

    @Test
    void localAuthenticationAndRedisUseApplicationConfiguration()
            throws Exception {
        Properties properties = loadProperties();

        assertEquals(
                "${AGENTSCOPE_USER_ENABLED:true}",
                properties.getProperty("agentscope.user.enabled"));
        assertEquals(
                "${AGENTSCOPE_AUTH_ENABLED:false}",
                properties.getProperty("agentscope.auth.enabled"));
        assertEquals(
                "${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}",
                properties.getProperty("agentscope.auth.anonymous-user-id"));
        assertEquals(
                "${AGENTSCOPE_AUTH_TOKEN_HEADER:Authorization}",
                properties.getProperty("agentscope.auth.token-header"));
        assertEquals(
                "${AGENTSCOPE_AUTH_SESSION_TTL:7d}",
                properties.getProperty("agentscope.auth.session-ttl"));
        assertEquals(
                "${AGENTSCOPE_AUTH_REDIS_KEY_PREFIX:agentscope:auth}",
                properties.getProperty("agentscope.auth.redis-key-prefix"));
        assertEquals(
                "${AGENTSCOPE_AUTH_LOGIN_MAX_FAILURES:5}",
                properties.getProperty("agentscope.auth.login-max-failures"));
        assertEquals(
                "${AGENTSCOPE_AUTH_LOGIN_FAILURE_WINDOW:10m}",
                properties.getProperty("agentscope.auth.login-failure-window"));
        assertEquals(
                "${AGENTSCOPE_REDIS_HOST:127.0.0.1}",
                properties.getProperty("spring.data.redis.host"));
        assertEquals(
                "${AGENTSCOPE_REDIS_PORT:6379}",
                properties.getProperty("spring.data.redis.port"));
        assertEquals(
                "${AGENTSCOPE_REDIS_DATABASE:0}",
                properties.getProperty("spring.data.redis.database"));
    }

    @Test
    void shortTermMemoryKeepsTenTurnsForSevenDaysByDefault()
            throws Exception {
        Properties properties = loadProperties();

        assertEquals(
                "${AGENTSCOPE_MEMORY_SHORT_TERM_MAX_TURNS:10}",
                properties.getProperty(
                        "agentscope.memory.short-term.max-turns"));
        assertEquals(
                "${AGENTSCOPE_MEMORY_SHORT_TERM_TTL:7d}",
                properties.getProperty("agentscope.memory.short-term.ttl"));
    }

    @Test
    void evidenceAnalysisUsesLocalOllamaAndConfirmedLimitsByDefault()
            throws Exception {
        Properties properties = loadProperties();

        assertEquals(
                "${AGENTSCOPE_EVIDENCE_ANALYSIS_ENABLED:true}",
                properties.getProperty("agentscope.evidence-analysis.enabled"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_OLLAMA_BASE_URL:http://127.0.0.1:11434}",
                properties.getProperty(
                        "agentscope.evidence-analysis.ollama.base-url"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_OLLAMA_MODEL:qwen3:8b}",
                properties.getProperty(
                        "agentscope.evidence-analysis.ollama.model"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_OLLAMA_TIMEOUT:15s}",
                properties.getProperty(
                        "agentscope.evidence-analysis.ollama.timeout"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_MAX_INPUT_ITEMS:20}",
                properties.getProperty(
                        "agentscope.evidence-analysis.max-input-items"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_MAX_ITEM_CHARACTERS:3000}",
                properties.getProperty(
                        "agentscope.evidence-analysis.max-item-characters"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_MAX_SELECTED_ITEMS:8}",
                properties.getProperty(
                        "agentscope.evidence-analysis.max-selected-items"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_MIN_RELEVANCE_SCORE:0.55}",
                properties.getProperty(
                        "agentscope.evidence-analysis.min-relevance-score"));
        assertEquals(
                "${AGENTSCOPE_EVIDENCE_WEBSOCKET_EVENTS_ENABLED:true}",
                properties.getProperty(
                        "agentscope.evidence-analysis.websocket-events-enabled"));
    }

    @Test
    void databaseUsesSharedEnvironmentBackedPostgresqlConfiguration()
            throws Exception {
        Properties properties = loadProperties();

        assertEquals(
                "${AGENTSCOPE_DATABASE_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}",
                properties.getProperty("agentscope.database.url"));
        assertEquals(
                "${AGENTSCOPE_DATABASE_USERNAME:postgres}",
                properties.getProperty("agentscope.database.username"));
        assertEquals(
                "${AGENTSCOPE_DATABASE_PASSWORD:}",
                properties.getProperty("agentscope.database.password"));
        assertFalse(properties.getProperty("agentscope.database.password")
                .contains("123456"));
        assertFalse(properties.containsKey("agentscope.pgvector.url"));
        assertFalse(properties.containsKey("agentscope.pgvector.username"));
        assertFalse(properties.containsKey("agentscope.pgvector.password"));
    }

    private Properties loadProperties() throws Exception {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(
                Path.of("src/main/resources/application.properties"))) {
            properties.load(input);
        }
        return properties;
    }
}
