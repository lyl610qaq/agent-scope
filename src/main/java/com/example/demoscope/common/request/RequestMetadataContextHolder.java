package com.example.demoscope.common.request;

import com.example.demoscope.domain.request.RequestMetadata;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class RequestMetadataContextHolder {

    private static final ThreadLocal<RequestMetadata> CONTEXT = new ThreadLocal<>();

    private RequestMetadataContextHolder() {
    }

    public static Optional<RequestMetadata> current() {
        return Optional.ofNullable(CONTEXT.get());
    }

    public static RequestMetadata currentOrCreate(Clock clock) {
        return current().orElseGet(() -> RequestMetadata.create(clock));
    }

    public static void runWithContext(
            RequestMetadata metadata,
            Runnable operation) {
        Objects.requireNonNull(operation, "operation");
        callWithContext(metadata, () -> {
            operation.run();
            return null;
        });
    }

    public static <T> T callWithCurrentOrNew(
            Clock clock,
            Supplier<T> operation) {
        Objects.requireNonNull(operation, "operation");
        RequestMetadata current = CONTEXT.get();
        return current == null
                ? callWithContext(RequestMetadata.create(clock), operation)
                : operation.get();
    }

    public static <T> T callWithContext(
            RequestMetadata metadata,
            Supplier<T> operation) {
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(operation, "operation");
        RequestMetadata previous = CONTEXT.get();
        CONTEXT.set(metadata);
        try {
            return operation.get();
        } finally {
            if (previous == null) {
                CONTEXT.remove();
            } else {
                CONTEXT.set(previous);
            }
        }
    }
}
