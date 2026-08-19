package com.example.demoscope.common.user;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.user.LoginFailureStore;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.util.StringUtils;

public final class RedisLoginFailureStore implements LoginFailureStore {

    static final String INCREMENT_WITH_EXPIRY = """
            local count = redis.call('incr', KEYS[1])
            local ttl = redis.call('pttl', KEYS[1])
            if count == 1 or ttl < 0 then
                redis.call('pexpire', KEYS[1], ARGV[1])
            end
            return count
            """;
    static final String ROLLBACK_ATTEMPT = """
            local count = tonumber(redis.call('get', KEYS[1]))
            if not count then return 0 end
            if count <= 1 then
                redis.call('del', KEYS[1])
                return 0
            end
            return redis.call('decr', KEYS[1])
            """;

    private final RedissonClient redisson;
    private final RScript script;
    private final String prefix;

    public RedisLoginFailureStore(RedissonClient redisson, String prefix) {
        this.redisson = Objects.requireNonNull(redisson, "redisson");
        this.script = redisson.getScript(StringCodec.INSTANCE);
        if (!StringUtils.hasText(prefix)) {
            throw new IllegalArgumentException("prefix must not be blank");
        }
        this.prefix = prefix;
    }

    @Override
    public int increment(String key, Duration window) {
        requirePositive(window);
        try {
            Number failures = script.eval(
                    RScript.Mode.READ_WRITE,
                    INCREMENT_WITH_EXPIRY,
                    RScript.ReturnType.INTEGER,
                    List.of(counterKey(key)),
                    window.toMillis());
            return bounded(failures.longValue());
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void decrement(String key) {
        try {
            script.eval(
                    RScript.Mode.READ_WRITE,
                    ROLLBACK_ATTEMPT,
                    RScript.ReturnType.INTEGER,
                    List.of(counterKey(key)));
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
        return redisson.getAtomicLong(counterKey(key));
    }

    private String counterKey(String key) {
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("key must not be blank");
        }
        return prefix + ":login-failure:" + key;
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
