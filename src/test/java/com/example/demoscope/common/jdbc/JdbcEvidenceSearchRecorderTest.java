package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.demoscope.biz.evidence.EvidenceSearchRecord;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;

class JdbcEvidenceSearchRecorderTest {

    private static final Instant NOW = Instant.parse("2026-06-30T12:34:56Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void bindsEveryAuditColumnInOrderWithoutInterpolatingValues() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcEvidenceSearchRecorder recorder = new JdbcEvidenceSearchRecorder(jdbc, CLOCK);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parametersCaptor = ArgumentCaptor.forClass(Object[].class);
        UUID toolCallId = UUID.fromString("00000000-0000-0000-0000-000000000051");
        String rawRequest = """
                {"query":"Spring WebSocket auth","include_domains":["docs.spring.io"],"max_results":5}
                """;
        String rawResponse = "{\"results\":[{\"url\":\"https://docs.spring.io/spring\"}]}";
        String matchedUrls = "[\"https://docs.spring.io/spring\"]";
        EvidenceSearchRecord record = new EvidenceSearchRecord(
                toolCallId,
                "spring-websocket",
                "OFFICIAL_DOC",
                "Spring WebSocket auth",
                rawRequest,
                rawResponse,
                matchedUrls);

        recorder.record(record);

        verify(jdbc).update(sqlCaptor.capture(), parametersCaptor.capture());
        assertThat(normalizeSql(sqlCaptor.getValue())).isEqualTo(normalizeSql("""
                insert into ai_evidence_search_records (
                    id,
                    tool_call_id,
                    component_code,
                    search_type,
                    query_text,
                    raw_request_json,
                    raw_response_json,
                    matched_urls_json,
                    created_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """));
        Object[] parameters = parametersCaptor.getValue();
        assertThat(parameters[0]).isInstanceOf(UUID.class);
        assertArrayEquals(
                new Object[] {
                    parameters[0],
                    toolCallId,
                    "spring-websocket",
                    "OFFICIAL_DOC",
                    "Spring WebSocket auth",
                    rawRequest,
                    rawResponse,
                    matchedUrls,
                    NOW
                },
                parameters);
        assertThat(sqlCaptor.getValue())
                .doesNotContain("spring-websocket")
                .doesNotContain("OFFICIAL_DOC")
                .doesNotContain(rawRequest)
                .doesNotContain(rawResponse);
    }

    @Test
    void validatesDependenciesAndAuditFieldsButPreservesRawPayloads() {
        JdbcOperations jdbc = mock(JdbcOperations.class);

        assertThrows(
                NullPointerException.class,
                () -> new JdbcEvidenceSearchRecorder(null, CLOCK));
        assertThrows(
                NullPointerException.class,
                () -> new JdbcEvidenceSearchRecorder(jdbc, null));
        assertThrows(
                NullPointerException.class,
                () -> new JdbcEvidenceSearchRecorder(jdbc, CLOCK).record(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new EvidenceSearchRecord(
                        null,
                        " ",
                        "OFFICIAL_DOC",
                        "query",
                        "{}",
                        "{}",
                        "[]"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new EvidenceSearchRecord(
                        null,
                        "spring-websocket",
                        " ",
                        "query",
                        "{}",
                        "{}",
                        "[]"));

        EvidenceSearchRecord record = new EvidenceSearchRecord(
                null,
                "spring-websocket",
                "STACK_OVERFLOW",
                "query",
                "{\"unfinished\":",
                "not-json",
                "[\"raw\"]");
        new JdbcEvidenceSearchRecorder(jdbc, CLOCK).record(record);

        ArgumentCaptor<Object[]> parametersCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(), parametersCaptor.capture());
        assertThat(parametersCaptor.getValue())
                .contains("{\"unfinished\":", "not-json", "[\"raw\"]");
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
