package com.example.demoscope.biz.chat;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.memory.MemoryContext;
import java.util.Objects;

public final class ChatEvidenceAnalyzer {

    private final ChatEvidenceMapper mapper;
    private final EvidenceAnalysisPipeline pipeline;

    public ChatEvidenceAnalyzer(
            ChatEvidenceMapper mapper,
            EvidenceAnalysisPipeline pipeline) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    }

    public EvidenceAnalysisResult analyze(
            String userId,
            String conversationId,
            String query,
            MemoryContext context,
            EvidenceAnalysisEventSink eventSink) {
        EvidenceAnalysisEventSink effectiveSink = eventSink == null
                ? EvidenceAnalysisEventSink.noop()
                : eventSink;
        return pipeline.analyze(new EvidenceAnalysisCommand(
                userId,
                conversationId,
                "CHAT",
                null,
                0,
                query,
                mapper.map(context),
                effectiveSink));
    }
}
