package com.example.demoscope.biz.database;

import java.util.Optional;

public interface DatabaseQueryConfigRepository {

    Optional<DatabaseQueryConfig> findEnabledByCode(String queryCode);
}
