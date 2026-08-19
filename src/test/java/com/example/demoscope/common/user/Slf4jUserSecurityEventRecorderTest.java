package com.example.demoscope.common.user;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.request.RequestMetadata;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

class Slf4jUserSecurityEventRecorderTest {

    @Test
    void recordsOnlyApprovedSecurityFieldsWithRequestId() {
        Logger logger = mock(Logger.class);
        Slf4jUserSecurityEventRecorder recorder =
                new Slf4jUserSecurityEventRecorder(logger);
        RequestMetadata metadata = new RequestMetadata(
                "request-1",
                Instant.parse("2026-08-19T01:00:00Z"));

        RequestMetadataContextHolder.runWithContext(metadata, () ->
                recorder.record(
                        "LOGIN",
                        "FAILED",
                        "user-1",
                        UserAuthErrorCode.AUTH_INVALID_CREDENTIALS));

        verify(logger).info(
                "USER_SECURITY_EVENT requestId={} action={} result={} userId={} errorCode={}",
                "request-1",
                "LOGIN",
                "FAILED",
                "user-1",
                UserAuthErrorCode.AUTH_INVALID_CREDENTIALS.name());
    }
}
