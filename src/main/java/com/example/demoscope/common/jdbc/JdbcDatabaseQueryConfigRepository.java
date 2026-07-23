package com.example.demoscope.common.jdbc;

import com.example.demoscope.biz.database.DatabaseQueryConfig;
import com.example.demoscope.biz.database.DatabaseQueryConfigRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

public class JdbcDatabaseQueryConfigRepository
        implements DatabaseQueryConfigRepository {

    private static final TypeReference<List<String>> STRING_LIST =
            new TypeReference<>() {
            };
    private static final String SELECT_SQL = """
            select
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
                enabled
            from ai_database_query_config
            where enabled = true and query_code = ?
            """;

    private final JdbcOperations jdbc;
    private final ObjectMapper objectMapper;

    public JdbcDatabaseQueryConfigRepository(
            JdbcOperations jdbc,
            ObjectMapper objectMapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public Optional<DatabaseQueryConfig> findEnabledByCode(String queryCode) {
        Objects.requireNonNull(queryCode, "queryCode");
        String normalizedCode = queryCode.strip();
        if (normalizedCode.isEmpty()) {
            throw new IllegalArgumentException("queryCode must not be blank");
        }
        List<DatabaseQueryConfig> configs =
                jdbc.query(SELECT_SQL, rowMapper(), normalizedCode);
        if (configs == null || configs.isEmpty()) {
            return Optional.empty();
        }
        if (configs.size() != 1) {
            throw new IllegalStateException(
                    "Multiple enabled database query configs found for queryCode");
        }
        return Optional.of(configs.get(0));
    }

    private RowMapper<DatabaseQueryConfig> rowMapper() {
        return (resultSet, rowNumber) -> {
            String queryCode = resultSet.getString("query_code");
            try {
                return new DatabaseQueryConfig(
                        queryCode,
                        resultSet.getString("business_type"),
                        resultSet.getString("description"),
                        resultSet.getString("table_name"),
                        readList(
                                queryCode,
                                "allowed_fields_json",
                                resultSet.getString("allowed_fields_json")),
                        readList(
                                queryCode,
                                "allowed_filter_fields_json",
                                resultSet.getString("allowed_filter_fields_json")),
                        readList(
                                queryCode,
                                "required_filter_fields_json",
                                resultSet.getString("required_filter_fields_json")),
                        resultSet.getString("user_scope_field"),
                        resultSet.getString("default_order_by"),
                        resultSet.getInt("max_limit"),
                        resultSet.getBoolean("enabled"));
            } catch (JsonConfigException exception) {
                throw exception;
            } catch (IllegalArgumentException | NullPointerException exception) {
                throw new IllegalStateException(
                        "Invalid database query config: " + queryCode,
                        exception);
            }
        };
    }

    private List<String> readList(
            String queryCode,
            String column,
            String json) {
        try {
            List<String> values = objectMapper.readValue(json, STRING_LIST);
            if (values == null) {
                throw new IllegalArgumentException("array is null");
            }
            for (String value : values) {
                if (value == null || value.isBlank()) {
                    throw new IllegalArgumentException(
                            "array contains a blank element");
                }
            }
            return values;
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new JsonConfigException(
                    "Could not parse " + column + " for query " + queryCode,
                    exception);
        }
    }

    private static final class JsonConfigException extends IllegalStateException {

        private JsonConfigException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
