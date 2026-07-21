package com.example.demoscope.config.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDao;
import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.auth.RuoyiCurrentUserProvider;
import com.example.demoscope.common.ruoyi.SaTokenFacade;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class AuthenticationConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            AuthenticationConfig.class,
                            RuoyiAuthConfig.class,
                            RedissonStubConfig.class);

    @Test
    void enablesRuoyiAuthenticationByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(CurrentUserProvider.class);
            assertThat(context.getBean(CurrentUserProvider.class))
                    .isInstanceOf(RuoyiCurrentUserProvider.class);
            assertThat(context).hasSingleBean(SaTokenConfig.class);
            assertThat(context).hasSingleBean(SaTokenDao.class);
            assertThat(context).hasSingleBean(SaTokenFacade.class);
        });
    }

    @Test
    void disablesAllSaTokenBeansAndUsesAnonymousProvider() {
        contextRunner
                .withPropertyValues(
                        "agentscope.auth.enabled=false",
                        "agentscope.auth.anonymous-user-id=local-user")
                .run(context -> {
                    assertThat(context).hasSingleBean(CurrentUserProvider.class);
                    assertThat(context.getBean(CurrentUserProvider.class))
                            .isInstanceOf(AnonymousCurrentUserProvider.class);
                    assertThat(context).doesNotHaveBean(SaTokenConfig.class);
                    assertThat(context).doesNotHaveBean(SaTokenDao.class);
                    assertThat(context).doesNotHaveBean(SaTokenFacade.class);
                });
    }

    @Test
    void propertiesRejectBlankAnonymousUserAndTokenHeader() {
        AuthProperties properties = new AuthProperties();

        assertThrows(
                IllegalArgumentException.class,
                () -> properties.setAnonymousUserId("  "));
        assertThrows(
                IllegalArgumentException.class,
                () -> properties.getRuoyi().setTokenName("  "));
    }

    @Configuration(proxyBeanMethods = false)
    static class RedissonStubConfig {

        @Bean
        RedissonClient redissonClient() {
            return mock(RedissonClient.class);
        }
    }
}
