package com.example.demoscope.domain.evidence;

import java.util.Objects;

public class EvidenceAnalysisModelException extends RuntimeException {

    private final EvidenceAnalysisFailureCode code;

    public EvidenceAnalysisModelException(
            EvidenceAnalysisFailureCode code,
            String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public EvidenceAnalysisModelException(
            EvidenceAnalysisFailureCode code,
            String message,
            Throwable cause) {
        super(message, cause);
        this.code = Objects.requireNonNull(code, "code");
    }

    public EvidenceAnalysisFailureCode code() {
        return code;
    }
}
