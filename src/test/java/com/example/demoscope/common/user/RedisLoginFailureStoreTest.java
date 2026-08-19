package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

class RedisLoginFailureStoreTest {

    private static final String KEY = "digest-key";
    private static final Duration WINDOW = Duration.ofMinutes(10);

    private RAtomicLong counter;
    private RScript script;
    private RedisLoginFailureStore store;

    @BeforeEach
    void setUp() {
        RedissonClient redisson = mock(RedissonClient.class);
        counter = mock(RAtomicLong.class);
        script = mock(RScript.class);
        when(redisson.getAtomicLong("agentscope:auth:login-failure:" + KEY))
                .thenReturn(counter);
        when(redisson.getScript(StringCodec.INSTANCE)).thenReturn(script);
        store = new RedisLoginFailureStore(redisson, "agentscope:auth");
    }

    @Test
    void incrementAndExpiryAreAtomic() {
        doReturn(1L).when(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisLoginFailureStore.INCREMENT_WITH_EXPIRY),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of("agentscope:auth:login-failure:" + KEY)),
                eq(WINDOW.toMillis()));

        assertEquals(1, store.increment(KEY, WINDOW));
        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisLoginFailureStore.INCREMENT_WITH_EXPIRY),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of("agentscope:auth:login-failure:" + KEY)),
                eq(WINDOW.toMillis()));
    }

    @Test
    void atomicScriptRepairsLegacyCounterWithoutExpiry() {
        assertTrue(RedisLoginFailureStore.INCREMENT_WITH_EXPIRY
                .contains("pttl"));
    }

    @Test
    void clearDeletesCounter() {
        store.clear(KEY);

        verify(counter).delete();
    }

    @Test
    void rollbackDecrementsAtomicallyWithoutChangingExpiry() {
        doReturn(3L).when(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisLoginFailureStore.ROLLBACK_ATTEMPT),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of("agentscope:auth:login-failure:" + KEY)));

        store.decrement(KEY);

        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisLoginFailureStore.ROLLBACK_ATTEMPT),
                eq(RScript.ReturnType.INTEGER),
                eq(List.of("agentscope:auth:login-failure:" + KEY)));
    }
}
