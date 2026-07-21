package com.example.demoscope.biz.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.demoscope.common.ruoyi.SaTokenFacade;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

class CurrentUserProviderTest {

    @Test
    void anonymousProviderIgnoresHttpAndWebSocketTokens() {
        AnonymousCurrentUserProvider provider =
                new AnonymousCurrentUserProvider(" anonymous-test ");

        assertEquals(
                "anonymous-test",
                provider.requireUserId(mock(HttpServletRequest.class)));
        assertEquals(
                "anonymous-test",
                provider.requireUserId("attacker-token"));
    }

    @Test
    void ruoyiProviderAcceptsBearerAndRawTokens() {
        RuoyiCurrentUserProvider provider = provider(token ->
                switch (token) {
                    case "token-1" -> "user-1";
                    case "token-2" -> 42L;
                    default -> null;
                });

        assertEquals("user-1", provider.requireUserId("Bearer token-1"));
        assertEquals("42", provider.requireUserId("token-2"));
    }

    @Test
    void ruoyiProviderReadsConfiguredHttpHeader() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-RuoYi-Token"))
                .thenReturn("Bearer token-1");
        RuoyiCurrentUserProvider provider = new RuoyiCurrentUserProvider(
                new BearerTokenExtractor("X-RuoYi-Token"),
                token -> "user-1");

        assertEquals("user-1", provider.requireUserId(request));
    }

    @Test
    void ruoyiProviderSeparatesInvalidTokenFromInfrastructureFailure() {
        RuoyiCurrentUserProvider invalid = provider(token -> null);
        assertThrows(
                UnauthenticatedUserException.class,
                () -> invalid.requireUserId("Bearer invalid"));

        RuoyiCurrentUserProvider unavailable = provider(token -> {
            throw new IllegalStateException("redis down");
        });
        assertThrows(
                AuthenticationServiceUnavailableException.class,
                () -> unavailable.requireUserId("valid-looking-token"));
    }

    @Test
    void ruoyiProviderRejectsMissingTokenBeforeCallingFacade() {
        SaTokenFacade facade = mock(SaTokenFacade.class);
        RuoyiCurrentUserProvider provider = provider(facade);

        assertThrows(
                UnauthenticatedUserException.class,
                () -> provider.requireUserId("  "));
    }

    private RuoyiCurrentUserProvider provider(SaTokenFacade facade) {
        return new RuoyiCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                facade);
    }
}
