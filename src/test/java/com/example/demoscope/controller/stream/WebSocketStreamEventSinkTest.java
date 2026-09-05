package com.example.demoscope.controller.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisFailureCode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WebSocketStreamEventSinkTest {

    @Test
    void adaptsToolAndEvidenceEventsAndCarriesRoundToFinishEvent() {
        List<StreamMessage> messages = new ArrayList<>();
        WebSocketStreamEventSink sink =
                new WebSocketStreamEventSink(messages::add);
        UUID batchId = UUID.fromString(
                "00000000-0000-0000-0000-000000000702");

        sink.started("query_database", "querying");
        sink.finished("query_database", ToolCallStatus.SUCCESS, 2);
        sink.started(batchId, 3, 2, 5);
        sink.completed(batchId, 3, 0, 41);

        assertThat(messages)
                .extracting(StreamMessage::type)
                .containsExactly(
                        "tool_call_started",
                        "tool_call_finished",
                        "evidence_analysis_started",
                        "evidence_analysis_completed");
        assertThat(messages.get(3).round()).isEqualTo(3);
        assertThat(messages.get(3).selectedCount()).isEqualTo(3);
        assertThat(messages.get(3).conflictCount()).isZero();
    }

    @Test
    void adaptsToolCallIdsAndDegradedEvidenceAnalysis() {
        List<StreamMessage> messages = new ArrayList<>();
        WebSocketStreamEventSink sink =
                new WebSocketStreamEventSink(messages::add);
        UUID toolCallId = UUID.fromString(
                "00000000-0000-0000-0000-000000000703");
        UUID batchId = UUID.fromString(
                "00000000-0000-0000-0000-000000000704");

        sink.started(toolCallId, "query_database", "querying");
        sink.finished(
                toolCallId,
                "query_database",
                ToolCallStatus.FAILED,
                0);
        sink.started(batchId, 4, 1, 2);
        sink.degraded(
                batchId,
                EvidenceAnalysisFailureCode.OLLAMA_TIMEOUT,
                1,
                15000);

        assertThat(messages.get(0).toolCallId())
                .isEqualTo(toolCallId.toString());
        assertThat(messages.get(1).toolCallId())
                .isEqualTo(toolCallId.toString());
        assertThat(messages.get(3).type())
                .isEqualTo("evidence_analysis_degraded");
        assertThat(messages.get(3).round()).isEqualTo(4);
        assertThat(messages.get(3).reason()).isEqualTo("OLLAMA_TIMEOUT");
    }

    @Test
    void finishWithoutStartedUsesRoundZeroAndDoesNotFail() {
        List<StreamMessage> messages = new ArrayList<>();
        WebSocketStreamEventSink sink =
                new WebSocketStreamEventSink(messages::add);
        UUID batchId = UUID.fromString(
                "00000000-0000-0000-0000-000000000705");

        sink.completed(batchId, 0, 0, 1);

        assertThat(messages).singleElement().satisfies(message -> {
            assertThat(message.type())
                    .isEqualTo("evidence_analysis_completed");
            assertThat(message.round()).isZero();
        });
    }

    @Test
    void suppressesOnlyEvidenceEventsWhenTheyAreDisabled() {
        List<StreamMessage> messages = new ArrayList<>();
        WebSocketStreamEventSink sink =
                new WebSocketStreamEventSink(messages::add, false);
        UUID batchId = UUID.fromString(
                "00000000-0000-0000-0000-000000000706");

        sink.started("query_database", "querying");
        sink.started(batchId, 2, 1, 3);
        sink.completed(batchId, 2, 0, 8);
        sink.finished("query_database", ToolCallStatus.SUCCESS, 2);

        assertThat(messages)
                .extracting(StreamMessage::type)
                .containsExactly(
                        "tool_call_started",
                        "tool_call_finished");
    }
}
