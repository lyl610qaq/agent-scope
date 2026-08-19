package com.example.demoscope.biz.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.LoginFailureStore;
import com.example.demoscope.domain.user.UserAuthException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;

public final class LoginFailureLimiter {

    private final LoginFailureStore store;
    private final int maxFailures;
    private final Duration window;

    public LoginFailureLimiter(
            LoginFailureStore store,
            int maxFailures,
            Duration window) {
        this.store = Objects.requireNonNull(store, "store");
        if (maxFailures <= 0) {
            throw new IllegalArgumentException("maxFailures must be positive");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        this.maxFailures = maxFailures;
        this.window = window;
    }

    public void acquire(String account, String sourceIp) {
        int attempts = store.increment(key(account, sourceIp), window);
        if (attempts > maxFailures) {
            throw new UserAuthException(
                    UserAuthErrorCode.AUTH_LOGIN_RATE_LIMITED,
                    "too many login attempts");
        }
    }

    public void clear(String account, String sourceIp) {
        store.clear(key(account, sourceIp));
    }

    public void rollback(String account, String sourceIp) {
        store.decrement(key(account, sourceIp));
    }

    private String key(String account, String sourceIp) {
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(sourceIp, "sourceIp");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((account + '\0' + sourceIp)
                            .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
