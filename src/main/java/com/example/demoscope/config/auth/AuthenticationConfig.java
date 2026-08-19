package com.example.demoscope.config.auth;

import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.constant.auth.AuthConstants;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class AuthenticationConfig {

    private static final Logger log =
            LoggerFactory.getLogger(AuthenticationConfig.class);

    @Bean
    @ConditionalOnProperty(
            name = AuthConstants.AUTH_ENABLED_PROPERTY,
            havingValue = "false")
    @ConditionalOnMissingBean(CurrentUserProvider.class)
    CurrentUserProvider anonymousCurrentUserProvider(
            AuthProperties properties) {
        log.warn(
                "鉴权已关闭，当前使用固定匿名用户 {}，仅适用于受控环境",
                properties.getAnonymousUserId());
        return new AnonymousCurrentUserProvider(
                properties.getAnonymousUserId());
    }

    @Bean
    @ConditionalOnMissingBean(BearerTokenExtractor.class)
    BearerTokenExtractor bearerTokenExtractor(AuthProperties properties) {
        return new BearerTokenExtractor(properties.getTokenHeader());
    }

    @Bean
    @ConditionalOnProperty(
            name = AuthConstants.AUTH_ENABLED_PROPERTY,
            havingValue = "true",
            matchIfMissing = true)
    @ConditionalOnMissingBean(CurrentUserProvider.class)
    CurrentUserProvider localCurrentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            UserSecurityEventRecorder recorder,
            AuthProperties properties) {
        return new LocalCurrentUserProvider(
                tokenExtractor,
                tokenService,
                sessionStore,
                properties.getSessionTtl(),
                recorder);
    }
}
