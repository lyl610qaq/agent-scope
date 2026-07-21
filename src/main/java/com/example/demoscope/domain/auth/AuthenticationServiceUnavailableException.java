package com.example.demoscope.domain.auth;

public class AuthenticationServiceUnavailableException
        extends RuntimeException {

    public AuthenticationServiceUnavailableException(String message) {
        super(message);
    }

    public AuthenticationServiceUnavailableException(
            String message,
            Throwable cause) {
        super(message, cause);
    }
}
