package com.example.demoscope.domain.evidence;

public enum EvidenceAnalysisFailureCode {
    DISABLED,
    OLLAMA_UNAVAILABLE,
    OLLAMA_TIMEOUT,
    OLLAMA_HTTP_ERROR,
    INVALID_MODEL_RESPONSE,
    PERSISTENCE_FAILED
}
