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
import com.example.demoscope.domain.user.UserSessionStore;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CurrentUserProviderTest {

    private static final Duration TTL = Duration.ofDays(7);

    private SessionTokenService tokenService;
    private UserSessionStore sessionStore;
    private LocalCurrentUserProvider provider;

    @BeforeEach
    void setUp() {
        tokenService = mock(SessionTokenService.class);
        sessionStore = mock(UserSessionStore.class);
        provider = new LocalCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                tokenService,
                sessionStore,
                TTL);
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

        when(tokenService.digest("valid-looking-token")).thenReturn("digest-2");
        when(sessionStore.findUserIdAndRefresh("digest-2", TTL))
                .thenThrow(new IllegalStateException("redis down"));
        assertThrows(
                AuthenticationServiceUnavailableException.class,
                () -> provider.requireUserId("valid-looking-token"));
    }

    @Test
    void rejectsMissingTokenBeforeHashing() {
        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId("  "));

        verifyNoInteractions(tokenService, sessionStore);
    }
}
