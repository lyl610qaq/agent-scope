package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceConflict;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceKeyFact;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class JdbcEvidenceAnalysisRecorderTest {

    private static final UUID BATCH_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000101");
    private static final UUID FIRST_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000201");
    private static final UUID SECOND_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000202");
    private static final Instant CREATED_AT = Instant.parse(
            "2026-08-23T12:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void writesBatchAndEveryDecisionInsideOneTransaction()
            throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        RecordingTransactions transactions = new RecordingTransactions();
        JdbcEvidenceAnalysisRecorder recorder =
                new JdbcEvidenceAnalysisRecorder(
                        jdbc,
                        transactions,
                        objectMapper);
        EvidenceAnalysisRecord record = successfulRecord();

        recorder.record(record);

        assertThat(transactions.executions).isEqualTo(1);
        verify(jdbc).update(
                contains("insert into agent_evidence_analysis_batch"),
                eq(BATCH_ID),
                eq("request-1"),
                eq("user-42"),
                eq("conversation-a"),
                eq("CHAT"),
                eq(null),
                eq(1),
                eq("explain evidence"),
                eq("SUCCESS"),
                eq("confirmed summary"),
                anyString(),
                anyString(),
                anyString(),
                eq(2),
                eq(1),
                eq("qwen3:8b"),
                eq(125L),
                eq(null),
                eq(CREATED_AT));
        verify(jdbc, times(2)).update(
                contains("insert into agent_evidence_analysis_item"),
                any(Object[].class));

        List<Object[]> itemArguments = argumentsFor(jdbc, "_item");
        assertThat(itemArguments).hasSize(2);
        assertThat(itemArguments.get(0)[5])
                .isEqualTo("\u4e2d\u6587\uFFFDtext\uD83D\uDE42");
        assertThat(objectMapper.readTree((String) itemArguments.get(0)[6])
                .get("language").asText()).isEqualTo("\u4e2d\u6587");
        assertThat(itemArguments.get(1)[5]).isEqualTo("second evidence");
    }

    @Test
    void storesDegradedFailureAndEmptyNullableValues() {
        JdbcOperations degradedJdbc = mock(JdbcOperations.class);
        new JdbcEvidenceAnalysisRecorder(
                degradedJdbc,
                new RecordingTransactions(),
                objectMapper).record(recordWithStatus(
                        EvidenceAnalysisStatus.DEGRADED,
                        EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                        "timed out"));

        Object[] degraded = argumentsFor(degradedJdbc, "_batch").get(0);
        assertThat(degraded[8]).isEqualTo("DEGRADED");
        assertThat(degraded[15]).isNull();
        assertThat(degraded[17]).isEqualTo("OLLAMA_TIMEOUT: timed out");

        JdbcOperations emptyJdbc = mock(JdbcOperations.class);
        new JdbcEvidenceAnalysisRecorder(
                emptyJdbc,
                new RecordingTransactions(),
                objectMapper).record(recordWithStatus(
                        EvidenceAnalysisStatus.EMPTY,
                        null,
                        null));

        Object[] empty = argumentsFor(emptyJdbc, "_batch").get(0);
        assertThat(empty[8]).isEqualTo("EMPTY");
        assertThat(empty[9]).isEqualTo("");
        assertThat(empty[15]).isNull();
        assertThat(empty[17]).isNull();
    }

    @Test
    void propagatesSecondItemFailureFromTheTransaction() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        when(jdbc.update(anyString(), any(Object[].class)))
                .thenReturn(1)
                .thenReturn(1)
                .thenThrow(new IllegalStateException("second item failed"));
        RecordingTransactions transactions = new RecordingTransactions();
        JdbcEvidenceAnalysisRecorder recorder =
                new JdbcEvidenceAnalysisRecorder(
                        jdbc,
                        transactions,
                        objectMapper);

        assertThatThrownBy(() -> recorder.record(successfulRecord()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("second item failed");
        assertThat(transactions.executions).isEqualTo(1);
        verify(jdbc, times(3)).update(anyString(), any(Object[].class));
    }

    @Test
    void propagatesSerializationFailureBeforeAnyWrite() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(any()))
                .thenThrow(new JsonProcessingException("cannot serialize") {
                });
        RecordingTransactions transactions = new RecordingTransactions();
        JdbcEvidenceAnalysisRecorder recorder =
                new JdbcEvidenceAnalysisRecorder(
                        jdbc,
                        transactions,
                        failingMapper);

        assertThatThrownBy(() -> recorder.record(successfulRecord()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("serialize");
        assertThat(transactions.executions).isEqualTo(1);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    private EvidenceAnalysisRecord successfulRecord() {
        EvidenceItem first = new EvidenceItem(
                FIRST_ID,
                EvidenceSourceType.RAG,
                "guide.md",
                "Guide",
                "\u4e2d\u6587\u0000text\uD83D\uDE42",
                Map.of("language", "\u4e2d\u6587"),
                "a".repeat(64),
                1,
                0.9);
        EvidenceItem second = new EvidenceItem(
                SECOND_ID,
                EvidenceSourceType.MEMORY,
                "turn-2",
                null,
                "second evidence",
                Map.of("turn", 2),
                "b".repeat(64),
                2,
                0.8);
        EvidenceAnalysisResult result = new EvidenceAnalysisResult(
                BATCH_ID,
                EvidenceAnalysisStatus.SUCCESS,
                "confirmed summary",
                List.of(new EvidenceKeyFact(
                        "fact",
                        List.of(FIRST_ID),
                        0.95)),
                List.of(new EvidenceConflict(
                        "version",
                        List.of(FIRST_ID, SECOND_ID),
                        "use latest",
                        "newer source")),
                List.of("missing deployment date"),
                List.of(
                        new EvidenceDecision(first, 0.91, true, "relevant"),
                        new EvidenceDecision(second, 0.2, false, "outdated")),
                "qwen3:8b",
                125,
                null,
                null);
        return record(result);
    }

    private EvidenceAnalysisRecord recordWithStatus(
            EvidenceAnalysisStatus status,
            EvidenceAnalysisFailureCode failureCode,
            String errorMessage) {
        return record(new EvidenceAnalysisResult(
                BATCH_ID,
                status,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                9,
                failureCode,
                errorMessage));
    }

    private EvidenceAnalysisRecord record(EvidenceAnalysisResult result) {
        EvidenceAnalysisCommand command = new EvidenceAnalysisCommand(
                "user-42",
                "conversation-a",
                "CHAT",
                null,
                1,
                "explain evidence",
                List.of(),
                EvidenceAnalysisEventSink.noop());
        return new EvidenceAnalysisRecord(
                "request-1",
                CREATED_AT,
                command,
                result);
    }

    private List<Object[]> argumentsFor(
            JdbcOperations jdbc,
            String tableSuffix) {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> arguments =
                ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, org.mockito.Mockito.atLeastOnce())
                .update(sql.capture(), arguments.capture());
        List<String> statements = sql.getAllValues();
        List<Object[]> values = arguments.getAllValues();
        return java.util.stream.IntStream.range(0, statements.size())
                .filter(index -> statements.get(index).contains(tableSuffix))
                .mapToObj(values::get)
                .toList();
    }

    private static final class RecordingTransactions
            implements TransactionOperations {

        private int executions;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            executions++;
            return action.doInTransaction(mock(TransactionStatus.class));
        }
    }
}
