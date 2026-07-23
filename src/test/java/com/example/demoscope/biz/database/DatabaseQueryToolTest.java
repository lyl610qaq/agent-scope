package com.example.demoscope.biz.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DatabaseQueryToolTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String SAFE_FAILURE = "Database query is unavailable.";

    @Test
    void exposesOnlyStructuredWhitelistArguments() {
        DatabaseQueryTool tool = tool(code -> Optional.of(config()), new CapturingExecutor(), 20);

        FunctionToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("query_database");
        assertThat(definition.parametersSchema()).isEqualTo(Map.of(
                "type", "object",
                "properties", Map.of(
                        "queryCode", Map.of("type", "string"),
                        "fields", Map.of("type", "array", "items", Map.of("type", "string")),
                        "filters", Map.of("type", "object"),
                        "limit", Map.of("type", "integer")),
                "required", List.of("queryCode"),
                "additionalProperties", false));
        assertThat(definition.parametersSchema().toString()).doesNotContainIgnoringCase("sql");
    }

    @Test
    void executesWhitelistedQueryAndNormalizesRowsToRequestedFields() {
        CapturingExecutor executor = new CapturingExecutor();
        UUID rowId = UUID.fromString("00000000-0000-0000-0000-000000000071");
        Timestamp createdAt = Timestamp.from(Instant.parse("2026-07-03T08:00:00Z"));
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("interview_id", rowId);
        row.put("status", "FINISHED");
        row.put("created_at", createdAt);
        row.put("internal_secret", "must-not-leak");
        executor.rows = List.of(row);
        DatabaseQueryTool tool = tool(code -> Optional.of(config()), executor, 20);

        ToolCallResult result = tool.execute(arguments("""
                {
                  "queryCode":"interview_session_summary",
                  "fields":["interview_id","status","created_at"],
                  "filters":{"status":"FINISHED","user_id":"attacker"},
                  "limit":50
                }
                """), context("user-42", "CHAT"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isEqualTo(1);
        assertThat(executor.fields)
                .containsExactly("interview_id", "status", "created_at");
        assertThat(executor.filters)
                .containsExactly(
                        Map.entry("status", "FINISHED"),
                        Map.entry("user_id", "user-42"));
        assertThat(executor.limit).isEqualTo(20);
        assertThat(result.payload())
                .containsEntry("queryCode", "interview_session_summary")
                .containsEntry("limit", 20)
                .containsEntry("rowCount", 1);
        assertThat(payloadFilters(result))
                .containsExactly(
                        Map.entry("status", "FINISHED"),
                        Map.entry("user_id", "user-42"));
        assertThat(payloadRows(result)).containsExactly(Map.of(
                "interview_id", rowId.toString(),
                "status", "FINISHED",
                "created_at", "2026-07-03T08:00:00Z"));
        assertThat(OBJECT_MAPPER.valueToTree(result.payload()).toString())
                .doesNotContain("must-not-leak");
    }

    @Test
    void defaultsFieldsToFirstTenAllowedAndAppliesLimitRules() {
        List<String> allowedFields = new ArrayList<>();
        for (int index = 1; index <= 12; index++) {
            allowedFields.add("field_" + index);
        }
        DatabaseQueryConfig config = config(
                "COMMON",
                allowedFields,
                List.of(),
                List.of(),
                null,
                null,
                15,
                true);
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool tool = tool(code -> Optional.of(config), executor, 20);

        ToolCallResult missing = tool.execute(
                arguments("{\"queryCode\":\"interview_session_summary\"}"),
                context(null, "INTERVIEW"));
        assertThat(missing.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(executor.fields).containsExactlyElementsOf(allowedFields.subList(0, 10));
        assertThat(executor.limit).isEqualTo(15);

        ToolCallResult nonPositive = tool.execute(
                arguments("""
                        {"queryCode":"interview_session_summary","fields":[],"limit":0}
                        """),
                context(null, "CHAT"));
        assertThat(nonPositive.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(executor.limit).isEqualTo(15);

        ToolCallResult requested = tool.execute(
                arguments("""
                        {"queryCode":"interview_session_summary","fields":["field_1"],"limit":7}
                        """),
                context(null, "CHAT"));
        assertThat(requested.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(executor.limit).isEqualTo(7);
    }

    @Test
    void rejectsRawSqlAndEveryUnknownTopLevelArgument() {
        AtomicInteger repositoryCalls = new AtomicInteger();
        DatabaseQueryConfigRepository repository = code -> {
            repositoryCalls.incrementAndGet();
            return Optional.of(config());
        };
        DatabaseQueryTool tool = tool(repository, new CapturingExecutor(), 20);

        ToolCallResult rawSql = tool.execute(arguments("""
                {"queryCode":"interview_session_summary","sql":"select * from users"}
                """), context("user-42", "CHAT"));
        ToolCallResult unknown = tool.execute(arguments("""
                {"queryCode":"interview_session_summary","debug":true}
                """), context("user-42", "CHAT"));

        assertThat(List.of(rawSql, unknown)).allSatisfy(result -> {
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage())
                    .isEqualTo("Raw SQL and unknown arguments are not allowed.");
        });
        assertThat(repositoryCalls).hasValue(0);
    }

    @Test
    void rejectsUnknownDuplicateBlankAndInjectionFields() {
        DatabaseQueryTool tool = tool(
                code -> Optional.of(config()),
                new CapturingExecutor(),
                20);
        List<String> invalidJson = List.of(
                """
                {"queryCode":"interview_session_summary","fields":["password"]}
                """,
                """
                {"queryCode":"interview_session_summary","fields":["status","status"]}
                """,
                """
                {"queryCode":"interview_session_summary","fields":["  "]}
                """,
                """
                {"queryCode":"interview_session_summary","fields":["status; drop table users"]}
                """);

        assertThat(invalidJson).allSatisfy(json -> {
            ToolCallResult result = tool.execute(arguments(json), context("user-42", "CHAT"));
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage()).containsIgnoringCase("field");
        });
    }

    @Test
    void rejectsUnknownBlankAndComplexFilterValues() {
        DatabaseQueryTool tool = tool(
                code -> Optional.of(config()),
                new CapturingExecutor(),
                20);
        List<String> invalidJson = List.of(
                """
                {"queryCode":"interview_session_summary","filters":{"password":"x"}}
                """,
                """
                {"queryCode":"interview_session_summary","filters":{"":"x"}}
                """,
                """
                {"queryCode":"interview_session_summary","filters":{"status":["FINISHED"]}}
                """,
                """
                {"queryCode":"interview_session_summary","filters":{"status":{"$ne":null}}}
                """,
                """
                {"queryCode":"interview_session_summary","filters":{"status":null}}
                """);

        assertThat(invalidJson).allSatisfy(json -> {
            ToolCallResult result = tool.execute(arguments(json), context("user-42", "CHAT"));
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage()).containsIgnoringCase("filter");
        });
    }

    @Test
    void requiresConfiguredFiltersAfterAddingUserScope() {
        DatabaseQueryConfig config = config(
                "CHAT",
                List.of("interview_id", "status"),
                List.of("status"),
                List.of("status"),
                "user_id",
                null,
                20,
                true);
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool tool = tool(code -> Optional.of(config), executor, 20);

        ToolCallResult result = tool.execute(
                arguments("{\"queryCode\":\"interview_session_summary\"}"),
                context("user-42", "CHAT"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.NEED_CLARIFICATION);
        assertThat(result.payload().get("message").toString())
                .contains("status");
        assertThat(executor.calls).isZero();
    }

    @Test
    void rejectsBlankValuesForRequiredFilters() {
        DatabaseQueryConfig config = config(
                "CHAT",
                List.of("interview_id", "status"),
                List.of("status"),
                List.of("status"),
                "user_id",
                null,
                20,
                true);
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool tool = tool(code -> Optional.of(config), executor, 20);

        ToolCallResult result = tool.execute(
                arguments("""
                        {
                          "queryCode":"interview_session_summary",
                          "filters":{"status":"\u3000"}
                        }
                        """),
                context("user-42", "CHAT"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage()).containsIgnoringCase("filter");
        assertThat(executor.calls).isZero();
    }

    @Test
    void failsWhenUserScopedQueryHasNoAuthenticatedUser() {
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool tool = tool(code -> Optional.of(config()), executor, 20);

        ToolCallResult result = tool.execute(
                arguments("""
                        {"queryCode":"interview_session_summary","filters":{"status":"FINISHED"}}
                        """),
                context("\u3000", "CHAT"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(result.errorMessage()).containsIgnoringCase("authenticated user");
        assertThat(executor.calls).isZero();
    }

    @Test
    void enforcesBusinessTypeExceptForCommonQueries() {
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool chatTool = tool(code -> Optional.of(config()), executor, 20);

        ToolCallResult mismatch = chatTool.execute(
                arguments("""
                        {"queryCode":"interview_session_summary","filters":{"status":"FINISHED"}}
                        """),
                context("user-42", "INTERVIEW"));

        assertThat(mismatch.status()).isEqualTo(ToolCallStatus.FAILED);
        assertThat(mismatch.errorMessage()).containsIgnoringCase("business");
        assertThat(executor.calls).isZero();

        DatabaseQueryConfig common = config(
                "COMMON",
                List.of("interview_id"),
                List.of(),
                List.of(),
                null,
                null,
                20,
                true);
        DatabaseQueryTool commonTool = tool(code -> Optional.of(common), executor, 20);
        ToolCallResult allowed = commonTool.execute(
                arguments("{\"queryCode\":\"interview_session_summary\"}"),
                context(null, "INTERVIEW"));
        assertThat(allowed.status()).isEqualTo(ToolCallStatus.SUCCESS);
    }

    @Test
    void safelyHandlesMissingDisabledAndFailingConfiguration() {
        DatabaseQueryTool missing = tool(code -> Optional.empty(), new CapturingExecutor(), 20);
        DatabaseQueryTool disabled = tool(
                code -> Optional.of(config(
                        "CHAT",
                        List.of("interview_id"),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        20,
                        false)),
                new CapturingExecutor(),
                20);
        DatabaseQueryTool failing = tool(code -> {
            throw new IllegalStateException("jdbc password=repository-secret");
        }, new CapturingExecutor(), 20);

        assertThat(List.of(missing, disabled, failing)).allSatisfy(tool -> {
            ToolCallResult result = tool.execute(
                    arguments("{\"queryCode\":\"interview_session_summary\"}"),
                    context("user-42", "CHAT"));
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage())
                    .isEqualTo(SAFE_FAILURE)
                    .doesNotContain("secret")
                    .doesNotContain("password");
        });
    }

    @Test
    void safelyHandlesExecutorFailureNullRowsAndUnsupportedRowValues() {
        DatabaseQueryExecutor throwing = (config, fields, filters, limit) -> {
            throw new IllegalStateException("database token=executor-secret");
        };
        DatabaseQueryExecutor nullRows = (config, fields, filters, limit) -> null;
        DatabaseQueryExecutor binaryRows = (config, fields, filters, limit) ->
                List.of(Map.of("interview_id", new byte[] {1, 2, 3}));

        assertThat(List.of(throwing, nullRows, binaryRows)).allSatisfy(executor -> {
            DatabaseQueryTool tool = tool(code -> Optional.of(config()), executor, 20);
            ToolCallResult result = tool.execute(
                    arguments("""
                            {
                              "queryCode":"interview_session_summary",
                              "fields":["interview_id"],
                              "filters":{"status":"FINISHED"}
                            }
                            """),
                    context("user-42", "CHAT"));
            assertThat(result.status()).isEqualTo(ToolCallStatus.FAILED);
            assertThat(result.errorMessage())
                    .isEqualTo(SAFE_FAILURE)
                    .doesNotContain("secret")
                    .doesNotContain("token");
        });
    }

    @Test
    void treatsEmptyRowsAsSuccessfulQueryEvidence() {
        CapturingExecutor executor = new CapturingExecutor();
        DatabaseQueryTool tool = tool(code -> Optional.of(config()), executor, 20);

        ToolCallResult result = tool.execute(
                arguments("""
                        {
                          "queryCode":"interview_session_summary",
                          "filters":{"status":"FINISHED"}
                        }
                        """),
                context("user-42", "chat"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isZero();
        assertThat(result.payload())
                .containsEntry("rowCount", 0)
                .containsEntry("rows", List.of());
    }

    @Test
    void capsExecutorRowsAtTheEffectiveLimit() {
        CapturingExecutor executor = new CapturingExecutor();
        executor.rows = List.of(
                Map.of("interview_id", "i-1"),
                Map.of("interview_id", "i-2"));
        DatabaseQueryTool tool = tool(code -> Optional.of(config()), executor, 20);

        ToolCallResult result = tool.execute(
                arguments("""
                        {
                          "queryCode":"interview_session_summary",
                          "fields":["interview_id"],
                          "filters":{"status":"FINISHED"},
                          "limit":1
                        }
                        """),
                context("user-42", "CHAT"));

        assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
        assertThat(result.evidenceCount()).isEqualTo(1);
        assertThat(result.payload())
                .containsEntry("rowCount", 1)
                .containsEntry("rows", List.of(Map.of("interview_id", "i-1")));
    }

    @Test
    void validatesConfigAndNormalizesItsValues() {
        List<String> fields = new ArrayList<>(Arrays.asList(
                " interview_id ", "status", "status"));
        DatabaseQueryConfig config = new DatabaseQueryConfig(
                " interview_session_summary ",
                " chat ",
                " Session summary ",
                " interview_sessions ",
                fields,
                List.of(" status ", "status"),
                List.of(" status "),
                " user_id ",
                " created_at DESC ",
                20,
                true);
        fields.add("password");

        assertThat(config.queryCode()).isEqualTo("interview_session_summary");
        assertThat(config.businessType()).isEqualTo("chat");
        assertThat(config.description()).isEqualTo("Session summary");
        assertThat(config.tableName()).isEqualTo("interview_sessions");
        assertThat(config.allowedFields()).containsExactly("interview_id", "status");
        assertThat(config.allowedFilterFields()).containsExactly("status");
        assertThat(config.requiredFilterFields()).containsExactly("status");
        assertThat(config.userScopeField()).isEqualTo("user_id");
        assertThat(config.defaultOrderBy()).isEqualTo("created_at DESC");
        assertThat(config.allowedFields()).doesNotContain("password");
        assertThatThrownBy(() -> config.allowedFields().add("password"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsUnsafeConfigIdentifiersAndOrderByExpressions() {
        List<String> unsafeTables = List.of(
                "public.interview_sessions",
                "interview_sessions;drop",
                "interview sessions",
                "\"interview_sessions\"");
        List<String> unsafeFields = List.of(
                "status, password",
                "count(*)",
                "status--",
                "status;drop");
        List<String> unsafeOrders = List.of(
                "created_at desc, status",
                "lower(status)",
                "created_at desc; drop table users",
                "created_at --");

        assertThat(unsafeTables).allSatisfy(table -> assertThatThrownBy(() ->
                configWithSqlParts(table, List.of("status"), List.of("status"), null))
                .isInstanceOf(IllegalArgumentException.class));
        assertThat(unsafeFields).allSatisfy(field -> assertThatThrownBy(() ->
                configWithSqlParts("interview_sessions", List.of(field), List.of("status"), null))
                .isInstanceOf(IllegalArgumentException.class));
        assertThat(unsafeOrders).allSatisfy(order -> assertThatThrownBy(() ->
                configWithSqlParts(
                        "interview_sessions",
                        List.of("status"),
                        List.of("status"),
                        order))
                .isInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void requiresUserScopeForEveryNonCommonQueryConfig() {
        assertThatThrownBy(() -> config(
                "CHAT",
                List.of("status"),
                List.of("status"),
                List.of(),
                null,
                null,
                20,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("userScopeField")
                .hasMessageContaining("COMMON");

        DatabaseQueryConfig common = config(
                " common ",
                List.of("status"),
                List.of("status"),
                List.of(),
                null,
                null,
                20,
                true);
        assertThat(common.businessType()).isEqualTo("common");
        assertThat(common.userScopeField()).isNull();
    }

    @Test
    void rejectsSensitiveIdentifiersButAllowsExplicitNonSecretCounters() {
        List<String> sensitiveOutputFields = List.of(
                "password",
                "password_hash",
                "passwd",
                "pwd",
                "secret_value",
                "credential_id",
                "token",
                "api_key",
                "api_token",
                "access_token",
                "refresh_token",
                "authorization",
                "cookie",
                "private_key",
                "passwordhash",
                "accessToken",
                "refreshtoken",
                "clientsecret",
                "apikey",
                "privatekey");

        assertThat(sensitiveOutputFields).allSatisfy(field -> assertThatThrownBy(() ->
                config(
                        "COMMON",
                        List.of("status", field),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        20,
                        true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive"));

        assertThatThrownBy(() -> config(
                "COMMON",
                List.of("status"),
                List.of("api_key"),
                List.of(),
                null,
                null,
                20,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive");
        assertThatThrownBy(() -> config(
                "COMMON",
                List.of("status"),
                List.of("refresh_token"),
                List.of("refresh_token"),
                null,
                null,
                20,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive");
        assertThatThrownBy(() -> config(
                "CHAT",
                List.of("status"),
                List.of(),
                List.of(),
                "access_token",
                null,
                20,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive");

        DatabaseQueryConfig safe = config(
                "COMMON",
                List.of(
                        "status",
                        "token_count",
                        "prompt_tokens",
                        "completion_tokens",
                        "total_tokens"),
                List.of("status"),
                List.of(),
                null,
                null,
                20,
                true);
        assertThat(safe.allowedFields()).containsExactly(
                "status",
                "token_count",
                "prompt_tokens",
                "completion_tokens",
                "total_tokens");
    }

    @Test
    void rejectsInvalidConfigRelationshipsAndGlobalLimit() {
        assertThatThrownBy(() -> config(
                "CHAT",
                List.of("status"),
                List.of("status"),
                List.of("missing"),
                null,
                null,
                20,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requiredFilterFields");
        assertThatThrownBy(() -> config(
                "CHAT",
                List.of("status"),
                List.of(),
                List.of(),
                null,
                null,
                0,
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxLimit");
        assertThatThrownBy(() -> tool(
                code -> Optional.of(config()),
                new CapturingExecutor(),
                0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("globalDefaultLimit");
        assertThatThrownBy(() -> tool(
                code -> Optional.of(config()),
                new CapturingExecutor(),
                101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("globalDefaultLimit");
    }

    private DatabaseQueryTool tool(
            DatabaseQueryConfigRepository repository,
            DatabaseQueryExecutor executor,
            int globalDefaultLimit) {
        return new DatabaseQueryTool(repository, executor, OBJECT_MAPPER, globalDefaultLimit);
    }

    private DatabaseQueryConfig config() {
        return config(
                "CHAT",
                List.of("interview_id", "status", "score", "created_at"),
                List.of("status", "interview_id"),
                List.of(),
                "user_id",
                "created_at desc",
                30,
                true);
    }

    private DatabaseQueryConfig config(
            String businessType,
            List<String> allowedFields,
            List<String> allowedFilterFields,
            List<String> requiredFilterFields,
            String userScopeField,
            String defaultOrderBy,
            int maxLimit,
            boolean enabled) {
        return new DatabaseQueryConfig(
                "interview_session_summary",
                businessType,
                "Interview session summary",
                "interview_sessions",
                allowedFields,
                allowedFilterFields,
                requiredFilterFields,
                userScopeField,
                defaultOrderBy,
                maxLimit,
                enabled);
    }

    private DatabaseQueryConfig configWithSqlParts(
            String tableName,
            List<String> fields,
            List<String> filters,
            String orderBy) {
        return new DatabaseQueryConfig(
                "query-code",
                "COMMON",
                "description",
                tableName,
                fields,
                filters,
                List.of(),
                null,
                orderBy,
                10,
                true);
    }

    private ToolCallContext context(String userId, String businessType) {
        return new ToolCallContext(
                userId,
                "conversation-7",
                businessType,
                null,
                ToolCallEventSink.noop());
    }

    private ToolCallArguments arguments(String rawJson) {
        try {
            return new ToolCallArguments(rawJson, OBJECT_MAPPER.readTree(rawJson));
        } catch (JsonProcessingException exception) {
            throw new AssertionError(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> payloadFilters(ToolCallResult result) {
        return (Map<String, Object>) result.payload().get("filters");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> payloadRows(ToolCallResult result) {
        return (List<Map<String, Object>>) result.payload().get("rows");
    }

    private static final class CapturingExecutor implements DatabaseQueryExecutor {

        private List<String> fields;
        private LinkedHashMap<String, Object> filters;
        private int limit;
        private int calls;
        private List<Map<String, Object>> rows = List.of();

        @Override
        public List<Map<String, Object>> execute(
                DatabaseQueryConfig config,
                List<String> fields,
                LinkedHashMap<String, Object> filters,
                int limit) {
            this.fields = List.copyOf(fields);
            this.filters = new LinkedHashMap<>(filters);
            this.limit = limit;
            calls++;
            return rows;
        }
    }
}
