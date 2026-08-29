package com.example.demoscope.biz.evidence;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModelException;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.evidence.EvidenceAnalysisSettings;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceItem;
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.example.demoscope.domain.request.RequestMetadata;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EvidenceAnalysisPipeline {

    private static final Logger log = LoggerFactory.getLogger(
            EvidenceAnalysisPipeline.class);

    private final EvidenceAnalysisModel model;
    private final EvidenceAnalysisRecorder recorder;
    private final EvidenceNormalizer normalizer;
    private final RuleBasedEvidenceFilter filter;
    private final EvidenceAnalysisPromptBuilder promptBuilder;
    private final EvidenceAnalysisResponseValidator validator;
    private final EvidenceResultAssembler assembler;
    private final EvidenceAnalysisSettings settings;
    private final Clock clock;
    private final Supplier<UUID> idSupplier;

    public EvidenceAnalysisPipeline(
            EvidenceAnalysisModel model,
            EvidenceAnalysisRecorder recorder,
            EvidenceNormalizer normalizer,
            RuleBasedEvidenceFilter filter,
            EvidenceAnalysisPromptBuilder promptBuilder,
            EvidenceAnalysisResponseValidator validator,
            EvidenceResultAssembler assembler,
            EvidenceAnalysisSettings settings,
            Clock clock,
            Supplier<UUID> idSupplier) {
        this.model = Objects.requireNonNull(model, "model");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.normalizer = Objects.requireNonNull(normalizer, "normalizer");
        this.filter = Objects.requireNonNull(filter, "filter");
        this.promptBuilder = Objects.requireNonNull(
                promptBuilder,
                "promptBuilder");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.assembler = Objects.requireNonNull(assembler, "assembler");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
    }

    public EvidenceAnalysisResult analyze(EvidenceAnalysisCommand command) {
        Objects.requireNonNull(command, "command");
        UUID batchId = Objects.requireNonNull(
                idSupplier.get(),
                "generated batch id");
        Instant createdAt = clock.instant();
        RequestMetadata request =
                RequestMetadataContextHolder.currentOrCreate(clock);
        List<EvidenceItem> allItems = normalizer.normalize(
                command.rawEvidence());
        EvidenceFilterResult filtered = filter.filter(
                allItems,
                settings.maxInputItems());

        log.info(
                "event=EVIDENCE_ANALYSIS_STARTED requestId={} batchId={} businessType={} businessId={} round={} sourceCount={} itemCount={}",
                request.requestId(),
                batchId,
                command.businessType(),
                command.businessId(),
                command.agentRound(),
                distinctSourceCount(allItems),
                allItems.size());
        emitStartedSafely(command.eventSink(), batchId, command, allItems);

        long startedNanos = System.nanoTime();
        EvidenceAnalysisResult result;
        if (filtered.candidates().isEmpty()) {
            result = assembler.empty(
                    batchId,
                    allItems,
                    filtered.rejections(),
                    elapsedMillis(startedNanos));
        } else if (!settings.enabled()) {
            result = assembler.degraded(
                    batchId,
                    allItems,
                    filtered.candidates(),
                    filtered.rejections(),
                    EvidenceAnalysisFailureCode.DISABLED,
                    "evidence analysis disabled",
                    elapsedMillis(startedNanos));
        } else {
            result = analyzeOrDegrade(
                    batchId,
                    command,
                    allItems,
                    filtered,
                    startedNanos);
        }

        recordSafely(new EvidenceAnalysisRecord(
                request.requestId(),
                createdAt,
                command,
                result));
        emitFinishedSafely(command.eventSink(), result);
        logFinished(request, command, result);
        return result;
    }

    private EvidenceAnalysisResult analyzeOrDegrade(
            UUID batchId,
            EvidenceAnalysisCommand command,
            List<EvidenceItem> allItems,
            EvidenceFilterResult filtered,
            long startedNanos) {
        try {
            EvidenceModelRequest request = promptBuilder.build(
                    batchId,
                    command.businessType(),
                    command.agentRound(),
                    command.queryText(),
                    filtered.candidates());
            EvidenceModelResponse response = model.analyze(request);
            ValidatedEvidenceAnalysis validated = validator.validate(
                    response.content(),
                    filtered.candidates());
            return assembler.success(
                    batchId,
                    allItems,
                    filtered.rejections(),
                    validated,
                    response.modelName(),
                    elapsedMillis(startedNanos));
        } catch (EvidenceAnalysisModelException exception) {
            return assembler.degraded(
                    batchId,
                    allItems,
                    filtered.candidates(),
                    filtered.rejections(),
                    exception.code(),
                    stableFailureMessage(exception.code()),
                    elapsedMillis(startedNanos));
        } catch (RuntimeException exception) {
            return assembler.degraded(
                    batchId,
                    allItems,
                    filtered.candidates(),
                    filtered.rejections(),
                    EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE,
                    stableFailureMessage(
                            EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE),
                    elapsedMillis(startedNanos));
        }
    }

    private void emitStartedSafely(
            EvidenceAnalysisEventSink eventSink,
            UUID batchId,
            EvidenceAnalysisCommand command,
            List<EvidenceItem> allItems) {
        try {
            eventSink.started(
                    batchId,
                    command.agentRound(),
                    distinctSourceCount(allItems),
                    allItems.size());
        } catch (RuntimeException exception) {
            log.warn(
                    "event=EVIDENCE_ANALYSIS_EVENT_FAILED phase=started batchId={} exceptionType={}",
                    batchId,
                    exception.getClass().getSimpleName());
        }
    }

    private void emitFinishedSafely(
            EvidenceAnalysisEventSink eventSink,
            EvidenceAnalysisResult result) {
        try {
            if (result.status() == EvidenceAnalysisStatus.DEGRADED) {
                eventSink.degraded(
                        result.batchId(),
                        result.failureCode(),
                        result.selectedEvidence().size(),
                        result.durationMs());
            } else {
                eventSink.completed(
                        result.batchId(),
                        result.selectedEvidence().size(),
                        result.conflicts().size(),
                        result.durationMs());
            }
        } catch (RuntimeException exception) {
            log.warn(
                    "event=EVIDENCE_ANALYSIS_EVENT_FAILED phase=finished batchId={} exceptionType={}",
                    result.batchId(),
                    exception.getClass().getSimpleName());
        }
    }

    private void recordSafely(EvidenceAnalysisRecord record) {
        try {
            recorder.record(record);
        } catch (RuntimeException exception) {
            log.warn(
                    "event=EVIDENCE_ANALYSIS_PERSIST_FAILED requestId={} batchId={} exceptionType={}",
                    record.requestId(),
                    record.result().batchId(),
                    exception.getClass().getSimpleName());
        }
    }

    private void logFinished(
            RequestMetadata request,
            EvidenceAnalysisCommand command,
            EvidenceAnalysisResult result) {
        if (result.status() == EvidenceAnalysisStatus.DEGRADED) {
            log.warn(
                    "event=EVIDENCE_ANALYSIS_DEGRADED requestId={} batchId={} businessType={} businessId={} round={} selectedCount={} durationMs={} failureCode={}",
                    request.requestId(),
                    result.batchId(),
                    command.businessType(),
                    command.businessId(),
                    command.agentRound(),
                    result.selectedEvidence().size(),
                    result.durationMs(),
                    result.failureCode());
        } else {
            log.info(
                    "event=EVIDENCE_ANALYSIS_COMPLETED requestId={} batchId={} businessType={} businessId={} round={} status={} selectedCount={} conflictCount={} durationMs={} modelName={}",
                    request.requestId(),
                    result.batchId(),
                    command.businessType(),
                    command.businessId(),
                    command.agentRound(),
                    result.status(),
                    result.selectedEvidence().size(),
                    result.conflicts().size(),
                    result.durationMs(),
                    result.modelName());
        }
    }

    private int distinctSourceCount(List<EvidenceItem> items) {
        return (int) items.stream()
                .map(EvidenceItem::sourceType)
                .distinct()
                .count();
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(
                0L,
                (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private String stableFailureMessage(
            EvidenceAnalysisFailureCode failureCode) {
        return "Evidence analysis failed: " + failureCode.name();
    }
}
