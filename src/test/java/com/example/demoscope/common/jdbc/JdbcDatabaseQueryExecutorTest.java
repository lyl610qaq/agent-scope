package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.database.DatabaseQueryConfig;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;

class JdbcDatabaseQueryExecutorTest {

    @Test
    void generatesExactSelectAndBindsFiltersInInsertionOrder() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        when(jdbc.queryForList(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(List.of(Map.of("interview_id", "i-1", "status", "FINISHED")));
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);
        LinkedHashMap<String, Object> filters = new LinkedHashMap<>();
        filters.put("status", "FINISHED");
        filters.put("user_id", "user-1");
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argumentsCaptor = ArgumentCaptor.forClass(Object[].class);

        List<Map<String, Object>> rows = executor.execute(
                config("created_at desc"),
                List.of("interview_id", "status"),
                filters,
                20);

        verify(jdbc).queryForList(sqlCaptor.capture(), argumentsCaptor.capture());
        assertThat(normalizeSql(sqlCaptor.getValue())).isEqualTo(
                "select interview_id, status from interview_sessions "
                        + "where status = ? and user_id = ? "
                        + "order by created_at desc limit ?");
        assertThat(argumentsCaptor.getValue())
                .containsExactly("FINISHED", "user-1", 20);
        assertThat(rows).containsExactly(
                Map.of("interview_id", "i-1", "status", "FINISHED"));
    }

    @Test
    void generatesSelectWithoutWhereOrOrderBy() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        when(jdbc.queryForList(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(List.of());
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argumentsCaptor = ArgumentCaptor.forClass(Object[].class);

        executor.execute(
                config(null),
                List.of("interview_id"),
                new LinkedHashMap<>(),
                5);

        verify(jdbc).queryForList(sqlCaptor.capture(), argumentsCaptor.capture());
        assertThat(normalizeSql(sqlCaptor.getValue()))
                .isEqualTo("select interview_id from interview_sessions limit ?");
        assertThat(argumentsCaptor.getValue()).containsExactly(5);
    }

    @Test
    void keepsEveryFilterValueOutOfSqlText() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        when(jdbc.queryForList(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(List.of());
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000072");
        Instant instant = Instant.parse("2026-07-03T08:00:00Z");
        String hostile = "FINISHED' or 1=1 --";
        LinkedHashMap<String, Object> filters = new LinkedHashMap<>();
        filters.put("status", hostile);
        filters.put("interview_id", id);
        filters.put("created_at", instant);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argumentsCaptor = ArgumentCaptor.forClass(Object[].class);

        executor.execute(
                configWithFilters(null, List.of("status", "interview_id", "created_at")),
                List.of("interview_id"),
                filters,
                10);

        verify(jdbc).queryForList(sqlCaptor.capture(), argumentsCaptor.capture());
        assertThat(sqlCaptor.getValue())
                .doesNotContain(hostile)
                .doesNotContain(id.toString())
                .doesNotContain(instant.toString());
        assertThat(argumentsCaptor.getValue())
                .containsExactly(hostile, id, instant, 10);
    }

    @Test
    void rejectsNullComplexAndUnknownFilterValuesBeforeJdbc() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);
        List<Object> invalidValues = List.of(
                List.of("FINISHED"),
                Map.of("operator", "ne"),
                new Object(),
                new int[] {1, 2});

        assertThat(invalidValues).allSatisfy(value -> {
            LinkedHashMap<String, Object> filters = new LinkedHashMap<>();
            filters.put("status", value);
            assertThatThrownBy(() -> executor.execute(
                    config(null),
                    List.of("interview_id"),
                    filters,
                    10))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("scalar");
        });

        LinkedHashMap<String, Object> nullFilter = new LinkedHashMap<>();
        nullFilter.put("status", null);
        assertThatThrownBy(() -> executor.execute(
                config(null),
                List.of("interview_id"),
                nullFilter,
                10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scalar");
    }

    @Test
    void rejectsNonFiniteNumericFiltersBeforeJdbc() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);

        List<Number> invalidValues = List.of(
                Float.NaN,
                Float.POSITIVE_INFINITY,
                Double.NaN,
                Double.NEGATIVE_INFINITY);
        assertThat(invalidValues).allSatisfy(value -> {
            LinkedHashMap<String, Object> filters = new LinkedHashMap<>();
            filters.put("status", value);
            assertThatThrownBy(() -> executor.execute(
                    config(null),
                    List.of("interview_id"),
                    filters,
                    10))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("scalar");
        });
    }

    @Test
    void rejectsFieldsFiltersAndLimitsOutsideValidatedConfig() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcDatabaseQueryExecutor executor = new JdbcDatabaseQueryExecutor(jdbc);

        assertThatThrownBy(() -> executor.execute(
                config(null),
                List.of("status; delete from users"),
                new LinkedHashMap<>(),
                10))
                .isInstanceOf(IllegalArgumentException.class);

        LinkedHashMap<String, Object> unknownFilter = new LinkedHashMap<>();
        unknownFilter.put("password", "x");
        assertThatThrownBy(() -> executor.execute(
                config(null),
                List.of("interview_id"),
                unknownFilter,
                10))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> executor.execute(
                config(null),
                List.of("interview_id"),
                new LinkedHashMap<>(),
                0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> executor.execute(
                config(null),
                List.of("interview_id"),
                new LinkedHashMap<>(),
                31))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesDependencies() {
        assertThatThrownBy(() -> new JdbcDatabaseQueryExecutor(null))
                .isInstanceOf(NullPointerException.class);
    }

    private DatabaseQueryConfig config(String orderBy) {
        return configWithFilters(orderBy, List.of("status", "interview_id", "created_at"));
    }

    private DatabaseQueryConfig configWithFilters(
            String orderBy,
            List<String> allowedFilters) {
        return new DatabaseQueryConfig(
                "interview_session_summary",
                "CHAT",
                "Interview session summary",
                "interview_sessions",
                List.of("interview_id", "status", "created_at"),
                allowedFilters,
                List.of(),
                "user_id",
                orderBy,
                30,
                true);
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim().toLowerCase();
    }
}
