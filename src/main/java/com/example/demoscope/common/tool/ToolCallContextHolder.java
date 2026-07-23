package com.example.demoscope.common.tool;

import java.util.Objects;

public final class ToolCallContextHolder {

    private static final ThreadLocal<ToolCallContext> CURRENT = new ThreadLocal<>();

    private ToolCallContextHolder() {
    }

    public static ToolCallContext current() {
        ToolCallContext context = CURRENT.get();
        return context == null ? ToolCallContext.unknown() : context;
    }

    public static void runWithContext(ToolCallContext context, Runnable action) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(action, "action");

        ToolCallContext previous = CURRENT.get();
        CURRENT.set(context);
        try {
            action.run();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
