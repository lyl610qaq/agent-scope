package com.example.demoscope.biz.evidence;

/**
 * Stores evidence-search audit data after credentials and authorization headers have been
 * excluded from the request.
 */
public interface EvidenceSearchRecorder {

    void record(EvidenceSearchRecord record);
}
