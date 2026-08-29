package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;

class JdbcEvidenceAnalysisSchemaInitializerTest {

    @Test
    void createsPermanentBatchAndItemTablesWithSevenIndexes() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcEvidenceAnalysisSchemaInitializer initializer =
                new JdbcEvidenceAnalysisSchemaInitializer(jdbc);
        ArgumentCaptor<String> statements =
                ArgumentCaptor.forClass(String.class);

        initializer.initializeSchema();

        verify(jdbc, times(9)).execute(statements.capture());
        List<String> sql = statements.getAllValues().stream()
                .map(this::normalized)
                .toList();
        assertThat(sql)
                .anyMatch(value -> value.contains(
                        "create table if not exists agent_evidence_analysis_batch"))
                .anyMatch(value -> value.contains(
                        "create table if not exists agent_evidence_analysis_item"));
        assertThat(sql.stream()
                .filter(value -> value.startsWith(
                        "create index if not exists")))
                .hasSize(7);
        assertThat(sql).anyMatch(value -> value.contains(
                        "evidence_analysis_request_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_user_time_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_conversation_time_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_business_time_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_item_batch_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_item_source_idx"))
                .anyMatch(value -> value.contains(
                        "evidence_analysis_item_hash_idx"));
    }

    @Test
    void rejectsMissingJdbcOperations() {
        assertThatThrownBy(
                () -> new JdbcEvidenceAnalysisSchemaInitializer(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("jdbc");
    }

    private String normalized(String sql) {
        return sql.toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .trim();
    }
}
