package com.example.demoscope.biz.interview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

class DefaultInterviewUserProviderTest {

    @Test
    void usesAuthenticatedUserWhenTokenIsPresentAndValid() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer token-123");
        when(delegate.requireUserId(request)).thenReturn("user-42");

        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous");

        assertEquals("user-42", provider.requireUserId(request));
    }

    @Test
    void fallsBackToAnonymousSessionWhenHttpTokenIsMissing() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getHeader(DefaultInterviewUserProvider.SESSION_HEADER))
                .thenReturn(" browser-session-1 ");

        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous");

        assertEquals(
                "anonymous:browser-session-1",
                provider.requireUserId(request));
    }

    @Test
    void fallsBackToConfiguredAnonymousUserWhenSessionIsMissing() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, " anonymous ");

        assertEquals("anonymous", provider.requireUserId(request));
    }

    @Test
    void rejectsInvalidHttpTokenInsteadOfSilentlyDowngrading() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer bad-token");
        when(delegate.requireUserId(request))
                .thenThrow(new UnauthenticatedUserException(
                        "invalid authentication token"));

        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous");

        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId(request));
    }

    @Test
    void websocketTokenUsesAuthenticatedUserAndMissingTokenUsesSession() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        when(delegate.requireUserId("Bearer token-123")).thenReturn("user-42");
        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous");

        assertEquals(
                "user-42",
                provider.requireUserId("Bearer token-123", "session-1"));
        assertEquals(
                "anonymous:session-1",
                provider.requireUserId(null, "session-1"));
    }
}
