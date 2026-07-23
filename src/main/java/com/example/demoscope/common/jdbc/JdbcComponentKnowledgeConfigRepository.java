package com.example.demoscope.common.jdbc;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

public class JdbcComponentKnowledgeConfigRepository
        implements ComponentKnowledgeConfigRepository {

    private static final TypeReference<List<String>> STRING_LIST =
            new TypeReference<>() {
            };

    private final JdbcOperations jdbc;
    private final ObjectMapper objectMapper;

    public JdbcComponentKnowledgeConfigRepository(
            JdbcOperations jdbc,
            ObjectMapper objectMapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public List<ComponentKnowledgeConfig> findAllEnabled() {
        return List.copyOf(jdbc.query("""
                select
                    component_code,
                    component_name,
                    aliases_json,
                    official_domains_json,
                    official_entry_urls_json,
                    stackoverflow_tags_json,
                    backend_keywords_json,
                    priority,
                    enabled
                from ai_component_knowledge_config
                where enabled = true
                order by priority desc, component_code asc
                """, rowMapper()));
    }

    private RowMapper<ComponentKnowledgeConfig> rowMapper() {
        return (resultSet, rowNumber) -> {
            String componentCode = resultSet.getString("component_code");
            try {
                return new ComponentKnowledgeConfig(
                        componentCode,
                        resultSet.getString("component_name"),
                        readList(componentCode, "aliases_json",
                                resultSet.getString("aliases_json")),
                        readList(componentCode, "official_domains_json",
                                resultSet.getString("official_domains_json")),
                        readList(componentCode, "official_entry_urls_json",
                                resultSet.getString("official_entry_urls_json")),
                        readList(componentCode, "stackoverflow_tags_json",
                                resultSet.getString("stackoverflow_tags_json")),
                        readList(componentCode, "backend_keywords_json",
                                resultSet.getString("backend_keywords_json")),
                        resultSet.getInt("priority"),
                        resultSet.getBoolean("enabled"));
            } catch (IllegalArgumentException | NullPointerException exception) {
                throw new IllegalStateException(
                        "Invalid component knowledge config: " + componentCode,
                        exception);
            }
        };
    }

    private List<String> readList(
            String componentCode,
            String column,
            String json) {
        try {
            List<String> values = objectMapper.readValue(json, STRING_LIST);
            if (values == null) {
                throw new IllegalStateException("JSON array is null");
            }
            for (int index = 0; index < values.size(); index++) {
                String value = values.get(index);
                if (value == null || value.isBlank()) {
                    throw new IllegalStateException(
                            "JSON array contains a blank element at index " + index);
                }
            }
            return values;
        } catch (JsonProcessingException | IllegalStateException exception) {
            throw new IllegalStateException(
                    "Could not parse " + column
                            + " for component " + componentCode,
                    exception);
        }
    }
}
