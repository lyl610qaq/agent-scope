package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.database.DatabaseQueryConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

class JdbcDatabaseQueryConfigRepositoryTest {

    @Test
    void findsEnabledConfigByBoundCodeAndParsesJsonArrays() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet();
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    RowMapper<DatabaseQueryConfig> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(resultSet, 0));
                });
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, new ObjectMapper());
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);

        Optional<DatabaseQueryConfig> result =
                repository.findEnabledByCode(" interview_session_summary ");

        verify(jdbc).query(
                sqlCaptor.capture(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                codeCaptor.capture());
        assertThat(normalizeSql(sqlCaptor.getValue()))
                .contains("from ai_database_query_config")
                .contains("where enabled = true and query_code = ?");
        assertThat(sqlCaptor.getValue()).doesNotContain("interview_session_summary");
        assertThat(codeCaptor.getValue()).isEqualTo("interview_session_summary");
        assertThat(result).contains(new DatabaseQueryConfig(
                "interview_session_summary",
                "CHAT",
                "Interview session summary",
                "interview_sessions",
                List.of("interview_id", "status", "created_at"),
                List.of("status", "interview_id"),
                List.of("status"),
                "user_id",
                "created_at desc",
                50,
                true));
    }

    @Test
    void returnsEmptyWhenNoEnabledConfigExists() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(List.of());
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, new ObjectMapper());

        assertThat(repository.findEnabledByCode("missing")).isEmpty();
    }

    @Test
    void rejectsMultipleEnabledConfigsForTheSameCode() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        DatabaseQueryConfig config = new DatabaseQueryConfig(
                "interview_session_summary",
                "CHAT",
                "Interview session summary",
                "interview_sessions",
                List.of("interview_id"),
                List.of(),
                List.of(),
                "user_id",
                null,
                20,
                true);
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(List.of(config, config));
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, new ObjectMapper());

        assertThatThrownBy(() ->
                repository.findEnabledByCode("interview_session_summary"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Multiple enabled");
    }

    @Test
    void reportsQueryCodeAndColumnWithoutLeakingInvalidJson() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet();
        String secretJson = "{\"password\":\"repository-secret\"}";
        when(resultSet.getString("allowed_filter_fields_json")).thenReturn(secretJson);
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    RowMapper<DatabaseQueryConfig> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(resultSet, 0));
                });
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, new ObjectMapper());

        assertThatThrownBy(() -> repository.findEnabledByCode("interview_session_summary"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("interview_session_summary")
                .hasMessageContaining("allowed_filter_fields_json")
                .hasMessageNotContaining("repository-secret")
                .hasMessageNotContaining("password");
    }

    @Test
    void reportsQueryCodeAndColumnForBlankJsonArrayElement() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet();
        when(resultSet.getString("required_filter_fields_json")).thenReturn("[\"\"]");
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<DatabaseQueryConfig>>any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    RowMapper<DatabaseQueryConfig> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(resultSet, 0));
                });
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, new ObjectMapper());

        assertThatThrownBy(() -> repository.findEnabledByCode("interview_session_summary"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("interview_session_summary")
                .hasMessageContaining("required_filter_fields_json");
    }

    @Test
    void validatesDependenciesAndQueryCode() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ObjectMapper objectMapper = new ObjectMapper();
        JdbcDatabaseQueryConfigRepository repository =
                new JdbcDatabaseQueryConfigRepository(jdbc, objectMapper);

        assertThatThrownBy(() -> new JdbcDatabaseQueryConfigRepository(null, objectMapper))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new JdbcDatabaseQueryConfigRepository(jdbc, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.findEnabledByCode("\u3000"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("queryCode");
    }

    private ResultSet resultSet() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("query_code")).thenReturn("interview_session_summary");
        when(resultSet.getString("business_type")).thenReturn("CHAT");
        when(resultSet.getString("description")).thenReturn("Interview session summary");
        when(resultSet.getString("table_name")).thenReturn("interview_sessions");
        when(resultSet.getString("allowed_fields_json"))
                .thenReturn("[\"interview_id\",\"status\",\"created_at\"]");
        when(resultSet.getString("allowed_filter_fields_json"))
                .thenReturn("[\"status\",\"interview_id\"]");
        when(resultSet.getString("required_filter_fields_json"))
                .thenReturn("[\"status\"]");
        when(resultSet.getString("user_scope_field")).thenReturn("user_id");
        when(resultSet.getString("default_order_by")).thenReturn("created_at desc");
        when(resultSet.getInt("max_limit")).thenReturn(50);
        when(resultSet.getBoolean("enabled")).thenReturn(true);
        return resultSet;
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim().toLowerCase();
    }
}
