package com.example.demoscope.constant.tool;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import java.util.List;

public final class DefaultComponentKnowledgeConfigs {

    private static final List<ComponentKnowledgeConfig> VALUES =
            createValues();

    public static List<ComponentKnowledgeConfig> values() {
        return VALUES;
    }

    private static List<ComponentKnowledgeConfig> createValues() {
        return List.of(
                component(
                        "spring-boot",
                        "Spring Boot",
                        List.of("spring boot", "springboot"),
                        List.of("docs.spring.io"),
                        List.of("https://docs.spring.io/spring-boot/"),
                        List.of("spring-boot"),
                        List.of("spring boot", "autoconfiguration", "starter"),
                        100),
                component(
                        "spring-framework",
                        "Spring Framework",
                        List.of("spring", "spring core"),
                        List.of("docs.spring.io"),
                        List.of("https://docs.spring.io/spring-framework/reference/"),
                        List.of("spring", "spring-framework"),
                        List.of("spring", "ioc", "dependency injection"),
                        90),
                component(
                        "spring-websocket",
                        "Spring WebSocket",
                        List.of("spring websocket", "spring ws", "stomp websocket"),
                        List.of("docs.spring.io"),
                        List.of(
                                "https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                        List.of("spring-websocket", "spring", "websocket"),
                        List.of("websocket", "stomp", "handshake", "TextWebSocketHandler"),
                        100),
                component(
                        "spring-security",
                        "Spring Security",
                        List.of("spring security"),
                        List.of("docs.spring.io"),
                        List.of("https://docs.spring.io/spring-security/reference/"),
                        List.of("spring-security"),
                        List.of("authentication", "authorization", "security filter chain"),
                        105),
                component(
                        "mybatis",
                        "MyBatis",
                        List.of("mybatis"),
                        List.of("mybatis.org"),
                        List.of("https://mybatis.org/mybatis-3/"),
                        List.of("mybatis"),
                        List.of("mapper", "resultmap", "dynamic sql"),
                        90),
                component(
                        "mybatis-plus",
                        "MyBatis-Plus",
                        List.of("mybatis plus", "mp"),
                        List.of("baomidou.com"),
                        List.of("https://baomidou.com/"),
                        List.of("mybatis-plus"),
                        List.of("base mapper", "wrapper", "mybatis plus"),
                        95),
                component(
                        "ruoyi",
                        "RuoYi",
                        List.of("ruoyi", "\u82e5\u4f9d"),
                        List.of("ruoyi.vip"),
                        List.of("https://ruoyi.vip/"),
                        List.of("ruoyi"),
                        List.of("ruoyi", "ruoyi cloud plus", "\u82e5\u4f9d"),
                        100),
                component(
                        "sa-token",
                        "Sa-Token",
                        List.of("sa token", "satoken"),
                        List.of("sa-token.cc"),
                        List.of("https://sa-token.cc/doc.html"),
                        List.of("sa-token"),
                        List.of("satoken", "stputil", "token session"),
                        100),
                component(
                        "redisson",
                        "Redisson",
                        List.of("redisson"),
                        List.of("redisson.pro"),
                        List.of("https://redisson.pro/docs/"),
                        List.of("redisson"),
                        List.of("redisson", "rlock", "distributed lock"),
                        95),
                component(
                        "redis",
                        "Redis",
                        List.of("redis"),
                        List.of("redis.io"),
                        List.of("https://redis.io/docs/latest/"),
                        List.of("redis"),
                        List.of("redis", "cache", "pubsub"),
                        90),
                component(
                        "postgresql",
                        "PostgreSQL",
                        List.of("postgres", "postgresql"),
                        List.of("postgresql.org"),
                        List.of("https://www.postgresql.org/docs/current/"),
                        List.of("postgresql"),
                        List.of("postgresql", "sql", "explain"),
                        90),
                component(
                        "pgvector",
                        "pgvector",
                        List.of("pg vector", "postgres vector"),
                        List.of("github.com"),
                        List.of("https://github.com/pgvector/pgvector"),
                        List.of("pgvector"),
                        List.of("pgvector", "vector similarity", "hnsw"),
                        95),
                component(
                        "nacos",
                        "Nacos",
                        List.of("nacos"),
                        List.of("nacos.io"),
                        List.of("https://nacos.io/docs/latest/"),
                        List.of("nacos"),
                        List.of("nacos", "service discovery", "configuration center"),
                        90),
                component(
                        "kafka",
                        "Apache Kafka",
                        List.of("kafka"),
                        List.of("kafka.apache.org"),
                        List.of("https://kafka.apache.org/documentation/"),
                        List.of("apache-kafka"),
                        List.of("kafka", "consumer", "producer"),
                        90),
                component(
                        "rabbitmq",
                        "RabbitMQ",
                        List.of("rabbit mq", "rabbitmq"),
                        List.of("rabbitmq.com"),
                        List.of("https://www.rabbitmq.com/docs"),
                        List.of("rabbitmq"),
                        List.of("rabbitmq", "amqp", "exchange"),
                        90),
                component(
                        "openai-api",
                        "OpenAI API",
                        List.of("openai", "openai api"),
                        List.of("platform.openai.com"),
                        List.of("https://platform.openai.com/docs/"),
                        List.of("openai-api"),
                        List.of("openai api", "function calling", "tool calling"),
                        100),
                component(
                        "langchain4j",
                        "LangChain4j",
                        List.of("langchain4j"),
                        List.of("docs.langchain4j.dev"),
                        List.of("https://docs.langchain4j.dev/"),
                        List.of("langchain4j"),
                        List.of("langchain4j", "chat model", "ai services"),
                        95));
    }

    private static ComponentKnowledgeConfig component(
            String componentCode,
            String componentName,
            List<String> aliases,
            List<String> officialDomains,
            List<String> officialEntryUrls,
            List<String> stackOverflowTags,
            List<String> backendKeywords,
            int priority) {
        return new ComponentKnowledgeConfig(
                componentCode,
                componentName,
                aliases,
                officialDomains,
                officialEntryUrls,
                stackOverflowTags,
                backendKeywords,
                priority,
                true);
    }

    private DefaultComponentKnowledgeConfigs() {
    }
}
