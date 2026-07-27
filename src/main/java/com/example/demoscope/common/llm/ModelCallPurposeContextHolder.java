package com.example.demoscope.common.llm;

import java.util.Objects;
import java.util.function.Supplier;

public final class ModelCallPurposeContextHolder {

    private static final ThreadLocal<ModelCallPurpose> PURPOSE = new ThreadLocal<>();

    private ModelCallPurposeContextHolder() {
    }

    public static ModelCallPurpose current() {
        ModelCallPurpose purpose = PURPOSE.get();
        return purpose == null ? ModelCallPurpose.UNSPECIFIED : purpose;
    }

    public static void runWithPurpose(ModelCallPurpose purpose, Runnable runnable) {
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(runnable, "runnable");
        callWithPurpose(purpose, () -> {
            runnable.run();
            return null;
        });
    }

    public static <T> T callWithPurpose(ModelCallPurpose purpose, Supplier<T> supplier) {
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(supplier, "supplier");
        ModelCallPurpose previous = PURPOSE.get();
        PURPOSE.set(purpose);
        try {
            return supplier.get();
        } finally {
            if (previous == null) {
                PURPOSE.remove();
            } else {
                PURPOSE.set(previous);
            }
        }
    }
}
