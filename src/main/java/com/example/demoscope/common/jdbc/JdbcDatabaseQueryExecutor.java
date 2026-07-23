package com.example.demoscope.common.jdbc;

import com.example.demoscope.biz.database.DatabaseQueryConfig;
import com.example.demoscope.biz.database.DatabaseQueryExecutor;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;

public class JdbcDatabaseQueryExecutor implements DatabaseQueryExecutor {

    private final JdbcOperations jdbc;

    public JdbcDatabaseQueryExecutor(JdbcOperations jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public List<Map<String, Object>> execute(
            DatabaseQueryConfig config,
            List<String> fields,
            LinkedHashMap<String, Object> filters,
            int limit) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(fields, "fields");
        Objects.requireNonNull(filters, "filters");
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("fields must not be empty");
        }
        for (String field : fields) {
            if (!config.allowedFields().contains(field)) {
                throw new IllegalArgumentException("field is not allowed");
            }
        }
        if (limit <= 0 || limit > config.maxLimit()) {
            throw new IllegalArgumentException("limit exceeds configured range");
        }

        StringBuilder sql = new StringBuilder("select ")
                .append(String.join(", ", fields))
                .append(" from ")
                .append(config.tableName());
        List<Object> arguments = new ArrayList<>(filters.size() + 1);
        if (!filters.isEmpty()) {
            sql.append(" where ");
            int index = 0;
            for (Map.Entry<String, Object> filter : filters.entrySet()) {
                validateFilter(config, filter);
                if (index > 0) {
                    sql.append(" and ");
                }
                sql.append(filter.getKey()).append(" = ?");
                arguments.add(filter.getValue());
                index++;
            }
        }
        if (config.defaultOrderBy() != null) {
            sql.append(" order by ").append(config.defaultOrderBy());
        }
        sql.append(" limit ?");
        arguments.add(limit);
        return jdbc.queryForList(sql.toString(), arguments.toArray());
    }

    private void validateFilter(
            DatabaseQueryConfig config,
            Map.Entry<String, Object> filter) {
        String field = filter.getKey();
        boolean isAllowed = config.allowedFilterFields().contains(field)
                || Objects.equals(config.userScopeField(), field);
        if (!isAllowed) {
            throw new IllegalArgumentException("filter field is not allowed");
        }
        if (!isScalar(filter.getValue())) {
            throw new IllegalArgumentException("filter value must be a JDBC scalar");
        }
    }

    private boolean isScalar(Object value) {
        if (value instanceof Float number && !Float.isFinite(number)) {
            return false;
        }
        if (value instanceof Double number && !Double.isFinite(number)) {
            return false;
        }
        return value instanceof String
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof UUID
                || value instanceof Enum<?>
                || value instanceof Temporal
                || value instanceof Date
                || value instanceof Character;
    }
}
