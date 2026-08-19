package com.example.demoscope.common.user;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.user.UserSessionStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RLock;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

public final class RedissonUserSessionStore implements UserSessionStore {

    private static final Logger log =
            LoggerFactory.getLogger(RedissonUserSessionStore.class);
    private static final long LOCK_WAIT_SECONDS = 5;
    private static final long LOCK_LEASE_SECONDS = 10;

    private final RedissonClient redisson;
    private final RScript script;
    private final String prefix;

    public RedissonUserSessionStore(
            RedissonClient redisson,
            String prefix) {
        this.redisson = Objects.requireNonNull(redisson, "redisson");
        this.script = redisson.getScript(StringCodec.INSTANCE);
        if (!StringUtils.hasText(prefix)) {
            throw new IllegalArgumentException("prefix must not be blank");
        }
        this.prefix = prefix;
    }

    @Override
    public void create(
            String userId,
            String tokenDigest,
            Instant createdAt,
            Duration ttl) {
        Objects.requireNonNull(createdAt, "createdAt");
        requirePositive(ttl);
        withUserLock(userId, () -> script.eval(
                RScript.Mode.READ_WRITE,
                RedisUserSessionScripts.CREATE,
                RScript.ReturnType.INTEGER,
                List.of(sessionKey(tokenDigest), userSessionsKey(userId)),
                userId,
                ttl.toMillis(),
                tokenDigest,
                Long.toString(createdAt.toEpochMilli())));
    }

    @Override
    public Optional<String> findUserIdAndRefresh(
            String tokenDigest,
            Duration ttl) {
        requirePositive(ttl);
        try {
            Object userId = script.eval(
                    RScript.Mode.READ_WRITE,
                    RedisUserSessionScripts.REFRESH,
                    RScript.ReturnType.VALUE,
                    List.of(sessionKey(tokenDigest)),
                    ttl.toMillis(),
                    prefix + ":user-sessions:",
                    tokenDigest);
            return Optional.ofNullable(userId).map(String::valueOf);
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void revokeAll(String userId) {
        withUserLock(userId, () -> script.eval(
                RScript.Mode.READ_WRITE,
                RedisUserSessionScripts.REVOKE_ALL,
                RScript.ReturnType.INTEGER,
                List.of(userSessionsKey(userId)),
                prefix + ":session:"));
    }

    private void withUserLock(String userId, Runnable action) {
        if (!StringUtils.hasText(userId)) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        RLock lock = redisson.getLock(prefix + ":user-lock:" + userId);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(
                    LOCK_WAIT_SECONDS,
                    LOCK_LEASE_SECONDS,
                    TimeUnit.SECONDS);
            if (!acquired) {
                throw new AuthenticationServiceUnavailableException(
                        "authentication session lock unavailable");
            }
            action.run();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        } catch (AuthenticationServiceUnavailableException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        } finally {
            if (acquired) {
                releaseLock(lock);
            }
        }
    }

    private void releaseLock(RLock lock) {
        try {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        } catch (RuntimeException exception) {
            log.warn(
                    "Redis user session lock release failed; lease will expire",
                    exception);
        }
    }

    private String sessionKey(String tokenDigest) {
        if (!StringUtils.hasText(tokenDigest)) {
            throw new IllegalArgumentException("tokenDigest must not be blank");
        }
        return prefix + ":session:" + tokenDigest;
    }

    private String userSessionsKey(String userId) {
        return prefix + ":user-sessions:" + userId;
    }

    private void requirePositive(Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }

    private AuthenticationServiceUnavailableException unavailable(
            Exception cause) {
        return new AuthenticationServiceUnavailableException(
                "authentication session service unavailable",
                cause);
    }
}
