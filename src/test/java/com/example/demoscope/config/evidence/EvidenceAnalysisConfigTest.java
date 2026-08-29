package com.example.demoscope.config.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.common.jdbc.JdbcEvidenceAnalysisRecorder;
import com.example.demoscope.common.jdbc.JdbcEvidenceAnalysisSchemaInitializer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisEventSink;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.example.demoscope.domain.evidence.EvidenceAnalysisStatus;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class EvidenceAnalysisConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(EvidenceAnalysisConfig.class)
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withBean(Clock.class, Clock::systemUTC);

    @Test
    void enabledAnalysisBuildsJdbcRecorderInitializesSchemaAndPipeline() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        EvidenceAnalysisModel model = request -> null;

        contextRunner
                .withPropertyValues(
                        "agentscope.evidence-analysis.enabled=true")
                .withBean(JdbcOperations.class, () -> jdbc)
                .withBean(
                        TransactionOperations.class,
                        RecordingTransactions::new)
                .withBean(EvidenceAnalysisModel.class, () -> model)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EvidenceAnalysisPipeline.class);
                    assertThat(context)
                            .hasSingleBean(JdbcEvidenceAnalysisRecorder.class);
                    assertThat(context).hasSingleBean(
                            JdbcEvidenceAnalysisSchemaInitializer.class);
                    ArgumentCaptor<String> statements =
                            ArgumentCaptor.forClass(String.class);
                    verify(jdbc, times(9)).execute(statements.capture());
                });
    }

    @Test
    void disabledAnalysisUsesNoopRecorderAndDoesNotRequireJdbc() {
        EvidenceAnalysisModel model = mock(EvidenceAnalysisModel.class);

        contextRunner
                .withPropertyValues(
                        "agentscope.evidence-analysis.enabled=false")
                .withBean(EvidenceAnalysisModel.class, () -> model)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EvidenceAnalysisPipeline.class);
                    assertThat(context)
                            .hasSingleBean(EvidenceAnalysisRecorder.class);
                    assertThat(context).doesNotHaveBean(
                            JdbcEvidenceAnalysisRecorder.class);
                    assertThat(context).doesNotHaveBean(JdbcOperations.class);

                    var result = context.getBean(
                                    EvidenceAnalysisPipeline.class)
                            .analyze(command());
                    assertThat(result.status())
                            .isEqualTo(EvidenceAnalysisStatus.DEGRADED);
                    assertThat(result.failureCode())
                            .isEqualTo(EvidenceAnalysisFailureCode.DISABLED);
                    verifyNoInteractions(model);
                });
    }

    private EvidenceAnalysisCommand command() {
        return new EvidenceAnalysisCommand(
                "user-42",
                "conversation-a",
                "CHAT",
                null,
                0,
                "question",
                List.of(new RawEvidence(
                        EvidenceSourceType.RAG,
                        "guide.md",
                        "Guide",
                        "recalled fact",
                        Map.of(),
                        1,
                        0.9)),
                EvidenceAnalysisEventSink.noop());
    }

    private static final class RecordingTransactions
            implements TransactionOperations {

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(mock(TransactionStatus.class));
        }
    }
}
