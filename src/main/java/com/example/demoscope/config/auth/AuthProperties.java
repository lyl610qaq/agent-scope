package com.example.demoscope.config.auth;

import com.example.demoscope.constant.auth.AuthConstants;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.auth")
public class AuthProperties {

    private boolean enabled = true;
    private String anonymousUserId = AuthConstants.DEFAULT_ANONYMOUS_USER_ID;
    private final Ruoyi ruoyi = new Ruoyi();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAnonymousUserId() {
        return anonymousUserId;
    }

    public void setAnonymousUserId(String anonymousUserId) {
        this.anonymousUserId = requireText(
                anonymousUserId,
                "anonymous-user-id");
    }

    public Ruoyi getRuoyi() {
        return ruoyi;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    public static final class Ruoyi {

        private String tokenName = AuthConstants.DEFAULT_TOKEN_HEADER;

        public String getTokenName() {
            return tokenName;
        }

        public void setTokenName(String tokenName) {
            this.tokenName = requireText(tokenName, "ruoyi.token-name");
        }
    }
}
