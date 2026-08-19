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
    void authenticationEnabledAlwaysDelegatesHttpIdentity() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(delegate.requireUserId(request)).thenReturn("user-42");
        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous", true);

        assertEquals("user-42", provider.requireUserId(request));
    }

    @Test
    void authenticationEnabledDoesNotDowngradeMissingWebSocketToken() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        when(delegate.requireUserId((String) null))
                .thenThrow(new UnauthenticatedUserException(
                        "invalid authentication token"));
        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous", true);

        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId(null, "session-1"));
    }

    @Test
    void authenticationDisabledUsesIsolatedAnonymousHttpSession() {
        CurrentUserProvider delegate = mock(CurrentUserProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader(DefaultInterviewUserProvider.SESSION_HEADER))
                .thenReturn(" browser-session-1 ");
        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(delegate, "anonymous", false);

        assertEquals(
                "anonymous:browser-session-1",
                provider.requireUserId(request));
    }

    @Test
    void authenticationDisabledUsesIsolatedAnonymousWebSocketSession() {
        DefaultInterviewUserProvider provider =
                new DefaultInterviewUserProvider(
                        mock(CurrentUserProvider.class),
                        "anonymous",
                        false);

        assertEquals(
                "anonymous:session-1",
                provider.requireUserId("stale-token", "session-1"));
        assertEquals("anonymous", provider.requireUserId(null, null));
    }
}
