package com.example.demoscope.biz.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.LoginFailureStore;
import com.example.demoscope.domain.user.UserAuthException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LoginFailureLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(10);

    private LoginFailureStore store;
    private LoginFailureLimiter limiter;

    @BeforeEach
    void setUp() {
        store = mock(LoginFailureStore.class);
        limiter = new LoginFailureLimiter(store, 5, WINDOW);
    }

    @Test
    void sixthAttemptInsideWindowIsRateLimited() {
        when(store.increment(anyString(), eq(WINDOW))).thenReturn(6);

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> limiter.acquire("zhangsan", "127.0.0.1"));

        assertEquals(
                UserAuthErrorCode.AUTH_LOGIN_RATE_LIMITED,
                exception.code());
    }

    @Test
    void accountAndIpAreHashedBeforeStorage() {
        limiter.acquire("zhangsan", "127.0.0.1");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(store).increment(key.capture(), eq(WINDOW));
        assertEquals(64, key.getValue().length());
        assertFalse(key.getValue().contains("zhangsan"));
        assertFalse(key.getValue().contains("127.0.0.1"));
    }

    @Test
    void successfulLoginClearsSameFailureKey() {
        limiter.clear("zhangsan", "127.0.0.1");

        verify(store).clear(anyString());
    }

    @Test
    void infrastructureFailureRollsBackOnlyReservedAttempt() {
        limiter.rollback("zhangsan", "127.0.0.1");

        verify(store).decrement(anyString());
    }
}
