package com.example.demoscope.common.tool;

/**
 * Receives pre-sanitized tool-call audit records.
 *
 * <p>Before creating a record, callers must remove API keys, Authorization values, passwords,
 * and other secrets from {@code rawArgumentsJson}, {@code rawResultJson}, and {@code
 * errorMessage}. Persistent recorders are lossless boundaries and do not infer, redact, or
 * rewrite audit content.
 */
public interface ToolCallRecorder {

    void record(ToolCallRecord record);
}
