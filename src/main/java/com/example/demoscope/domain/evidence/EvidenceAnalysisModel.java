package com.example.demoscope.domain.evidence;

@FunctionalInterface
public interface EvidenceAnalysisModel {

    EvidenceModelResponse analyze(EvidenceModelRequest request);
}
