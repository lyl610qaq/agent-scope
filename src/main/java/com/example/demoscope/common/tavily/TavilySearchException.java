package com.example.demoscope.common.tavily;

public class TavilySearchException extends IllegalStateException {

    private final Integer statusCode;
    private final String rawResponseJson;

    public TavilySearchException(
            String message,
            Integer statusCode,
            String rawResponseJson) {
        super(message);
        this.statusCode = statusCode;
        this.rawResponseJson = rawResponseJson;
    }

    public TavilySearchException(
            String message,
            Integer statusCode,
            String rawResponseJson,
            Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.rawResponseJson = rawResponseJson;
    }

    public Integer statusCode() {
        return statusCode;
    }

    public String rawResponseJson() {
        return rawResponseJson;
    }
}
