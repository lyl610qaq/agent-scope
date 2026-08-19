package com.example.demoscope.config.auth;

import com.example.demoscope.constant.auth.AuthConstants;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.auth")
public class AuthProperties {

    private boolean enabled = true;
    private String anonymousUserId = AuthConstants.DEFAULT_ANONYMOUS_USER_ID;
    private String tokenHeader = AuthConstants.DEFAULT_TOKEN_HEADER;
    private Duration sessionTtl = Duration.ofDays(7);
    private String redisKeyPrefix = "agentscope:auth";
    private int loginMaxFailures = 5;
    private Duration loginFailureWindow = Duration.ofMinutes(10);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAnonymousUserId() {
        return anonymousUserId;
    }

    public void setAnonymousUserId(String anonymousUserId) {
        this.anonymousUserId = requireText(
                anonymousUserId,
                "anonymous-user-id");
    }

    public String getTokenHeader() {
        return tokenHeader;
    }

    public void setTokenHeader(String tokenHeader) {
        this.tokenHeader = requireText(tokenHeader, "token-header");
    }

    public Duration getSessionTtl() {
        return sessionTtl;
    }

    public void setSessionTtl(Duration sessionTtl) {
        this.sessionTtl = requirePositive(sessionTtl, "session-ttl");
    }

    public String getRedisKeyPrefix() {
        return redisKeyPrefix;
    }

    public void setRedisKeyPrefix(String redisKeyPrefix) {
        this.redisKeyPrefix = requireText(redisKeyPrefix, "redis-key-prefix");
    }

    public int getLoginMaxFailures() {
        return loginMaxFailures;
    }

    public void setLoginMaxFailures(int loginMaxFailures) {
        if (loginMaxFailures <= 0) {
            throw new IllegalArgumentException(
                    "login-max-failures must be positive");
        }
        this.loginMaxFailures = loginMaxFailures;
    }

    public Duration getLoginFailureWindow() {
        return loginFailureWindow;
    }

    public void setLoginFailureWindow(Duration loginFailureWindow) {
        this.loginFailureWindow = requirePositive(
                loginFailureWindow,
                "login-failure-window");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
