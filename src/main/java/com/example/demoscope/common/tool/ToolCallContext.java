package com.example.demoscope.common.tool;

import java.util.Objects;
import java.util.UUID;

public record ToolCallContext(
        String userId,
        String conversationId,
        String businessType,
        String businessId,
        UUID toolCallId,
        ToolCallEventSink eventSink) {

    public ToolCallContext {
        eventSink = Objects.requireNonNull(eventSink, "eventSink");
    }

    public ToolCallContext(
            String userId,
            String conversationId,
            String businessType,
            String businessId,
            ToolCallEventSink eventSink) {
        this(userId, conversationId, businessType, businessId, null, eventSink);
    }

    public static ToolCallContext unknown() {
        return new ToolCallContext(null, null, "UNKNOWN", null, ToolCallEventSink.noop());
    }
}
