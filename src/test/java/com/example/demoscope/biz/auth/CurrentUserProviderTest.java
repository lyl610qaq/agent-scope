package com.example.demoscope.biz.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CurrentUserProviderTest {

    private static final Duration TTL = Duration.ofDays(7);

    private SessionTokenService tokenService;
    private UserSessionStore sessionStore;
    private UserSecurityEventRecorder recorder;
    private LocalCurrentUserProvider provider;

    @BeforeEach
    void setUp() {
        tokenService = mock(SessionTokenService.class);
        sessionStore = mock(UserSessionStore.class);
        recorder = mock(UserSecurityEventRecorder.class);
        provider = new LocalCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                tokenService,
                sessionStore,
                TTL,
                recorder);
    }

    @Test
    void anonymousProviderIgnoresHttpAndWebSocketTokens() {
        AnonymousCurrentUserProvider anonymous =
                new AnonymousCurrentUserProvider(" anonymous-test ");

        assertEquals(
                "anonymous-test",
                anonymous.requireUserId(mock(HttpServletRequest.class)));
        assertEquals("anonymous-test", anonymous.requireUserId("attacker-token"));
    }

    @Test
    void localProviderRefreshesSessionAndReturnsUserId() {
        when(tokenService.digest("token-1")).thenReturn("digest-1");
        when(sessionStore.findUserIdAndRefresh("digest-1", TTL))
                .thenReturn(Optional.of("user-1"));

        assertEquals("user-1", provider.requireUserId("Bearer token-1"));

        verify(sessionStore).findUserIdAndRefresh("digest-1", TTL);
        verify(recorder).record("AUTHENTICATE", "SUCCESS", "user-1", null);
    }

    @Test
    void localProviderReadsConfiguredHttpHeader() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer token-1");
        when(tokenService.digest("token-1")).thenReturn("digest-1");
        when(sessionStore.findUserIdAndRefresh("digest-1", TTL))
                .thenReturn(Optional.of("user-1"));

        assertEquals("user-1", provider.requireUserId(request));
    }

    @Test
    void separatesInvalidTokenFromInfrastructureFailure() {
        when(tokenService.digest("invalid")).thenReturn("digest-invalid");
        when(sessionStore.findUserIdAndRefresh("digest-invalid", TTL))
                .thenReturn(Optional.empty());
        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId("Bearer invalid"));
        verify(recorder).record(
                "AUTHENTICATE",
                "FAILED",
                null,
                UserAuthErrorCode.AUTH_INVALID_TOKEN);

        when(tokenService.digest("valid-looking-token")).thenReturn("digest-2");
        when(sessionStore.findUserIdAndRefresh("digest-2", TTL))
                .thenThrow(new IllegalStateException("redis down"));
        assertThrows(
                AuthenticationServiceUnavailableException.class,
                () -> provider.requireUserId("valid-looking-token"));
        verify(recorder).record(
                "AUTHENTICATE",
                "FAILED",
                null,
                UserAuthErrorCode.USER_SERVICE_UNAVAILABLE);
    }

    @Test
    void rejectsMissingTokenBeforeHashing() {
        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId("  "));

        verifyNoInteractions(tokenService, sessionStore);
        verify(recorder).record(
                "AUTHENTICATE",
                "FAILED",
                null,
                UserAuthErrorCode.AUTH_INVALID_TOKEN);
    }
}
