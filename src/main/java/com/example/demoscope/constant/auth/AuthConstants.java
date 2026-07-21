package com.example.demoscope.constant.auth;

public final class AuthConstants {

    public static final String AUTH_ENABLED_PROPERTY = "agentscope.auth.enabled";
    public static final String ANONYMOUS_USER_ID_PROPERTY =
            "agentscope.auth.anonymous-user-id";
    public static final String DEFAULT_ANONYMOUS_USER_ID = "anonymous";
    public static final String RUOYI_TOKEN_NAME_PROPERTY = "agentscope.auth.ruoyi.token-name";
    public static final String DEFAULT_TOKEN_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";

    private AuthConstants() {
    }
}
