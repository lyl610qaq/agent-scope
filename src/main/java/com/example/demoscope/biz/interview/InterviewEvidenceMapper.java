package com.example.demoscope.biz.interview;

import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class InterviewEvidenceMapper {

    public List<RawEvidence> map(List<KnowledgeChunk> chunks) {
        List<KnowledgeChunk> copied = List.copyOf(
                Objects.requireNonNull(chunks, "chunks"));
        List<RawEvidence> evidence = new ArrayList<>(copied.size());
        for (int index = 0; index < copied.size(); index++) {
            KnowledgeChunk chunk = Objects.requireNonNull(
                    copied.get(index),
                    "knowledgeChunk");
            evidence.add(new RawEvidence(
                    EvidenceSourceType.RAG,
                    chunk.source(),
                    chunk.source(),
                    chunk.content(),
                    Map.of("origin", "interview_pre_retrieval"),
                    index + 1,
                    null));
        }
        return List.copyOf(evidence);
    }
}
