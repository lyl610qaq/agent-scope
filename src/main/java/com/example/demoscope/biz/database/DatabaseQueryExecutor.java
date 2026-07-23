package com.example.demoscope.biz.database;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public interface DatabaseQueryExecutor {

    List<Map<String, Object>> execute(
            DatabaseQueryConfig config,
            List<String> fields,
            LinkedHashMap<String, Object> filters,
            int limit);
}
