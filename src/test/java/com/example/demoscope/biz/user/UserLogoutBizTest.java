package com.example.demoscope.biz.user;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserLogoutBizTest {

    private static final Duration TTL = Duration.ofDays(7);

    private SessionTokenService tokenService;
    private UserSessionStore sessionStore;
    private UserSecurityEventRecorder recorder;
    private UserLogoutBiz biz;

    @BeforeEach
    void setUp() {
        tokenService = mock(SessionTokenService.class);
        sessionStore = mock(UserSessionStore.class);
        recorder = mock(UserSecurityEventRecorder.class);
        biz = new UserLogoutBiz(tokenService, sessionStore, recorder, TTL);
    }

    @Test
    void logoutRevokesEverySessionForResolvedUser() {
        when(tokenService.digest("raw-token")).thenReturn("digest-1");
        when(sessionStore.findUserIdAndRefresh("digest-1", TTL))
                .thenReturn(Optional.of("user-42"));

        biz.logout("raw-token");

        verify(sessionStore).revokeAll("user-42");
        verify(recorder).record("LOGOUT_ALL", "SUCCESS", "user-42", null);
    }

    @Test
    void invalidTokenDoesNotRevokeAnyUser() {
        when(tokenService.digest("raw-token")).thenReturn("digest-1");
        when(sessionStore.findUserIdAndRefresh("digest-1", TTL))
                .thenReturn(Optional.empty());

        assertThrows(
                UnauthenticatedUserException.class,
                () -> biz.logout("raw-token"));

        verify(recorder).record(
                "LOGOUT_ALL",
                "FAILED",
                null,
                UserAuthErrorCode.AUTH_INVALID_TOKEN);
    }
}
