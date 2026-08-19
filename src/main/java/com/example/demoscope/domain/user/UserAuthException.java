package com.example.demoscope.domain.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import java.util.Objects;

public class UserAuthException extends RuntimeException {

    private final UserAuthErrorCode code;

    public UserAuthException(UserAuthErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public UserAuthException(
            UserAuthErrorCode code,
            String message,
            Throwable cause) {
        super(message, cause);
        this.code = Objects.requireNonNull(code, "code");
    }

    public UserAuthErrorCode code() {
        return code;
    }
}
