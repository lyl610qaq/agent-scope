package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

class RedissonUserSessionStoreTest {

    private static final Duration TTL = Duration.ofDays(7);
    private static final String PREFIX = "agentscope:auth";

    private RScript script;
    private RLock lock;
    private RedissonUserSessionStore store;

    @BeforeEach
    void setUp() throws Exception {
        RedissonClient redisson = mock(RedissonClient.class);
        script = mock(RScript.class);
        lock = mock(RLock.class);
        when(redisson.getScript(StringCodec.INSTANCE)).thenReturn(script);
        when(redisson.getLock(PREFIX + ":user-lock:user-1")).thenReturn(lock);
        when(lock.tryLock(5, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        store = new RedissonUserSessionStore(redisson, PREFIX);
    }

    @Test
    void createStoresOnlyDigestAndIndexesItByUser() throws Exception {
        store.create(
                "user-1",
                "digest-1",
                Instant.parse("2026-08-19T01:00:00Z"),
                TTL);

        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisUserSessionScripts.CREATE),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of(
                        PREFIX + ":session:digest-1",
                        PREFIX + ":user-sessions:user-1")),
                eq("user-1"),
                eq(TTL.toMillis()),
                eq("digest-1"),
                eq("1787101200000"));
        verify(lock).unlock();
    }

    @Test
    void missingSessionIsNotRecreatedByRefresh() {
        doReturn(null).when(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisUserSessionScripts.REFRESH),
                eq(RScript.ReturnType.VALUE),
                anyList(),
                eq(TTL.toMillis()),
                eq(PREFIX + ":user-sessions:"),
                eq("digest-1"));

        assertEquals(
                Optional.empty(),
                store.findUserIdAndRefresh("digest-1", TTL));
    }

    @Test
    void refreshReturnsExistingUserId() {
        doReturn("user-1").when(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisUserSessionScripts.REFRESH),
                eq(RScript.ReturnType.VALUE),
                eq(List.of(PREFIX + ":session:digest-1")),
                eq(TTL.toMillis()),
                eq(PREFIX + ":user-sessions:"),
                eq("digest-1"));

        assertEquals(
                Optional.of("user-1"),
                store.findUserIdAndRefresh("digest-1", TTL));
    }

    @Test
    void refreshFailsClosedWhenUserIndexLost() {
        assertTrue(RedisUserSessionScripts.REFRESH.contains("sismember"));
        assertTrue(RedisUserSessionScripts.REFRESH.contains(
                "redis.call('del', KEYS[1])"));
    }

    @Test
    void refreshSupportsStringSessionsCreatedBeforeHashMigration() {
        assertTrue(RedisUserSessionScripts.REFRESH.contains(
                "redis.call('type', KEYS[1])"));
        assertTrue(RedisUserSessionScripts.REFRESH.contains(
                "redis.call('get', KEYS[1])"));
    }

    @Test
    void revokeAllDeletesEveryIndexedDigest() throws Exception {
        store.revokeAll("user-1");

        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisUserSessionScripts.REVOKE_ALL),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of(PREFIX + ":user-sessions:user-1")),
                eq(PREFIX + ":session:"));
        verify(lock).unlock();
    }

    @Test
    void lockTimeoutFailsClosed() throws Exception {
        when(lock.tryLock(5, 10, TimeUnit.SECONDS)).thenReturn(false);

        assertThrows(
                AuthenticationServiceUnavailableException.class,
                () -> store.revokeAll("user-1"));
    }

    @Test
    void completedActionIsNotTurnedIntoFailureWhenUnlockFails()
            throws Exception {
        doThrow(new IllegalStateException("redis disconnected"))
                .when(lock).unlock();

        assertDoesNotThrow(() -> store.revokeAll("user-1"));
    }
}
