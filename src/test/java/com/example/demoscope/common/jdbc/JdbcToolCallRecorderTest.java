package com.example.demoscope.common.jdbc;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.demoscope.common.tool.NoopToolCallRecorder;
import com.example.demoscope.common.tool.ToolCallRecord;
import com.example.demoscope.common.tool.ToolCallStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;

class JdbcToolCallRecorderTest {

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-06-27T08:00:00Z"),
            ZoneOffset.UTC);

    @Test
    void recordsRawArgumentsAndResultAsBoundParameters() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcToolCallRecorder recorder = new JdbcToolCallRecorder(jdbc, clock);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parametersCaptor = ArgumentCaptor.forClass(Object[].class);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000021");
        Instant createdAt = Instant.parse("2026-06-27T08:01:02Z");
        String rawArguments = """
                {"query":"spring websocket","headers":{"authorization":"removed"}}
                """;
        String rawResult = "{\"matches\":[\"official\",\"stackoverflow\"],\"count\":2}";
        ToolCallRecord record = new ToolCallRecord(
                id,
                "evidence_search",
                "CHAT",
                null,
                null,
                null,
                rawArguments,
                rawResult,
                ToolCallStatus.SUCCESS,
                null,
                347L,
                createdAt);

        recorder.record(record);

        verify(jdbc).update(sqlCaptor.capture(), parametersCaptor.capture());
        assertEquals(
                normalizeSql("""
                        insert into tool_call_records (
                            id,
                            tool_name,
                            business_type,
                            user_id,
                            conversation_id,
                            business_id,
                            raw_arguments_json,
                            raw_result_json,
                            status,
                            error_message,
                            duration_ms,
                            created_at
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """),
                normalizeSql(sqlCaptor.getValue()));
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new Object[] {
                    id,
                    "evidence_search",
                    "CHAT",
                    null,
                    null,
                    null,
                    rawArguments,
                    rawResult,
                    "SUCCESS",
                    null,
                    347L,
                    createdAt
                },
                parametersCaptor.getValue());
    }

    @Test
    void validatesRecorderDependenciesAndRequiredRecordFields() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        assertThrows(NullPointerException.class, () -> new JdbcToolCallRecorder(null, clock));
        assertThrows(NullPointerException.class, () -> new JdbcToolCallRecorder(jdbc, null));
        assertThrows(NullPointerException.class, () -> new JdbcToolCallRecorder(jdbc, clock).record(null));

        assertThrows(
                NullPointerException.class,
                () -> new ToolCallRecord(
                        null,
                        "rag_query",
                        "INTERVIEW",
                        null,
                        null,
                        null,
                        "{}",
                        "{}",
                        ToolCallStatus.SUCCESS,
                        null,
                        1L,
                        clock.instant()));
    }

    @Test
    void rejectsBlankToolName() {
        assertThrows(IllegalArgumentException.class, () -> record(" ", "CHAT", 1L, "{}"));
    }

    @Test
    void rejectsBlankBusinessType() {
        assertThrows(IllegalArgumentException.class, () -> record("rag_query", "\t", 1L, "{}"));
    }

    @Test
    void rejectsNegativeDuration() {
        assertThrows(IllegalArgumentException.class, () -> record("rag_query", "CHAT", -1L, "{}"));
    }

    @Test
    void acceptsMalformedRawArgumentsForAudit() {
        assertDoesNotThrow(() -> record("rag_query", "CHAT", 0L, "{\"unfinished\":"));
    }

    @Test
    void noopRecorderAcceptsAValidRecord() {
        ToolCallRecord record = new ToolCallRecord(
                UUID.fromString("00000000-0000-0000-0000-000000000022"),
                "database_query",
                "CHAT",
                "user-42",
                "conversation-a",
                "business-a",
                "{}",
                "{}",
                ToolCallStatus.NEED_CLARIFICATION,
                "missing query code",
                0L,
                clock.instant());

        assertDoesNotThrow(() -> new NoopToolCallRecorder().record(record));
    }

    private ToolCallRecord record(
            String toolName,
            String businessType,
            long durationMs,
            String rawArgumentsJson) {
        return new ToolCallRecord(
                UUID.fromString("00000000-0000-0000-0000-000000000023"),
                toolName,
                businessType,
                "user-42",
                "conversation-a",
                "business-a",
                rawArgumentsJson,
                "{}",
                ToolCallStatus.SUCCESS,
                null,
                durationMs,
                clock.instant());
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
