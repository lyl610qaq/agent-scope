package com.example.demoscope.config.auth;

import com.example.demoscope.config.auth.RuoyiAuthConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.dev33.satoken.config.SaTokenConfig;
import org.junit.jupiter.api.Test;

class RuoyiAuthConfigTest {

    @Test
    void usesConfiguredTokenNameForSharedRuoYiRedisKeys() {
        SaTokenConfig config = RuoyiAuthConfig.saTokenConfig("Authorization");

        assertEquals("Authorization", config.getTokenName());
    }
}
