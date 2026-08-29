package com.example.demoscope.domain.evidence;

@FunctionalInterface
public interface EvidenceAnalysisRecorder {

    void record(EvidenceAnalysisRecord record);
}
