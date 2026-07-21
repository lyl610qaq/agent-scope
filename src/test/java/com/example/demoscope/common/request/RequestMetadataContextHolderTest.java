package com.example.demoscope.common.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.demoscope.domain.request.RequestMetadata;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RequestMetadataContextHolderTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-07-21T02:00:00Z"),
            ZoneOffset.UTC);

    @Test
    void createsMetadataFromClockAndRestoresNestedContext() {
        RequestMetadata outer = RequestMetadata.create(CLOCK);
        RequestMetadata inner = new RequestMetadata(
                "request-inner",
                Instant.parse("2026-07-21T03:00:00Z"));

        RequestMetadataContextHolder.runWithContext(outer, () -> {
            assertEquals(
                    outer,
                    RequestMetadataContextHolder.current().orElseThrow());
            RequestMetadataContextHolder.runWithContext(inner, () ->
                    assertEquals(
                            inner,
                            RequestMetadataContextHolder.current().orElseThrow()));
            assertEquals(
                    outer,
                    RequestMetadataContextHolder.current().orElseThrow());
        });

        assertTrue(RequestMetadataContextHolder.current().isEmpty());
        assertEquals(CLOCK.instant(), outer.requestAt());
        assertFalse(outer.requestId().isBlank());
    }

    @Test
    void clearsContextWhenOperationFails() {
        assertThrows(IllegalStateException.class, () ->
                RequestMetadataContextHolder.callWithContext(
                        RequestMetadata.create(CLOCK),
                        () -> {
                            throw new IllegalStateException("boom");
                        }));

        assertTrue(RequestMetadataContextHolder.current().isEmpty());
    }
}
