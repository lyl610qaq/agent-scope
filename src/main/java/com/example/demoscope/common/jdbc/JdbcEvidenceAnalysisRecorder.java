package com.example.demoscope.common.jdbc;

import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceDecision;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcEvidenceAnalysisRecorder
        implements EvidenceAnalysisRecorder {

    private final JdbcOperations jdbc;
    private final TransactionOperations transactions;
    private final ObjectMapper objectMapper;

    public JdbcEvidenceAnalysisRecorder(
            JdbcOperations jdbc,
            TransactionOperations transactions,
            ObjectMapper objectMapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(
                transactions,
                "transactions");
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "objectMapper");
    }

    @Override
    public void record(EvidenceAnalysisRecord record) {
        Objects.requireNonNull(record, "record");
        transactions.executeWithoutResult(status -> {
            insertBatch(record);
            for (EvidenceDecision decision : record.result().decisions()) {
                insertItem(record, decision);
            }
        });
    }

    private void insertBatch(EvidenceAnalysisRecord record) {
        EvidenceAnalysisResult result = record.result();
        int selectedCount = (int) result.decisions().stream()
                .filter(EvidenceDecision::selected)
                .count();
        jdbc.update("""
                insert into agent_evidence_analysis_batch (
                    id, request_id, user_id, conversation_id,
                    business_type, business_id, agent_round, query_text,
                    status, summary, key_facts_json, conflicts_json,
                    gaps_json, total_count, selected_count, model_name,
                    duration_ms, error_message, created_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb),
                          cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, ?, ?)
                """,
                result.batchId(),
                record.requestId(),
                record.command().userId(),
                record.command().conversationId(),
                record.command().businessType(),
                record.command().businessId(),
                record.command().agentRound(),
                sanitizePostgresText(record.command().queryText()),
                result.status().name(),
                sanitizePostgresText(result.summary()),
                writeJson(result.keyFacts()),
                writeJson(result.conflicts()),
                writeJson(result.gaps()),
                result.decisions().size(),
                selectedCount,
                result.modelName(),
                result.durationMs(),
                errorMessage(result),
                record.createdAt());
    }

    private void insertItem(
            EvidenceAnalysisRecord record,
            EvidenceDecision decision) {
        EvidenceItem evidence = decision.evidence();
        jdbc.update("""
                insert into agent_evidence_analysis_item (
                    id, batch_id, source_type, source_ref, source_title,
                    raw_content, metadata_json, content_hash, retrieval_rank,
                    retrieval_score, relevance_score, selected,
                    decision_reason, created_at
                ) values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?, ?)
                """,
                evidence.id(),
                record.result().batchId(),
                evidence.sourceType().name(),
                sanitizePostgresText(evidence.sourceRef()),
                sanitizePostgresText(evidence.sourceTitle()),
                sanitizePostgresText(evidence.rawContent()),
                writeJson(evidence.metadata()),
                evidence.contentHash(),
                evidence.retrievalRank(),
                evidence.retrievalScore(),
                decision.relevanceScore(),
                decision.selected(),
                sanitizePostgresText(decision.reason()),
                record.createdAt());
    }

    private String errorMessage(EvidenceAnalysisResult result) {
        if (result.failureCode() == null) {
            return sanitizePostgresText(result.errorMessage());
        }
        String detail = result.errorMessage() == null
                ? ""
                : result.errorMessage();
        return result.failureCode().name()
                + ": "
                + sanitizePostgresText(detail);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Failed to serialize evidence analysis audit JSON.",
                    exception);
        }
    }

    private String sanitizePostgresText(String value) {
        return value == null ? null : value.replace('\u0000', '\uFFFD');
    }
}
