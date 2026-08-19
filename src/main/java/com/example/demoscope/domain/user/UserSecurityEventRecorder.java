package com.example.demoscope.domain.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;

public interface UserSecurityEventRecorder {

    void record(
            String action,
            String result,
            String userId,
            UserAuthErrorCode errorCode);
}
