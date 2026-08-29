package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import com.example.demoscope.domain.evidence.EvidenceModelRequest;
import com.example.demoscope.domain.evidence.EvidenceModelResponse;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.example.demoscope.domain.request.RequestMetadata;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class EvidenceAnalysisPipelineTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-23T10:00:00Z"),
            ZoneOffset.UTC);
    private static final UUID BATCH_ID = UUID.fromString(
            "00000000-0000-0000-0000-000000000501");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void analyzesOncePersistsAllItemsAndEmitsLifecycleEvents() {
        RecordingModel model = new RecordingModel();
        RecordingRecorder recorder = new RecordingRecorder();
        RecordingEventSink events = new RecordingEventSink();
        EvidenceAnalysisPipeline pipeline = pipeline(
                model,
                recorder,
                true);
        EvidenceAnalysisCommand command = command(
                List.of(
                        raw("a", "content-a"),
                        raw("b", "content-b")),
                events);

        EvidenceAnalysisResult result =
                RequestMetadataContextHolder.callWithContext(
                        new RequestMetadata(
                                "request-501",
                                CLOCK.instant()),
                        () -> pipeline.analyze(command));

        assertThat(model.requests).hasSize(1);
        assertThat(recorder.records).singleElement()
                .satisfies(record -> {
                    assertThat(record.requestId()).isEqualTo("request-501");
                    assertThat(record.command().rawEvidence()).hasSize(2);
                    assertThat(record.result().decisions()).hasSize(2);
                });
        assertThat(events.events).containsExactly("started", "completed");
        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.SUCCESS);
        assertThat(result.batchId()).isEqualTo(BATCH_ID);
    }

    @Test
    void modelFailureDegradesAndRecorderFailureDoesNotChangeAnswer() {
        EvidenceAnalysisModel model = request -> {
            throw new EvidenceAnalysisModelException(
                    EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                    "timed out");
        };
        EvidenceAnalysisRecorder recorder = record -> {
            throw new IllegalStateException("database unavailable");
        };
        RecordingEventSink events = new RecordingEventSink();

        EvidenceAnalysisResult result = pipeline(model, recorder, true)
                .analyze(command(
                        List.of(raw("a", "content")),
                        events));

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.DEGRADED);
        assertThat(result.failureCode())
                .isEqualTo(EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT);
        assertThat(result.selectedEvidence()).hasSize(1);
        assertThat(events.events).containsExactly("started", "degraded");
    }

    @Test
    void emptyEvidenceDoesNotCallModelButIsPersistedAndCompleted() {
        RecordingModel model = new RecordingModel();
        RecordingRecorder recorder = new RecordingRecorder();
        RecordingEventSink events = new RecordingEventSink();

        EvidenceAnalysisResult result = pipeline(model, recorder, true)
                .analyze(command(List.of(raw("blank", " ")), events));

        assertThat(model.requests).isEmpty();
        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.EMPTY);
        assertThat(result.decisions()).hasSize(1);
        assertThat(recorder.records).hasSize(1);
        assertThat(events.events).containsExactly("started", "completed");
    }

    @Test
    void disabledAnalysisUsesRuleFallbackWithoutCallingModel() {
        RecordingModel model = new RecordingModel();

        EvidenceAnalysisResult result = pipeline(
                model,
                record -> {
                },
                false).analyze(command(
                        List.of(raw("a", "content")),
                        EvidenceAnalysisEventSink.noop()));

        assertThat(model.requests).isEmpty();
        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.DEGRADED);
        assertThat(result.failureCode())
                .isEqualTo(EvidenceAnalysisFailureCode.DISABLED);
    }

    @Test
    void eventSinkFailuresDoNotInterruptAnalysis() {
        EvidenceAnalysisEventSink events = new EvidenceAnalysisEventSink() {
            @Override
            public void started(
                    UUID batchId,
                    int round,
                    int sourceCount,
                    int itemCount) {
                throw new IllegalStateException("socket closed");
            }

            @Override
            public void completed(
                    UUID batchId,
                    int selectedCount,
                    int conflictCount,
                    long durationMs) {
                throw new IllegalStateException("socket closed");
            }
        };

        EvidenceAnalysisResult result = pipeline(
                new RecordingModel(),
                record -> {
                },
                true).analyze(command(
                        List.of(raw("a", "content")),
                        events));

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.SUCCESS);
    }

    @Test
    void unexpectedModelFailureUsesInvalidResponseFallback() {
        EvidenceAnalysisModel model = request -> {
            throw new IllegalArgumentException("bad response with secret");
        };

        EvidenceAnalysisResult result = pipeline(
                model,
                record -> {
                },
                true).analyze(command(
                        List.of(raw("a", "content")),
                        EvidenceAnalysisEventSink.noop()));

        assertThat(result.status()).isEqualTo(EvidenceAnalysisStatus.DEGRADED);
        assertThat(result.failureCode()).isEqualTo(
                EvidenceAnalysisFailureCode.INVALID_MODEL_RESPONSE);
        assertThat(result.errorMessage()).doesNotContain("secret");
    }

    @Test
    void structuredLogsDoNotContainRawEvidence() {
        Logger logger = (Logger) LoggerFactory.getLogger(
                EvidenceAnalysisPipeline.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            pipeline(new RecordingModel(), record -> {
            }, true).analyze(command(
                    List.of(raw("a", "TOP_SECRET_RAW_CONTENT")),
                    EvidenceAnalysisEventSink.noop()));

            assertThat(appender.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains(
                            "EVIDENCE_ANALYSIS_STARTED"))
                    .anyMatch(message -> message.contains(
                            "EVIDENCE_ANALYSIS_COMPLETED"))
                    .noneMatch(message -> message.contains(
                            "TOP_SECRET_RAW_CONTENT"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    private EvidenceAnalysisPipeline pipeline(
            EvidenceAnalysisModel model,
            EvidenceAnalysisRecorder recorder,
            boolean enabled) {
        AtomicInteger sequence = new AtomicInteger(1);
        EvidenceAnalysisSettings settings = new EvidenceAnalysisSettings(
                enabled,
                5,
                100,
                2,
                0.55);
        return new EvidenceAnalysisPipeline(
                model,
                recorder,
                new EvidenceNormalizer(() -> UUID.fromString(
                        "00000000-0000-0000-0000-%012d".formatted(
                                sequence.getAndIncrement()))),
                new RuleBasedEvidenceFilter(),
                new EvidenceAnalysisPromptBuilder(
                        objectMapper,
                        settings.maxItemCharacters()),
                new EvidenceAnalysisResponseValidator(
                        objectMapper,
                        settings.minRelevanceScore(),
                        settings.maxSelectedItems()),
                new EvidenceResultAssembler(settings.maxSelectedItems()),
                settings,
                CLOCK,
                () -> BATCH_ID);
    }

    private EvidenceAnalysisCommand command(
            List<RawEvidence> evidence,
            EvidenceAnalysisEventSink events) {
        return new EvidenceAnalysisCommand(
                "user-1",
                "conversation-1",
                "CHAT",
                null,
                0,
                "question",
                evidence,
                events);
    }

    private RawEvidence raw(String ref, String content) {
        return new RawEvidence(
                EvidenceSourceType.RAG,
                ref,
                ref,
                content,
                Map.of(),
                null,
                null);
    }

    private final class RecordingModel implements EvidenceAnalysisModel {

        private final List<EvidenceModelRequest> requests = new ArrayList<>();

        @Override
        public EvidenceModelResponse analyze(EvidenceModelRequest request) {
            requests.add(request);
            ObjectNode root = objectMapper.createObjectNode();
            root.put("summary", "summary");
            ObjectNode fact = root.putArray("keyFacts").addObject();
            fact.put("statement", "fact");
            fact.putArray("evidenceIds")
                    .add(request.evidence().get(0).id().toString());
            fact.put("confidence", 0.9);
            root.putArray("conflicts");
            root.putArray("gaps");
            var assessments = root.putArray("evidenceAssessments");
            var selected = root.putArray("selectedEvidenceIds");
            var rejected = root.putArray("rejectedEvidence");
            for (int index = 0; index < request.evidence().size(); index++) {
                UUID id = request.evidence().get(index).id();
                ObjectNode assessment = assessments.addObject();
                assessment.put("evidenceId", id.toString());
                assessment.put("relevanceScore", index == 0 ? 0.9 : 0.1);
                if (index == 0) {
                    selected.add(id.toString());
                } else {
                    ObjectNode rejection = rejected.addObject();
                    rejection.put("evidenceId", id.toString());
                    rejection.put("reason", "MODEL_NOT_RELEVANT");
                }
            }
            return new EvidenceModelResponse(
                    "qwen3:8b",
                    "response-1",
                    root.toString(),
                    10,
                    5,
                    15,
                    "{}");
        }
    }

    private static final class RecordingRecorder
            implements EvidenceAnalysisRecorder {

        private final List<EvidenceAnalysisRecord> records =
                new ArrayList<>();

        @Override
        public void record(EvidenceAnalysisRecord record) {
            records.add(record);
        }
    }

    private static final class RecordingEventSink
            implements EvidenceAnalysisEventSink {

        private final List<String> events = new ArrayList<>();

        @Override
        public void started(
                UUID batchId,
                int round,
                int sourceCount,
                int itemCount) {
            events.add("started");
        }

        @Override
        public void completed(
                UUID batchId,
                int selectedCount,
                int conflictCount,
                long durationMs) {
            events.add("completed");
        }

        @Override
        public void degraded(
                UUID batchId,
                EvidenceAnalysisFailureCode reason,
                int selectedCount,
                long durationMs) {
            events.add("degraded");
        }
    }
}
