package com.example.demoscope.config.auth;

import com.example.demoscope.common.user.RedissonUserSessionStore;
import com.example.demoscope.common.user.SecureSessionTokenService;
import com.example.demoscope.common.user.Slf4jUserSecurityEventRecorder;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
@ConditionalOnExpression(
        "${agentscope.user.enabled:true} || ${agentscope.auth.enabled:true}")
public class LocalSessionConfig {

    @Bean
    @ConditionalOnMissingBean(SessionTokenService.class)
    public SessionTokenService sessionTokenService() {
        return new SecureSessionTokenService();
    }

    @Bean
    @ConditionalOnMissingBean(UserSessionStore.class)
    public UserSessionStore userSessionStore(
            RedissonClient redisson,
            AuthProperties properties) {
        return new RedissonUserSessionStore(
                redisson,
                properties.getRedisKeyPrefix());
    }

    @Bean
    @ConditionalOnMissingBean(UserSecurityEventRecorder.class)
    public UserSecurityEventRecorder userSecurityEventRecorder() {
        return new Slf4jUserSecurityEventRecorder();
    }
}
