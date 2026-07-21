package com.example.demoscope.biz.auth;

import com.example.demoscope.common.ruoyi.SaTokenFacade;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

public final class RuoyiCurrentUserProvider implements CurrentUserProvider {

    private final BearerTokenExtractor tokenExtractor;
    private final SaTokenFacade saTokenFacade;

    public RuoyiCurrentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SaTokenFacade saTokenFacade) {
        this.tokenExtractor = tokenExtractor;
        this.saTokenFacade = saTokenFacade;
    }

    @Override
    public String requireUserId(HttpServletRequest request) {
        return requireUserId(tokenExtractor.extract(request));
    }

    @Override
    public String requireUserId(String rawToken) {
        String token = tokenExtractor.normalize(rawToken);
        try {
            Object loginId = saTokenFacade.getLoginIdByToken(token);
            String userId = loginId == null ? "" : loginId.toString();
            if (!StringUtils.hasText(userId)) {
                throw new UnauthenticatedUserException(
                        "invalid authentication token");
            }
            return userId.trim();
        } catch (UnauthenticatedUserException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new AuthenticationServiceUnavailableException(
                    "authentication service unavailable",
                    exception);
        }
    }
}
