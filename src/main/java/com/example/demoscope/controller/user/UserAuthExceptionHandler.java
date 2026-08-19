package com.example.demoscope.controller.user;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.UserAuthException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

@RestControllerAdvice
public final class UserAuthExceptionHandler {

    @ExceptionHandler(UserAuthException.class)
    ResponseEntity<ErrorResponse> userAuth(UserAuthException exception) {
        return response(status(exception.code()), exception.code(), exception.getMessage());
    }

    @ExceptionHandler(UnauthenticatedUserException.class)
    ResponseEntity<ErrorResponse> unauthorized() {
        return response(
                HttpStatus.UNAUTHORIZED,
                UserAuthErrorCode.AUTH_INVALID_TOKEN,
                "invalid authentication token");
    }

    @ExceptionHandler(AuthenticationServiceUnavailableException.class)
    ResponseEntity<ErrorResponse> unavailable() {
        return response(
                HttpStatus.SERVICE_UNAVAILABLE,
                UserAuthErrorCode.USER_SERVICE_UNAVAILABLE,
                "user service unavailable");
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            HttpMessageNotReadableException.class
    })
    ResponseEntity<ErrorResponse> invalidRequest(Exception ignored) {
        return response(
                HttpStatus.BAD_REQUEST,
                UserAuthErrorCode.USER_INVALID_REQUEST,
                "invalid request");
    }

    private ResponseEntity<ErrorResponse> response(
            HttpStatus status,
            UserAuthErrorCode code,
            String message) {
        String requestId = RequestMetadataContextHolder.current()
                .map(metadata -> metadata.requestId())
                .orElse("UNKNOWN");
        return ResponseEntity.status(status).body(new ErrorResponse(
                code.name(),
                message,
                requestId));
    }

    private HttpStatus status(UserAuthErrorCode code) {
        return switch (code) {
            case USER_INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case USER_USERNAME_CONFLICT, USER_PHONE_CONFLICT ->
                    HttpStatus.CONFLICT;
            case AUTH_INVALID_CREDENTIALS, AUTH_INVALID_TOKEN ->
                    HttpStatus.UNAUTHORIZED;
            case AUTH_LOGIN_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case USER_SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    public record ErrorResponse(
            String code,
            String message,
            String requestId) {
    }
}
