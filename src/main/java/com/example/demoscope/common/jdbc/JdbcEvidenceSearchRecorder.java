package com.example.demoscope.common.jdbc;

import com.example.demoscope.biz.evidence.EvidenceSearchRecord;
import com.example.demoscope.biz.evidence.EvidenceSearchRecorder;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;

public class JdbcEvidenceSearchRecorder implements EvidenceSearchRecorder {

    private final JdbcOperations jdbc;
    private final Clock clock;

    public JdbcEvidenceSearchRecorder(JdbcOperations jdbc, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void record(EvidenceSearchRecord record) {
        EvidenceSearchRecord nonNullRecord = Objects.requireNonNull(record, "record");
        jdbc.update(
                """
                        insert into ai_evidence_search_records (
                            id,
                            tool_call_id,
                            component_code,
                            search_type,
                            query_text,
                            raw_request_json,
                            raw_response_json,
                            matched_urls_json,
                            created_at
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(),
                nonNullRecord.toolCallId(),
                nonNullRecord.componentCode(),
                nonNullRecord.searchType(),
                nonNullRecord.queryText(),
                nonNullRecord.rawRequestJson(),
                nonNullRecord.rawResponseJson(),
                nonNullRecord.matchedUrlsJson(),
                clock.instant());
    }
}
