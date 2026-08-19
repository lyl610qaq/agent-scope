package com.example.demoscope.common.user;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Slf4jUserSecurityEventRecorder
        implements UserSecurityEventRecorder {

    private final Logger logger;

    public Slf4jUserSecurityEventRecorder() {
        this(LoggerFactory.getLogger(Slf4jUserSecurityEventRecorder.class));
    }

    Slf4jUserSecurityEventRecorder(Logger logger) {
        this.logger = logger;
    }

    @Override
    public void record(
            String action,
            String result,
            String userId,
            UserAuthErrorCode errorCode) {
        String requestId = RequestMetadataContextHolder.current()
                .map(metadata -> metadata.requestId())
                .orElse("UNKNOWN");
        logger.info(
                "USER_SECURITY_EVENT requestId={} action={} result={} userId={} errorCode={}",
                requestId,
                action,
                result,
                userId == null ? "UNKNOWN" : userId,
                errorCode == null ? "NONE" : errorCode.name());
    }
}
