package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;

class RedisLoginFailureStoreTest {

    private static final String KEY = "digest-key";
    private static final Duration WINDOW = Duration.ofMinutes(10);

    private RAtomicLong counter;
    private RedisLoginFailureStore store;

    @BeforeEach
    void setUp() {
        RedissonClient redisson = mock(RedissonClient.class);
        counter = mock(RAtomicLong.class);
        when(redisson.getAtomicLong("agentscope:auth:login-failure:" + KEY))
                .thenReturn(counter);
        store = new RedisLoginFailureStore(redisson, "agentscope:auth");
    }

    @Test
    void readsCurrentFailureCount() {
        when(counter.get()).thenReturn(4L);

        assertEquals(4, store.failures(KEY));
    }

    @Test
    void firstFailureStartsExpiryWindow() {
        when(counter.incrementAndGet()).thenReturn(1L);

        assertEquals(1, store.increment(KEY, WINDOW));

        verify(counter).expire(WINDOW);
    }

    @Test
    void laterFailureDoesNotRestartExpiryWindow() {
        when(counter.incrementAndGet()).thenReturn(2L);

        assertEquals(2, store.increment(KEY, WINDOW));

        verify(counter).incrementAndGet();
        verifyNoMoreInteractions(counter);
    }

    @Test
    void clearDeletesCounter() {
        store.clear(KEY);

        verify(counter).delete();
    }
}
