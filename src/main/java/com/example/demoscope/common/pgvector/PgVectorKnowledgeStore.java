package com.example.demoscope.common.pgvector;

import com.example.demoscope.domain.rag.KnowledgeChunk;
import com.example.demoscope.domain.rag.KnowledgeRetriever;
import com.example.demoscope.domain.rag.RetrievalSettings;
import com.example.demoscope.domain.rag.SemanticQuery;
import java.util.Comparator;
import java.util.List;

import org.springframework.jdbc.core.JdbcOperations;

public class PgVectorKnowledgeStore implements KnowledgeRetriever {

    private static final int EMBEDDING_DIMENSIONS = 1024;
    private static final String SEARCH_SQL = """
            select source,
                   content,
                   1 - (embedding <=> ?::vector) as similarity
            from knowledge_chunks
            order by embedding <=> ?::vector
            limit ?
            """;
    private static final String SEARCH_BY_DOMAIN_SQL = """
            select source,
                   content,
                   1 - (embedding <=> ?::vector) as similarity
            from knowledge_chunks
            where domain = ?
            order by embedding <=> ?::vector
            limit ?
            """;

    private final JdbcOperations jdbc;
    private final RetrievalSettings settings;

    public PgVectorKnowledgeStore(JdbcOperations jdbc, RetrievalSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    @Override
    public List<KnowledgeChunk> retrieve(SemanticQuery query) {
        String vector = serializeVector(query.embedding());
        List<ScoredKnowledgeChunk> candidates;
        if (query.domain() == null) {
            candidates = jdbc.query(
                    SEARCH_SQL,
                    this::mapCandidate,
                    vector,
                    vector,
                    settings.vectorTopK());
        } else {
            candidates = jdbc.query(
                    SEARCH_BY_DOMAIN_SQL,
                    this::mapCandidate,
                    vector,
                    query.domain(),
                    vector,
                    settings.vectorTopK());
        }

        return candidates.stream()
                .filter(candidate -> candidate.similarity() >= settings.minScore())
                .sorted(Comparator.comparingDouble(ScoredKnowledgeChunk::similarity).reversed())
                .limit(settings.finalTopN())
                .map(ScoredKnowledgeChunk::chunk)
                .toList();
    }

    public void initializeSchema() {
        jdbc.execute("create extension if not exists vector");
        jdbc.execute(createTableSql());
        jdbc.execute("""
                alter table knowledge_chunks
                add column if not exists domain text not null default 'default'
                """);
        jdbc.execute("""
                create index if not exists knowledge_chunks_domain_idx
                on knowledge_chunks (domain)
                """);
    }

    private String createTableSql() {
        return """
                create table if not exists knowledge_chunks (
                    id bigserial primary key,
                    source text not null,
                    domain text not null default 'default',
                    chunk_index integer not null,
                    content text not null,
                    checksum char(64) not null,
                    embedding vector(%d) not null,
                    updated_at timestamptz not null default now(),
                    unique (source, chunk_index)
                )
                """.formatted(EMBEDDING_DIMENSIONS);
    }

    private ScoredKnowledgeChunk mapCandidate(
            java.sql.ResultSet resultSet,
            int rowNumber) throws java.sql.SQLException {
        return new ScoredKnowledgeChunk(
                new KnowledgeChunk(
                        resultSet.getString("source"),
                        resultSet.getString("content")),
                resultSet.getDouble("similarity"));
    }

    public static String serializeVector(float[] vector) {
        StringBuilder serialized = new StringBuilder(vector.length * 8).append('[');
        for (int index = 0; index < vector.length; index++) {
            if (index > 0) {
                serialized.append(',');
            }
            serialized.append(vector[index]);
        }
        return serialized.append(']').toString();
    }

    private record ScoredKnowledgeChunk(KnowledgeChunk chunk, double similarity) {
    }
}
