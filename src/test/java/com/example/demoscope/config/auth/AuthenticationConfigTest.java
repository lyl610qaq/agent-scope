package com.example.demoscope.config.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import static org.mockito.Mockito.when;

class AuthenticationConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            AuthenticationConfig.class,
                            SessionStubConfig.class);

    @Test
    void enablesLocalAuthenticationByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(CurrentUserProvider.class);
            assertThat(context.getBean(CurrentUserProvider.class))
                    .isInstanceOf(LocalCurrentUserProvider.class);
            assertThat(context).hasSingleBean(BearerTokenExtractor.class);
        });
    }

    @Test
    void disabledAuthenticationUsesAnonymousProvider() {
        contextRunner
                .withPropertyValues(
                        "agentscope.auth.enabled=false",
                        "agentscope.auth.anonymous-user-id=local-user")
                .run(context -> {
                    assertThat(context).hasSingleBean(CurrentUserProvider.class);
                    assertThat(context.getBean(CurrentUserProvider.class))
                            .isInstanceOf(AnonymousCurrentUserProvider.class);
                    assertThat(context).hasSingleBean(BearerTokenExtractor.class);
                });
    }

    @Test
    void propertiesRejectInvalidSecuritySettings() {
        AuthProperties properties = new AuthProperties();

        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setAnonymousUserId("  "));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setTokenHeader("  "));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setSessionTtl(java.time.Duration.ZERO));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setRedisKeyPrefix("  "));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setLoginMaxFailures(0));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setLoginFailureWindow(java.time.Duration.ZERO));
    }

    @Test
    void authenticationCanStayEnabledWhenUserEndpointsAreDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        AuthenticationConfig.class,
                        LocalSessionConfig.class,
                        RedissonStubConfig.class)
                .withPropertyValues(
                        "agentscope.user.enabled=false",
                        "agentscope.auth.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(SessionTokenService.class);
                    assertThat(context).hasSingleBean(UserSessionStore.class);
                    assertThat(context).hasSingleBean(CurrentUserProvider.class);
                    assertThat(context.getBean(CurrentUserProvider.class))
                            .isInstanceOf(LocalCurrentUserProvider.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class SessionStubConfig {

        @Bean
        SessionTokenService sessionTokenService() {
            return mock(SessionTokenService.class);
        }

        @Bean
        UserSessionStore userSessionStore() {
            return mock(UserSessionStore.class);
        }

        @Bean
        UserSecurityEventRecorder userSecurityEventRecorder() {
            return mock(UserSecurityEventRecorder.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RedissonStubConfig {

        @Bean
        RedissonClient redissonClient() {
            RedissonClient client = mock(RedissonClient.class);
            when(client.getScript(StringCodec.INSTANCE))
                    .thenReturn(mock(RScript.class));
            return client;
        }
    }
}
