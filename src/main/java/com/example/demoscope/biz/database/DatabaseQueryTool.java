package com.example.demoscope.biz.database;

import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public class DatabaseQueryTool implements FunctionTool {

    private static final String TOOL_NAME = "query_database";
    private static final Set<String> ALLOWED_ARGUMENTS =
            Set.of("queryCode", "fields", "filters", "limit");
    private static final String UNKNOWN_ARGUMENT_MESSAGE =
            "Raw SQL and unknown arguments are not allowed.";
    private static final String INVALID_ARGUMENT_MESSAGE =
            "Invalid database query arguments.";
    private static final String SAFE_FAILURE_MESSAGE =
            "Database query is unavailable.";
    private static final FunctionToolDefinition DEFINITION = new FunctionToolDefinition(
            TOOL_NAME,
            "Query configured read-only business data using fields and filters from a whitelist.",
            Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "queryCode", Map.of("type", "string"),
                            "fields", Map.of(
                                    "type", "array",
                                    "items", Map.of("type", "string")),
                            "filters", Map.of("type", "object"),
                            "limit", Map.of("type", "integer")),
                    "required", List.of("queryCode"),
                    "additionalProperties", false));

    private final DatabaseQueryConfigRepository repository;
    private final DatabaseQueryExecutor executor;
    private final ObjectMapper objectMapper;
    private final int globalDefaultLimit;

    public DatabaseQueryTool(
            DatabaseQueryConfigRepository repository,
            DatabaseQueryExecutor executor,
            ObjectMapper objectMapper,
            int globalDefaultLimit) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (globalDefaultLimit < 1 || globalDefaultLimit > 100) {
            throw new IllegalArgumentException(
                    "globalDefaultLimit must be between 1 and 100");
        }
        this.globalDefaultLimit = globalDefaultLimit;
    }

    @Override
    public FunctionToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public ToolCallResult execute(
            ToolCallArguments arguments,
            ToolCallContext context) {
        JsonNode root = arguments == null ? null : arguments.json();
        if (root == null || !root.isObject()) {
            return ToolCallResult.failed(TOOL_NAME, INVALID_ARGUMENT_MESSAGE);
        }
        if (hasUnknownArgument(root)) {
            return ToolCallResult.failed(TOOL_NAME, UNKNOWN_ARGUMENT_MESSAGE);
        }

        String queryCode;
        try {
            queryCode = requiredText(root.get("queryCode"));
        } catch (InvalidArgumentsException exception) {
            return ToolCallResult.failed(TOOL_NAME, INVALID_ARGUMENT_MESSAGE);
        }

        DatabaseQueryConfig config;
        try {
            Optional<DatabaseQueryConfig> found = repository.findEnabledByCode(queryCode);
            if (found == null || found.isEmpty() || !found.get().enabled()) {
                return ToolCallResult.failed(TOOL_NAME, SAFE_FAILURE_MESSAGE);
            }
            config = found.get();
        } catch (RuntimeException exception) {
            return ToolCallResult.failed(TOOL_NAME, SAFE_FAILURE_MESSAGE);
        }

        if (!isBusinessAllowed(config, context)) {
            return ToolCallResult.failed(
                    TOOL_NAME,
                    "Database query is not allowed for this business type.");
        }

        List<String> fields;
        LinkedHashMap<String, Object> filters;
        int limit;
        try {
            fields = fields(root.get("fields"), config);
            filters = filters(root.get("filters"), config);
            addUserScope(filters, config, context);
            List<String> missingFilters = missingRequiredFilters(filters, config);
            if (!missingFilters.isEmpty()) {
                return ToolCallResult.needClarification(
                        TOOL_NAME,
                        "Please provide required filters: " + String.join(", ", missingFilters));
            }
            limit = effectiveLimit(root.get("limit"), config);
        } catch (InvalidFieldException exception) {
            return ToolCallResult.failed(TOOL_NAME, "Requested field is not allowed.");
        } catch (InvalidFilterException exception) {
            return ToolCallResult.failed(TOOL_NAME, "Requested filter is not allowed.");
        } catch (MissingUserException exception) {
            return ToolCallResult.failed(
                    TOOL_NAME,
                    "An authenticated user is required for this database query.");
        } catch (InvalidArgumentsException exception) {
            return ToolCallResult.failed(TOOL_NAME, INVALID_ARGUMENT_MESSAGE);
        }

        try {
            List<Map<String, Object>> rows =
                    executor.execute(config, fields, new LinkedHashMap<>(filters), limit);
            if (rows == null) {
                return ToolCallResult.failed(TOOL_NAME, SAFE_FAILURE_MESSAGE);
            }
            List<Map<String, Object>> normalizedRows = normalizeRows(rows, fields, limit);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("queryCode", config.queryCode());
            payload.put("fields", fields);
            payload.put("filters", filters);
            payload.put("limit", limit);
            payload.put("rowCount", normalizedRows.size());
            payload.put("rows", normalizedRows);
            verifyJsonSafe(payload);
            return ToolCallResult.success(
                    TOOL_NAME,
                    payload,
                    normalizedRows.size());
        } catch (RuntimeException exception) {
            return ToolCallResult.failed(TOOL_NAME, SAFE_FAILURE_MESSAGE);
        }
    }

    private boolean hasUnknownArgument(JsonNode root) {
        return root.propertyStream()
                .anyMatch(property -> !ALLOWED_ARGUMENTS.contains(property.getKey()));
    }

    private String requiredText(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw new InvalidArgumentsException();
        }
        String value = node.textValue().strip();
        if (value.isEmpty()) {
            throw new InvalidArgumentsException();
        }
        return value;
    }

    private boolean isBusinessAllowed(
            DatabaseQueryConfig config,
            ToolCallContext context) {
        if ("COMMON".equalsIgnoreCase(config.businessType())) {
            return true;
        }
        return context != null
                && context.businessType() != null
                && config.businessType().equalsIgnoreCase(context.businessType().strip());
    }

    private List<String> fields(
            JsonNode node,
            DatabaseQueryConfig config) {
        if (node == null) {
            return defaultFields(config);
        }
        if (!node.isArray()) {
            throw new InvalidFieldException();
        }
        if (node.isEmpty()) {
            return defaultFields(config);
        }

        Set<String> unique = new LinkedHashSet<>();
        for (JsonNode fieldNode : node) {
            if (!fieldNode.isTextual()) {
                throw new InvalidFieldException();
            }
            String field = fieldNode.textValue().strip();
            if (field.isEmpty()
                    || !config.allowedFields().contains(field)
                    || !unique.add(field)) {
                throw new InvalidFieldException();
            }
        }
        return List.copyOf(unique);
    }

    private List<String> defaultFields(DatabaseQueryConfig config) {
        int count = Math.min(10, config.allowedFields().size());
        return List.copyOf(config.allowedFields().subList(0, count));
    }

    private LinkedHashMap<String, Object> filters(
            JsonNode node,
            DatabaseQueryConfig config) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        if (node == null) {
            return result;
        }
        if (!node.isObject()) {
            throw new InvalidFilterException();
        }

        for (Map.Entry<String, JsonNode> property : node.properties()) {
            String name = property.getKey().strip();
            boolean isUserScope = Objects.equals(name, config.userScopeField());
            if (name.isEmpty()
                    || (!config.allowedFilterFields().contains(name) && !isUserScope)
                    || result.containsKey(name)) {
                throw new InvalidFilterException();
            }
            result.put(name, scalarValue(property.getValue()));
        }
        return result;
    }

    private Object scalarValue(JsonNode value) {
        if (value == null || value.isNull() || value.isContainerNode()) {
            throw new InvalidFilterException();
        }
        if (value.isTextual()) {
            if (value.textValue().isBlank()) {
                throw new InvalidFilterException();
            }
            return value.textValue();
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isNumber()) {
            return value.numberValue();
        }
        throw new InvalidFilterException();
    }

    private void addUserScope(
            LinkedHashMap<String, Object> filters,
            DatabaseQueryConfig config,
            ToolCallContext context) {
        String scopeField = config.userScopeField();
        if (scopeField == null) {
            return;
        }
        if (context == null
                || context.userId() == null
                || context.userId().strip().isEmpty()) {
            throw new MissingUserException();
        }
        filters.remove(scopeField);
        filters.put(scopeField, context.userId().strip());
    }

    private List<String> missingRequiredFilters(
            Map<String, Object> filters,
            DatabaseQueryConfig config) {
        List<String> missing = new ArrayList<>();
        for (String required : config.requiredFilterFields()) {
            if (!filters.containsKey(required)) {
                missing.add(required);
            }
        }
        return missing;
    }

    private int effectiveLimit(
            JsonNode node,
            DatabaseQueryConfig config) {
        int configuredDefault = Math.min(globalDefaultLimit, config.maxLimit());
        if (node == null) {
            return configuredDefault;
        }
        if (!node.isIntegralNumber()) {
            throw new InvalidArgumentsException();
        }
        BigInteger requested = node.bigIntegerValue();
        if (requested.signum() <= 0) {
            return configuredDefault;
        }
        return requested.min(BigInteger.valueOf(configuredDefault)).intValue();
    }

    private List<Map<String, Object>> normalizeRows(
            List<Map<String, Object>> rows,
            List<String> fields,
            int limit) {
        List<Map<String, Object>> normalized =
                new ArrayList<>(Math.min(rows.size(), limit));
        for (Map<String, Object> row : rows) {
            if (row == null) {
                throw new IllegalArgumentException("database row must not be null");
            }
            Map<String, Object> selected = new LinkedHashMap<>();
            for (String field : fields) {
                selected.put(field, normalizeValue(row.get(field)));
            }
            normalized.add(selected);
            if (normalized.size() == limit) {
                break;
            }
        }
        return normalized;
    }

    private Object normalizeValue(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Float number && !Float.isFinite(number)) {
            throw new IllegalArgumentException("non-finite database number");
        }
        if (value instanceof Double number && !Double.isFinite(number)) {
            throw new IllegalArgumentException("non-finite database number");
        }
        if (value instanceof Number) {
            return value;
        }
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        if (value instanceof Enum<?> enumValue) {
            return enumValue.name();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant().toString();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof Time time) {
            return time.toLocalTime().toString();
        }
        if (value instanceof Temporal temporal) {
            return temporal.toString();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Character character) {
            return character.toString();
        }
        throw new IllegalArgumentException("unsupported database value");
    }

    private void verifyJsonSafe(Map<String, Object> payload) {
        try {
            objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("database result is not JSON-safe", exception);
        }
    }

    private static final class InvalidArgumentsException extends RuntimeException {
    }

    private static final class InvalidFieldException extends RuntimeException {
    }

    private static final class InvalidFilterException extends RuntimeException {
    }

    private static final class MissingUserException extends RuntimeException {
    }
}
