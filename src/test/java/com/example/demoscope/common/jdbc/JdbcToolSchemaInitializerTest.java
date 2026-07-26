package com.example.demoscope.common.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import com.example.demoscope.constant.tool.DefaultComponentKnowledgeConfigs;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;

class JdbcToolSchemaInitializerTest {

    @Test
    void createsToolConfigurationRecordAndEvidenceTablesWithIndexes() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        JdbcToolSchemaInitializer initializer = new JdbcToolSchemaInitializer(jdbc);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        initializer.initializeSchema();

        verify(jdbc, times(8)).execute(sqlCaptor.capture());
        List<String> statements = sqlCaptor.getAllValues();
        assertStatement(statements, """
                create table if not exists ai_component_knowledge_config (
                    id uuid primary key,
                    component_code text not null unique,
                    component_name text not null,
                    aliases_json text not null,
                    official_domains_json text not null,
                    official_entry_urls_json text not null,
                    stackoverflow_tags_json text not null,
                    backend_keywords_json text not null,
                    priority integer not null,
                    enabled boolean not null,
                    created_at timestamptz not null,
                    updated_at timestamptz not null
                )
                """);
        assertStatement(statements, """
                create table if not exists ai_database_query_config (
                    id uuid primary key,
                    query_code text not null unique,
                    business_type text not null,
                    description text not null,
                    table_name text not null,
                    allowed_fields_json text not null,
                    allowed_filter_fields_json text not null,
                    required_filter_fields_json text not null,
                    user_scope_field text,
                    default_order_by text,
                    max_limit integer not null,
                    enabled boolean not null,
                    created_at timestamptz not null,
                    updated_at timestamptz not null
                )
                """);
        assertStatement(statements, """
                create table if not exists tool_call_records (
                    id uuid primary key,
                    tool_name text not null,
                    business_type text not null,
                    user_id text,
                    conversation_id text,
                    business_id text,
                    raw_arguments_json text not null,
                    raw_result_json text not null,
                    status text not null,
                    error_message text,
                    duration_ms bigint not null,
                    created_at timestamptz not null
                )
                """);
        assertStatement(statements, """
                create table if not exists ai_evidence_search_records (
                    id uuid primary key,
                    tool_call_id uuid,
                    component_code text,
                    search_type text not null,
                    query_text text not null,
                    raw_request_json text not null,
                    raw_response_json text not null,
                    matched_urls_json text not null,
                    created_at timestamptz not null
                )
                """);
        assertStatement(statements, """
                create index if not exists tool_call_records_user_time_idx
                on tool_call_records (user_id, created_at desc)
                """);
        assertStatement(statements, """
                create index if not exists tool_call_records_business_time_idx
                on tool_call_records (business_type, created_at desc)
                """);
        assertStatement(statements, """
                create index if not exists tool_call_records_conversation_idx
                on tool_call_records (conversation_id)
                """);
        assertStatement(statements, """
                create index if not exists ai_evidence_search_records_tool_call_idx
                on ai_evidence_search_records (tool_call_id)
                """);
    }

    @Test
    void rejectsNullJdbcOperations() {
        assertThrows(NullPointerException.class, () -> new JdbcToolSchemaInitializer(null));
    }

    @Test
    void initializesStableComponentConfigsWithCompleteSpringWebSocketSeed() throws Exception {
        assertEquals(
                Set.of(
                        "spring-boot",
                        "spring-framework",
                        "spring-websocket",
                        "spring-security",
                        "mybatis",
                        "mybatis-plus",
                        "ruoyi",
                        "sa-token",
                        "redisson",
                        "redis",
                        "postgresql",
                        "pgvector",
                        "nacos",
                        "kafka",
                        "rabbitmq",
                        "openai-api",
                        "langchain4j"),
                DefaultComponentKnowledgeConfigs.values().stream()
                        .map(ComponentKnowledgeConfig::componentCode)
                        .collect(java.util.stream.Collectors.toSet()));

        JdbcOperations jdbc = mock(JdbcOperations.class);
        ObjectMapper objectMapper = new ObjectMapper();
        JdbcToolSchemaInitializer initializer =
                new JdbcToolSchemaInitializer(jdbc, objectMapper);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parametersCaptor =
                ArgumentCaptor.forClass(Object[].class);

        initializer.initializeDefaultComponentConfigs();
        initializer.initializeDefaultComponentConfigs();

        verify(jdbc, times(34)).update(sqlCaptor.capture(), parametersCaptor.capture());
        for (String sql : sqlCaptor.getAllValues()) {
            String normalizedSql = normalizeSql(sql);
            assertTrue(normalizedSql.startsWith(
                    "insert into ai_component_knowledge_config"));
            assertTrue(normalizedSql.contains(
                    "on conflict (component_code) do nothing"));
            assertEquals(
                    10,
                    normalizedSql.chars().filter(character -> character == '?').count());
            assertFalse(normalizedSql.contains("spring-websocket"));
        }

        List<Object[]> allParameters = parametersCaptor.getAllValues();
        Object[] springWebSocket = null;
        Set<String> expectedComponentCodes = Set.of(
                "spring-boot",
                "spring-framework",
                "spring-websocket",
                "spring-security",
                "mybatis",
                "mybatis-plus",
                "ruoyi",
                "sa-token",
                "redisson",
                "redis",
                "postgresql",
                "pgvector",
                "nacos",
                "kafka",
                "rabbitmq",
                "openai-api",
                "langchain4j");
        for (int run = 0; run < 2; run++) {
            Set<String> componentCodes = new HashSet<>();
            for (int index = 0; index < 17; index++) {
                Object[] parameters = allParameters.get(run * 17 + index);
                assertEquals(10, parameters.length);
                String componentCode = (String) parameters[1];
                assertTrue(
                        componentCodes.add(componentCode),
                        "Duplicate componentCode: " + componentCode);
                assertJsonListNotEmpty(objectMapper, (String) parameters[4]);
                assertJsonListNotEmpty(objectMapper, (String) parameters[5]);
                assertJsonListNotEmpty(objectMapper, (String) parameters[7]);
                if (run == 0 && "spring-websocket".equals(componentCode)) {
                    springWebSocket = parameters;
                }
                assertEquals(
                        allParameters.get(index)[0],
                        parameters[0],
                        "Stable UUID changed for " + componentCode);
            }
            assertEquals(expectedComponentCodes, componentCodes);
        }

        assertTrue(springWebSocket != null, "Missing spring-websocket seed");
        assertEquals("Spring WebSocket", springWebSocket[2]);
        assertEquals(
                List.of("spring websocket", "spring ws", "stomp websocket"),
                readJsonList(objectMapper, springWebSocket[3]));
        assertEquals(List.of("docs.spring.io"), readJsonList(objectMapper, springWebSocket[4]));
        assertEquals(
                List.of("https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                readJsonList(objectMapper, springWebSocket[5]));
        assertEquals(
                List.of("spring-websocket", "spring", "websocket"),
                readJsonList(objectMapper, springWebSocket[6]));
        assertEquals(
                List.of("websocket", "stomp", "handshake", "TextWebSocketHandler"),
                readJsonList(objectMapper, springWebSocket[7]));
        assertEquals(100, springWebSocket[8]);
        assertEquals(true, springWebSocket[9]);
    }

    @Test
    void initializesStableDatabaseQueryConfigsForRunnableBusinessQueries() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ObjectMapper objectMapper = new ObjectMapper();
        JdbcToolSchemaInitializer initializer =
                new JdbcToolSchemaInitializer(jdbc, objectMapper);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parametersCaptor =
                ArgumentCaptor.forClass(Object[].class);

        initializeDefaultDatabaseQueryConfigs(initializer);
        initializeDefaultDatabaseQueryConfigs(initializer);

        verify(jdbc, times(6)).update(sqlCaptor.capture(), parametersCaptor.capture());
        for (String sql : sqlCaptor.getAllValues()) {
            String normalizedSql = normalizeSql(sql);
            assertTrue(normalizedSql.startsWith(
                    "insert into ai_database_query_config"));
            assertTrue(normalizedSql.contains(
                    "on conflict (query_code) do nothing"));
            assertEquals(
                    12,
                    normalizedSql.chars().filter(character -> character == '?').count());
            assertFalse(normalizedSql.contains("interview_session_summary"));
        }

        List<Object[]> allParameters = parametersCaptor.getAllValues();
        Set<String> expectedQueryCodes = Set.of(
                "interview_session_summary",
                "llm_call_summary",
                "tool_call_audit_summary");
        Object[] interviewSummary = null;
        Object[] llmSummary = null;
        Object[] toolCallSummary = null;
        for (int run = 0; run < 2; run++) {
            Set<String> queryCodes = new HashSet<>();
            for (int index = 0; index < 3; index++) {
                Object[] parameters = allParameters.get(run * 3 + index);
                assertEquals(12, parameters.length);
                String queryCode = (String) parameters[1];
                assertTrue(queryCodes.add(queryCode), "Duplicate queryCode: " + queryCode);
                if (run == 0 && "interview_session_summary".equals(queryCode)) {
                    interviewSummary = parameters;
                }
                if (run == 0 && "llm_call_summary".equals(queryCode)) {
                    llmSummary = parameters;
                }
                if (run == 0 && "tool_call_audit_summary".equals(queryCode)) {
                    toolCallSummary = parameters;
                }
                assertEquals(
                        allParameters.get(index)[0],
                        parameters[0],
                        "Stable UUID changed for " + queryCode);
            }
            assertEquals(expectedQueryCodes, queryCodes);
        }

        assertTrue(interviewSummary != null, "Missing interview_session_summary seed");
        assertEquals("INTERVIEW", interviewSummary[2]);
        assertEquals("interview_session", interviewSummary[4]);
        assertEquals(
                List.of(
                        "id",
                        "status",
                        "direction",
                        "difficulty",
                        "main_question_count",
                        "answered_question_count",
                        "created_at",
                        "updated_at",
                        "completed_at"),
                readJsonList(objectMapper, interviewSummary[5]));
        assertEquals(
                List.of("id", "status", "direction", "difficulty"),
                readJsonList(objectMapper, interviewSummary[6]));
        assertEquals(List.of(), readJsonList(objectMapper, interviewSummary[7]));
        assertEquals("user_id", interviewSummary[8]);
        assertEquals("created_at desc", interviewSummary[9]);
        assertEquals(50, interviewSummary[10]);
        assertEquals(true, interviewSummary[11]);

        assertTrue(llmSummary != null, "Missing llm_call_summary seed");
        assertEquals("COMMON", llmSummary[2]);
        assertEquals("llm_call_records", llmSummary[4]);
        assertEquals("user_id", llmSummary[8]);
        assertTrue(readJsonList(objectMapper, llmSummary[5]).contains("total_tokens"));
        assertTrue(readJsonList(objectMapper, llmSummary[6]).contains("business_type"));

        assertTrue(toolCallSummary != null, "Missing tool_call_audit_summary seed");
        assertEquals("COMMON", toolCallSummary[2]);
        assertEquals("tool_call_records", toolCallSummary[4]);
        assertEquals("user_id", toolCallSummary[8]);
        assertTrue(readJsonList(objectMapper, toolCallSummary[5]).contains("tool_name"));
        assertTrue(readJsonList(objectMapper, toolCallSummary[6]).contains("status"));
    }

    @Test
    void rejectsNullObjectMapperForSeedSerialization() {
        JdbcOperations jdbc = mock(JdbcOperations.class);

        assertThrows(
                NullPointerException.class,
                () -> new JdbcToolSchemaInitializer(jdbc, null));
    }

    private void assertStatement(List<String> statements, String expected) {
        String normalizedExpected = normalizeSql(expected);
        assertTrue(
                statements.stream()
                        .map(this::normalizeSql)
                        .anyMatch(normalizedExpected::equals),
                () -> "Expected exact SQL statement: " + normalizedExpected);
        assertEquals(
                1,
                statements.stream()
                        .map(this::normalizeSql)
                        .filter(normalizedExpected::equals)
                        .count(),
                () -> "Expected SQL statement exactly once: " + normalizedExpected);
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private void initializeDefaultDatabaseQueryConfigs(
            JdbcToolSchemaInitializer initializer) throws Exception {
        try {
            initializer.getClass()
                    .getMethod("initializeDefaultDatabaseQueryConfigs")
                    .invoke(initializer);
        } catch (NoSuchMethodException exception) {
            // RED: the initializer does not yet expose database query config seeds.
        }
    }

    private void assertJsonListNotEmpty(ObjectMapper objectMapper, String json)
            throws Exception {
        assertTrue(!readJsonList(objectMapper, json).isEmpty(), "Expected non-empty JSON array");
    }

    private List<String> readJsonList(ObjectMapper objectMapper, Object json)
            throws Exception {
        return objectMapper.readValue(
                (String) json,
                new TypeReference<List<String>>() {
                });
    }
}
