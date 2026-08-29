package com.example.demoscope.common.jdbc;

import java.util.Objects;
import org.springframework.jdbc.core.JdbcOperations;

public final class JdbcEvidenceAnalysisSchemaInitializer {

    private final JdbcOperations jdbc;

    public JdbcEvidenceAnalysisSchemaInitializer(JdbcOperations jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public void initializeSchema() {
        jdbc.execute("""
                create table if not exists agent_evidence_analysis_batch (
                    id uuid primary key,
                    request_id text not null,
                    user_id text,
                    conversation_id text,
                    business_type text not null,
                    business_id text,
                    agent_round integer not null check (agent_round >= 0),
                    query_text text not null,
                    status varchar(16) not null
                        check (status in ('SUCCESS', 'DEGRADED', 'EMPTY')),
                    summary text,
                    key_facts_json jsonb not null default '[]'::jsonb,
                    conflicts_json jsonb not null default '[]'::jsonb,
                    gaps_json jsonb not null default '[]'::jsonb,
                    total_count integer not null check (total_count >= 0),
                    selected_count integer not null
                        check (selected_count >= 0),
                    model_name text,
                    duration_ms bigint not null check (duration_ms >= 0),
                    error_message text,
                    created_at timestamptz not null,
                    check (selected_count <= total_count)
                )
                """);
        jdbc.execute("""
                create table if not exists agent_evidence_analysis_item (
                    id uuid primary key,
                    batch_id uuid not null
                        references agent_evidence_analysis_batch(id),
                    source_type varchar(32) not null
                        check (source_type in
                            ('RAG', 'MEMORY', 'TAVILY', 'DATABASE')),
                    source_ref text,
                    source_title text,
                    raw_content text not null,
                    metadata_json jsonb not null default '{}'::jsonb,
                    content_hash char(64) not null,
                    retrieval_rank integer,
                    retrieval_score double precision,
                    relevance_score double precision,
                    selected boolean not null,
                    decision_reason text not null,
                    created_at timestamptz not null,
                    check (retrieval_rank is null or retrieval_rank >= 1),
                    check (retrieval_score is null or
                        (retrieval_score >= 0.0 and retrieval_score <= 1.0)),
                    check (relevance_score is null or
                        (relevance_score >= 0.0 and relevance_score <= 1.0))
                )
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_request_idx
                    on agent_evidence_analysis_batch (request_id)
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_user_time_idx
                    on agent_evidence_analysis_batch (user_id, created_at desc)
                """);
        jdbc.execute("""
                create index if not exists
                    evidence_analysis_conversation_time_idx
                    on agent_evidence_analysis_batch
                    (conversation_id, created_at desc)
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_business_time_idx
                    on agent_evidence_analysis_batch
                    (business_type, created_at desc)
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_item_batch_idx
                    on agent_evidence_analysis_item (batch_id)
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_item_source_idx
                    on agent_evidence_analysis_item (source_type, source_ref)
                """);
        jdbc.execute("""
                create index if not exists evidence_analysis_item_hash_idx
                    on agent_evidence_analysis_item (content_hash)
                """);
    }
}
