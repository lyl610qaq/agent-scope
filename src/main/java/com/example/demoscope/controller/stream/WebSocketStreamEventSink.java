package com.example.demoscope.controller.stream;

import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WebSocketStreamEventSink
        implements ToolCallEventSink {

    private static final Logger log = LoggerFactory.getLogger(
            WebSocketStreamEventSink.class);

    private final Consumer<StreamMessage> emitter;
    private final boolean evidenceEventsEnabled;
    private final ConcurrentMap<UUID, Integer> batchRounds =
            new ConcurrentHashMap<>();

    public WebSocketStreamEventSink(Consumer<StreamMessage> emitter) {
        this(emitter, true);
    }

    public WebSocketStreamEventSink(
            Consumer<StreamMessage> emitter,
            boolean evidenceEventsEnabled) {
        this.emitter = Objects.requireNonNull(emitter, "emitter");
        this.evidenceEventsEnabled = evidenceEventsEnabled;
    }

    @Override
    public void started(String toolName, String message) {
        emit(StreamMessage.toolCallStarted(toolName, message));
    }

    @Override
    public void finished(
            String toolName,
            ToolCallStatus status,
            int evidenceCount) {
        emit(StreamMessage.toolCallFinished(
                toolName,
                Objects.requireNonNull(status, "status").name(),
                evidenceCount));
    }

    @Override
    public void started(
            UUID toolCallId,
            String toolName,
            String message) {
        emit(StreamMessage.toolCallStarted(
                toolCallId,
                toolName,
                message));
    }

    @Override
    public void finished(
            UUID toolCallId,
            String toolName,
            ToolCallStatus status,
            int evidenceCount) {
        emit(StreamMessage.toolCallFinished(
                toolCallId,
                toolName,
                Objects.requireNonNull(status, "status").name(),
                evidenceCount));
    }

    @Override
    public void started(
            UUID batchId,
            int round,
            int sourceCount,
            int itemCount) {
        if (!evidenceEventsEnabled) {
            return;
        }
        UUID id = Objects.requireNonNull(batchId, "batchId");
        batchRounds.put(id, round);
        emit(StreamMessage.evidenceAnalysisStarted(
                id,
                round,
                sourceCount,
                itemCount));
    }

    @Override
    public void completed(
            UUID batchId,
            int selectedCount,
            int conflictCount,
            long durationMs) {
        if (!evidenceEventsEnabled) {
            return;
        }
        UUID id = Objects.requireNonNull(batchId, "batchId");
        emit(StreamMessage.evidenceAnalysisCompleted(
                id,
                takeRound(id),
                selectedCount,
                conflictCount,
                durationMs));
    }

    @Override
    public void degraded(
            UUID batchId,
            EvidenceAnalysisFailureCode reason,
            int selectedCount,
            long durationMs) {
        if (!evidenceEventsEnabled) {
            return;
        }
        UUID id = Objects.requireNonNull(batchId, "batchId");
        emit(StreamMessage.evidenceAnalysisDegraded(
                id,
                takeRound(id),
                Objects.requireNonNull(reason, "reason").name(),
                selectedCount,
                durationMs));
    }

    private int takeRound(UUID batchId) {
        Integer round = batchRounds.remove(batchId);
        if (round == null) {
            log.debug(
                    "Evidence analysis finish event has no start event: batchId={}",
                    batchId);
            return 0;
        }
        return round;
    }

    private void emit(StreamMessage message) {
        emitter.accept(message);
    }
}
