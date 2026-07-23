package com.example.demoscope.common.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ToolCallContextHolderTest {

    @Test
    void restoresPreviousContextAfterCall() {
        ToolCallContext outer = new ToolCallContext("user-1", "conv-1", "CHAT", null, ToolCallEventSink.noop());
        ToolCallContext inner = new ToolCallContext("user-2", null, "INTERVIEW", "interview-1", ToolCallEventSink.noop());

        ToolCallContextHolder.runWithContext(outer, () -> {
            assertThat(ToolCallContextHolder.current()).isEqualTo(outer);
            ToolCallContextHolder.runWithContext(inner,
                    () -> assertThat(ToolCallContextHolder.current()).isEqualTo(inner));
            assertThat(ToolCallContextHolder.current()).isEqualTo(outer);
        });

        assertThat(ToolCallContextHolder.current().businessType()).isEqualTo("UNKNOWN");
    }

    @Test
    void restoresPreviousContextWhenActionThrows() {
        ToolCallContext outer = new ToolCallContext("user-1", "conv-1", "CHAT", null, ToolCallEventSink.noop());
        ToolCallContext inner = new ToolCallContext("user-2", null, "INTERVIEW", "interview-1", ToolCallEventSink.noop());

        ToolCallContextHolder.runWithContext(outer, () -> {
            assertThatThrownBy(() -> ToolCallContextHolder.runWithContext(inner, () -> {
                throw new IllegalStateException("boom");
            }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("boom");
            assertThat(ToolCallContextHolder.current()).isEqualTo(outer);
        });

        assertThat(ToolCallContextHolder.current().businessType()).isEqualTo("UNKNOWN");
    }

    @Test
    void keepsFiveArgumentConstructionCompatibleAndCarriesOptionalToolCallId() {
        ToolCallContext legacy = new ToolCallContext(
                "user-1",
                "conv-1",
                "CHAT",
                "business-1",
                ToolCallEventSink.noop());
        UUID toolCallId = UUID.fromString("00000000-0000-0000-0000-000000000099");
        ToolCallContext associated = new ToolCallContext(
                "user-1",
                "conv-1",
                "CHAT",
                "business-1",
                toolCallId,
                ToolCallEventSink.noop());

        assertThat(legacy.toolCallId()).isNull();
        assertThat(associated.toolCallId()).isEqualTo(toolCallId);
        assertThat(ToolCallContext.unknown().toolCallId()).isNull();
    }
}
