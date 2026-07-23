package com.example.demoscope.common.jdbc;

import com.example.demoscope.common.tool.ToolCallRecord;
import com.example.demoscope.common.tool.ToolCallRecorder;
import java.time.Clock;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcOperations;

public class JdbcToolCallRecorder implements ToolCallRecorder {

    private final JdbcOperations jdbc;
    @SuppressWarnings("unused")
    private final Clock clock;

    public JdbcToolCallRecorder(JdbcOperations jdbc, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void record(ToolCallRecord record) {
        ToolCallRecord nonNullRecord = Objects.requireNonNull(record, "record");
        jdbc.update(
                """
                        insert into tool_call_records (
                            id,
                            tool_name,
                            business_type,
                            user_id,
                            conversation_id,
                            business_id,
                            raw_arguments_json,
                            raw_result_json,
                            status,
                            error_message,
                            duration_ms,
                            created_at
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                nonNullRecord.id(),
                nonNullRecord.toolName(),
                nonNullRecord.businessType(),
                nonNullRecord.userId(),
                nonNullRecord.conversationId(),
                nonNullRecord.businessId(),
                nonNullRecord.rawArgumentsJson(),
                nonNullRecord.rawResultJson(),
                nonNullRecord.status().name(),
                nonNullRecord.errorMessage(),
                nonNullRecord.durationMs(),
                nonNullRecord.createdAt());
    }
}
