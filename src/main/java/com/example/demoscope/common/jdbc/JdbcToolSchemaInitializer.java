package com.example.demoscope.common.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;

public class JdbcToolSchemaInitializer {

    private static final String INSERT_COMPONENT_SQL = """
            insert into ai_component_knowledge_config (
                id,
                component_code,
                component_name,
                aliases_json,
                official_domains_json,
                official_entry_urls_json,
                stackoverflow_tags_json,
                backend_keywords_json,
                priority,
                enabled,
                created_at,
                updated_at
            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            on conflict (component_code) do nothing
            """;
    private static final String INSERT_DATABASE_QUERY_SQL = """
            insert into ai_database_query_config (
                id,
                query_code,
                business_type,
                description,
                table_name,
                allowed_fields_json,
                allowed_filter_fields_json,
                required_filter_fields_json,
                user_scope_field,
                default_order_by,
                max_limit,
                enabled,
                created_at,
                updated_at
            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            on conflict (query_code) do nothing
            """;

    private static final List<ComponentSeed> DEFAULT_COMPONENT_CONFIGS = List.of(
            seed(
                    "spring-boot",
                    "Spring Boot",
                    List.of("spring boot", "springboot"),
                    List.of("docs.spring.io"),
                    List.of("https://docs.spring.io/spring-boot/"),
                    List.of("spring-boot"),
                    List.of("spring boot", "autoconfiguration", "starter"),
                    100),
            seed(
                    "spring-framework",
                    "Spring Framework",
                    List.of("spring", "spring core"),
                    List.of("docs.spring.io"),
                    List.of("https://docs.spring.io/spring-framework/reference/"),
                    List.of("spring", "spring-framework"),
                    List.of("spring", "ioc", "dependency injection"),
                    90),
            seed(
                    "spring-websocket",
                    "Spring WebSocket",
                    List.of("spring websocket", "spring ws", "stomp websocket"),
                    List.of("docs.spring.io"),
                    List.of(
                            "https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                    List.of("spring-websocket", "spring", "websocket"),
                    List.of("websocket", "stomp", "handshake", "TextWebSocketHandler"),
                    100),
            seed(
                    "spring-security",
                    "Spring Security",
                    List.of("spring security"),
                    List.of("docs.spring.io"),
                    List.of("https://docs.spring.io/spring-security/reference/"),
                    List.of("spring-security"),
                    List.of("authentication", "authorization", "security filter chain"),
                    105),
            seed(
                    "mybatis",
                    "MyBatis",
                    List.of("mybatis"),
                    List.of("mybatis.org"),
                    List.of("https://mybatis.org/mybatis-3/"),
                    List.of("mybatis"),
                    List.of("mapper", "resultmap", "dynamic sql"),
                    90),
            seed(
                    "mybatis-plus",
                    "MyBatis-Plus",
                    List.of("mybatis plus", "mp"),
                    List.of("baomidou.com"),
                    List.of("https://baomidou.com/"),
                    List.of("mybatis-plus"),
                    List.of("base mapper", "wrapper", "mybatis plus"),
                    95),
            seed(
                    "ruoyi",
                    "RuoYi",
                    List.of("ruoyi", "\u82e5\u4f9d"),
                    List.of("ruoyi.vip"),
                    List.of("https://ruoyi.vip/"),
                    List.of("ruoyi"),
                    List.of("ruoyi", "ruoyi cloud plus", "\u82e5\u4f9d"),
                    100),
            seed(
                    "sa-token",
                    "Sa-Token",
                    List.of("sa token", "satoken"),
                    List.of("sa-token.cc"),
                    List.of("https://sa-token.cc/doc.html"),
                    List.of("sa-token"),
                    List.of("satoken", "stputil", "token session"),
                    100),
            seed(
                    "redisson",
                    "Redisson",
                    List.of("redisson"),
                    List.of("redisson.pro"),
                    List.of("https://redisson.pro/docs/"),
                    List.of("redisson"),
                    List.of("redisson", "rlock", "distributed lock"),
                    95),
            seed(
                    "redis",
                    "Redis",
                    List.of("redis"),
                    List.of("redis.io"),
                    List.of("https://redis.io/docs/latest/"),
                    List.of("redis"),
                    List.of("redis", "cache", "pubsub"),
                    90),
            seed(
                    "postgresql",
                    "PostgreSQL",
                    List.of("postgres", "postgresql"),
                    List.of("postgresql.org"),
                    List.of("https://www.postgresql.org/docs/current/"),
                    List.of("postgresql"),
                    List.of("postgresql", "sql", "explain"),
                    90),
            seed(
                    "pgvector",
                    "pgvector",
                    List.of("pg vector", "postgres vector"),
                    List.of("github.com"),
                    List.of("https://github.com/pgvector/pgvector"),
                    List.of("pgvector"),
                    List.of("pgvector", "vector similarity", "hnsw"),
                    95),
            seed(
                    "nacos",
                    "Nacos",
                    List.of("nacos"),
                    List.of("nacos.io"),
                    List.of("https://nacos.io/docs/latest/"),
                    List.of("nacos"),
                    List.of("nacos", "service discovery", "configuration center"),
                    90),
            seed(
                    "kafka",
                    "Apache Kafka",
                    List.of("kafka"),
                    List.of("kafka.apache.org"),
                    List.of("https://kafka.apache.org/documentation/"),
                    List.of("apache-kafka"),
                    List.of("kafka", "consumer", "producer"),
                    90),
            seed(
                    "rabbitmq",
                    "RabbitMQ",
                    List.of("rabbit mq", "rabbitmq"),
                    List.of("rabbitmq.com"),
                    List.of("https://www.rabbitmq.com/docs"),
                    List.of("rabbitmq"),
                    List.of("rabbitmq", "amqp", "exchange"),
                    90),
            seed(
                    "openai-api",
                    "OpenAI API",
                    List.of("openai", "openai api"),
                    List.of("platform.openai.com"),
                    List.of("https://platform.openai.com/docs/"),
                    List.of("openai-api"),
                    List.of("openai api", "function calling", "tool calling"),
                    100),
            seed(
                    "langchain4j",
                    "LangChain4j",
                    List.of("langchain4j"),
                    List.of("docs.langchain4j.dev"),
                    List.of("https://docs.langchain4j.dev/"),
                    List.of("langchain4j"),
                    List.of("langchain4j", "chat model", "ai services"),
                    95));
    private static final List<DatabaseQuerySeed> DEFAULT_DATABASE_QUERY_CONFIGS = List.of(
            databaseSeed(
                    "interview_session_summary",
                    "INTERVIEW",
                    "Interview session summary",
                    "interview_session",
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
                    List.of("id", "status", "direction", "difficulty"),
                    List.of(),
                    "user_id",
                    "created_at desc",
                    50),
            databaseSeed(
                    "llm_call_summary",
                    "COMMON",
                    "LLM call usage summary",
                    "llm_call_records",
                    List.of(
                            "id",
                            "conversation_id",
                            "business_type",
                            "business_id",
                            "model_name",
                            "endpoint",
                            "streaming",
                            "response_id",
                            "prompt_tokens",
                            "completion_tokens",
                            "total_tokens",
                            "status",
                            "error_message",
                            "started_at",
                            "completed_at"),
                    List.of(
                            "conversation_id",
                            "business_type",
                            "business_id",
                            "model_name",
                            "endpoint",
                            "streaming",
                            "response_id",
                            "status"),
                    List.of(),
                    "user_id",
                    "started_at desc",
                    50),
            databaseSeed(
                    "tool_call_audit_summary",
                    "COMMON",
                    "Tool call audit summary",
                    "tool_call_records",
                    List.of(
                            "id",
                            "tool_name",
                            "business_type",
                            "conversation_id",
                            "business_id",
                            "status",
                            "error_message",
                            "duration_ms",
                            "created_at"),
                    List.of(
                            "tool_name",
                            "business_type",
                            "conversation_id",
                            "business_id",
                            "status"),
                    List.of(),
                    "user_id",
                    "created_at desc",
                    50));

    private final JdbcOperations jdbc;
    private final ObjectMapper objectMapper;

    public JdbcToolSchemaInitializer(JdbcOperations jdbc) {
        this(jdbc, new ObjectMapper());
    }

    public JdbcToolSchemaInitializer(
            JdbcOperations jdbc,
            ObjectMapper objectMapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public void initializeSchema() {
        jdbc.execute("""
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
        jdbc.execute("""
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
        jdbc.execute("""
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
        jdbc.execute("""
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
        jdbc.execute("""
                create index if not exists tool_call_records_user_time_idx
                on tool_call_records (user_id, created_at desc)
                """);
        jdbc.execute("""
                create index if not exists tool_call_records_business_time_idx
                on tool_call_records (business_type, created_at desc)
                """);
        jdbc.execute("""
                create index if not exists tool_call_records_conversation_idx
                on tool_call_records (conversation_id)
                """);
        jdbc.execute("""
                create index if not exists ai_evidence_search_records_tool_call_idx
                on ai_evidence_search_records (tool_call_id)
                """);
    }

    public void initializeDefaultComponentConfigs() {
        for (ComponentSeed seed : DEFAULT_COMPONENT_CONFIGS) {
            jdbc.update(
                    INSERT_COMPONENT_SQL,
                    stableId(seed.componentCode()),
                    seed.componentCode(),
                    seed.componentName(),
                    writeJson(seed.componentCode(), "aliases", seed.aliases()),
                    writeJson(seed.componentCode(), "officialDomains", seed.officialDomains()),
                    writeJson(
                            seed.componentCode(),
                            "officialEntryUrls",
                            seed.officialEntryUrls()),
                    writeJson(
                            seed.componentCode(),
                            "stackOverflowTags",
                            seed.stackOverflowTags()),
                    writeJson(
                            seed.componentCode(),
                            "backendKeywords",
                            seed.backendKeywords()),
                    seed.priority(),
                    true);
        }
    }

    public void initializeDefaultDatabaseQueryConfigs() {
        for (DatabaseQuerySeed seed : DEFAULT_DATABASE_QUERY_CONFIGS) {
            jdbc.update(
                    INSERT_DATABASE_QUERY_SQL,
                    stableDatabaseQueryId(seed.queryCode()),
                    seed.queryCode(),
                    seed.businessType(),
                    seed.description(),
                    seed.tableName(),
                    writeJson(seed.queryCode(), "allowedFields", seed.allowedFields()),
                    writeJson(
                            seed.queryCode(),
                            "allowedFilterFields",
                            seed.allowedFilterFields()),
                    writeJson(
                            seed.queryCode(),
                            "requiredFilterFields",
                            seed.requiredFilterFields()),
                    seed.userScopeField(),
                    seed.defaultOrderBy(),
                    seed.maxLimit(),
                    true);
        }
    }

    private String writeJson(
            String configCode,
            String fieldName,
            List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Could not serialize " + fieldName
                            + " for configuration " + configCode,
                    exception);
        }
    }

    private static UUID stableId(String componentCode) {
        return UUID.nameUUIDFromBytes(
                ("ai-component:" + componentCode)
                        .getBytes(StandardCharsets.UTF_8));
    }

    private static UUID stableDatabaseQueryId(String queryCode) {
        return UUID.nameUUIDFromBytes(
                ("ai-database-query:" + queryCode)
                        .getBytes(StandardCharsets.UTF_8));
    }

    private static ComponentSeed seed(
            String componentCode,
            String componentName,
            List<String> aliases,
            List<String> officialDomains,
            List<String> officialEntryUrls,
            List<String> stackOverflowTags,
            List<String> backendKeywords,
            int priority) {
        return new ComponentSeed(
                componentCode,
                componentName,
                List.copyOf(aliases),
                List.copyOf(officialDomains),
                List.copyOf(officialEntryUrls),
                List.copyOf(stackOverflowTags),
                List.copyOf(backendKeywords),
                priority);
    }

    private static DatabaseQuerySeed databaseSeed(
            String queryCode,
            String businessType,
            String description,
            String tableName,
            List<String> allowedFields,
            List<String> allowedFilterFields,
            List<String> requiredFilterFields,
            String userScopeField,
            String defaultOrderBy,
            int maxLimit) {
        return new DatabaseQuerySeed(
                queryCode,
                businessType,
                description,
                tableName,
                List.copyOf(allowedFields),
                List.copyOf(allowedFilterFields),
                List.copyOf(requiredFilterFields),
                userScopeField,
                defaultOrderBy,
                maxLimit);
    }

    private record ComponentSeed(
            String componentCode,
            String componentName,
            List<String> aliases,
            List<String> officialDomains,
            List<String> officialEntryUrls,
            List<String> stackOverflowTags,
            List<String> backendKeywords,
            int priority) {
    }

    private record DatabaseQuerySeed(
            String queryCode,
            String businessType,
            String description,
            String tableName,
            List<String> allowedFields,
            List<String> allowedFilterFields,
            List<String> requiredFilterFields,
            String userScopeField,
            String defaultOrderBy,
            int maxLimit) {
    }
}
