package com.example.demoscope.common.tool;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ToolCallResult(
        String toolName,
        ToolCallStatus status,
        Map<String, Object> payload,
        String errorMessage,
        int evidenceCount) {

    public ToolCallResult {
        toolName = Objects.requireNonNull(toolName, "toolName");
        status = Objects.requireNonNull(status, "status");
        payload = freezeMap(
                Objects.requireNonNull(payload, "payload"),
                "payload",
                new IdentityHashMap<>());
    }

    public static ToolCallResult success(String toolName, Map<String, Object> payload, int evidenceCount) {
        return new ToolCallResult(toolName, ToolCallStatus.SUCCESS, payload, null, evidenceCount);
    }

    public static ToolCallResult failed(String toolName, String errorMessage) {
        return new ToolCallResult(toolName, ToolCallStatus.FAILED, Map.of(), errorMessage, 0);
    }

    public static ToolCallResult needClarification(String toolName, String message) {
        return new ToolCallResult(toolName, ToolCallStatus.NEED_CLARIFICATION, Map.of("message", message), null, 0);
    }

    private static Map<String, Object> freezeMap(
            Map<?, ?> source,
            String path,
            IdentityHashMap<Object, Boolean> ancestors) {
        enterContainer(source, path, ancestors);
        try {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException(
                            "non-string tool call payload key at " + path);
                }
                copy.put(key, freezeValue(entry.getValue(), path + "." + key, ancestors));
            }
            return Collections.unmodifiableMap(copy);
        } finally {
            ancestors.remove(source);
        }
    }

    private static Object freezeValue(
            Object value,
            String path,
            IdentityHashMap<Object, Boolean> ancestors) {
        if (value == null || isJsonScalar(value)) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            return freezeMap(map, path, ancestors);
        }
        if (value instanceof Collection<?> collection) {
            return freezeCollection(collection, path, ancestors);
        }
        if (value.getClass().isArray()) {
            return freezeArray(value, path, ancestors);
        }
        throw new IllegalArgumentException(
                "unsupported tool call payload value at " + path + ": " + value.getClass().getName());
    }

    private static List<Object> freezeCollection(
            Collection<?> source,
            String path,
            IdentityHashMap<Object, Boolean> ancestors) {
        enterContainer(source, path, ancestors);
        try {
            List<Object> copy = new ArrayList<>(source.size());
            int index = 0;
            for (Object value : source) {
                copy.add(freezeValue(value, path + "[" + index + "]", ancestors));
                index++;
            }
            return Collections.unmodifiableList(copy);
        } finally {
            ancestors.remove(source);
        }
    }

    private static List<Object> freezeArray(
            Object source,
            String path,
            IdentityHashMap<Object, Boolean> ancestors) {
        enterContainer(source, path, ancestors);
        try {
            int length = Array.getLength(source);
            List<Object> copy = new ArrayList<>(length);
            for (int index = 0; index < length; index++) {
                copy.add(freezeValue(Array.get(source, index), path + "[" + index + "]", ancestors));
            }
            return Collections.unmodifiableList(copy);
        } finally {
            ancestors.remove(source);
        }
    }

    private static void enterContainer(
            Object container,
            String path,
            IdentityHashMap<Object, Boolean> ancestors) {
        if (ancestors.put(container, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("cyclic tool call payload value at " + path);
        }
    }

    private static boolean isJsonScalar(Object value) {
        return value instanceof String
                || value instanceof Boolean
                || value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof BigInteger
                || value instanceof BigDecimal;
    }
}
