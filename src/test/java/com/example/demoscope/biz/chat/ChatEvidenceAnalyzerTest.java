package com.example.demoscope.biz.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.LongTermMemoryCategory;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.rag.KnowledgeChunk;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatEvidenceAnalyzerTest {

    @Test
    void sendsMemoryAndKnowledgeAsOneRoundZeroBatch() {
        EvidenceAnalysisPipeline pipeline = mock(
                EvidenceAnalysisPipeline.class);
        EvidenceAnalysisResult expected = emptyResult();
        when(pipeline.analyze(any())).thenReturn(expected);
        ChatEvidenceAnalyzer analyzer = new ChatEvidenceAnalyzer(
                new ChatEvidenceMapper(),
                pipeline);
        EvidenceAnalysisEventSink eventSink =
                new EvidenceAnalysisEventSink() {
                };

        EvidenceAnalysisResult actual = analyzer.analyze(
                "user-1",
                "conversation-1",
                "question",
                memoryContext(),
                eventSink);

        ArgumentCaptor<EvidenceAnalysisCommand> command =
                ArgumentCaptor.forClass(EvidenceAnalysisCommand.class);
        verify(pipeline, times(1)).analyze(command.capture());
        assertThat(command.getValue().userId()).isEqualTo("user-1");
        assertThat(command.getValue().conversationId())
                .isEqualTo("conversation-1");
        assertThat(command.getValue().businessType()).isEqualTo("CHAT");
        assertThat(command.getValue().businessId()).isNull();
        assertThat(command.getValue().agentRound()).isZero();
        assertThat(command.getValue().queryText()).isEqualTo("question");
        assertThat(command.getValue().rawEvidence()).hasSize(2);
        assertThat(command.getValue().eventSink()).isSameAs(eventSink);
        assertThat(actual).isSameAs(expected);
    }

    @Test
    void replacesNullEventSinkWithNoop() {
        EvidenceAnalysisPipeline pipeline = mock(
                EvidenceAnalysisPipeline.class);
        when(pipeline.analyze(any())).thenReturn(emptyResult());
        ChatEvidenceAnalyzer analyzer = new ChatEvidenceAnalyzer(
                new ChatEvidenceMapper(),
                pipeline);

        analyzer.analyze(
                "user-1",
                "conversation-1",
                "question",
                memoryContext(),
                null);

        ArgumentCaptor<EvidenceAnalysisCommand> command =
                ArgumentCaptor.forClass(EvidenceAnalysisCommand.class);
        verify(pipeline).analyze(command.capture());
        assertThat(command.getValue().eventSink()).isNotNull();
    }

    private MemoryContext memoryContext() {
        Instant now = Instant.parse("2026-08-23T10:00:00Z");
        return new MemoryContext(
                List.of(new MemoryTurn(
                        "short question",
                        "short answer",
                        now)),
                List.of(new LongTermMemory(
                        "memory-1",
                        "user-1",
                        LongTermMemoryCategory.PREFERENCE,
                        "concise answers",
                        "conversation-old",
                        0.9,
                        now,
                        now)),
                List.of(new KnowledgeChunk("guide.md", "knowledge")));
    }

    private EvidenceAnalysisResult emptyResult() {
        return new EvidenceAnalysisResult(
                UUID.fromString(
                        "00000000-0000-0000-0000-000000000101"),
                EvidenceAnalysisStatus.EMPTY,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                0,
                null,
                null);
    }
}
