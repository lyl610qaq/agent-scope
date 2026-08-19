package com.example.demoscope.common.user;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.user.LoginFailureStore;
import java.time.Duration;
import java.util.Objects;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.util.StringUtils;

public final class RedisLoginFailureStore implements LoginFailureStore {

    private final RedissonClient redisson;
    private final String prefix;

    public RedisLoginFailureStore(RedissonClient redisson, String prefix) {
        this.redisson = Objects.requireNonNull(redisson, "redisson");
        if (!StringUtils.hasText(prefix)) {
            throw new IllegalArgumentException("prefix must not be blank");
        }
        this.prefix = prefix;
    }

    @Override
    public int failures(String key) {
        try {
            return bounded(counter(key).get());
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public int increment(String key, Duration window) {
        requirePositive(window);
        try {
            RAtomicLong counter = counter(key);
            long failures = counter.incrementAndGet();
            if (failures == 1) {
                counter.expire(window);
            }
            return bounded(failures);
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void clear(String key) {
        try {
            counter(key).delete();
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    private RAtomicLong counter(String key) {
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("key must not be blank");
        }
        return redisson.getAtomicLong(prefix + ":login-failure:" + key);
    }

    private int bounded(long value) {
        return (int) Math.min(value, Integer.MAX_VALUE);
    }

    private void requirePositive(Duration duration) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
    }

    private AuthenticationServiceUnavailableException unavailable(
            RuntimeException cause) {
        return new AuthenticationServiceUnavailableException(
                "login failure store unavailable",
                cause);
    }
}
