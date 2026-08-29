package com.example.demoscope.biz.chat;

import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ChatEvidenceMapper {

    public List<RawEvidence> map(MemoryContext context) {
        Objects.requireNonNull(context, "context");
        List<RawEvidence> evidence = new ArrayList<>();

        int memoryRank = 1;
        for (LongTermMemory memory : context.longTermMemories()) {
            Objects.requireNonNull(memory, "longTermMemory");
            String category = Objects.requireNonNull(
                    memory.category(),
                    "memory.category").name();
            evidence.add(new RawEvidence(
                    EvidenceSourceType.MEMORY,
                    memory.id(),
                    category,
                    memory.text(),
                    memoryMetadata(memory, category),
                    memoryRank++,
                    null));
        }

        int knowledgeRank = 1;
        for (KnowledgeChunk chunk : context.knowledgeChunks()) {
            Objects.requireNonNull(chunk, "knowledgeChunk");
            Map<String, Object> metadata = chunk.source() == null
                    ? Map.of()
                    : Map.of("source", chunk.source());
            evidence.add(new RawEvidence(
                    EvidenceSourceType.RAG,
                    chunk.source(),
                    chunk.source(),
                    chunk.content(),
                    metadata,
                    knowledgeRank++,
                    null));
        }
        return List.copyOf(evidence);
    }

    private Map<String, Object> memoryMetadata(
            LongTermMemory memory,
            String category) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("category", category);
        putIfNotNull(
                metadata,
                "sourceConversationId",
                memory.sourceConversationId());
        metadata.put("confidence", memory.confidence());
        if (memory.createdAt() != null) {
            metadata.put("createdAt", memory.createdAt().toString());
        }
        if (memory.updatedAt() != null) {
            metadata.put("updatedAt", memory.updatedAt().toString());
        }
        return Map.copyOf(metadata);
    }

    private void putIfNotNull(
            Map<String, Object> metadata,
            String key,
            Object value) {
        if (value != null) {
            metadata.put(key, value);
        }
    }
}
