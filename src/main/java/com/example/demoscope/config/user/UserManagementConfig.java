package com.example.demoscope.config.user;

import com.example.demoscope.biz.user.LoginFailureLimiter;
import com.example.demoscope.biz.user.UserInputNormalizer;
import com.example.demoscope.biz.user.UserLoginBiz;
import com.example.demoscope.biz.user.UserLogoutBiz;
import com.example.demoscope.biz.user.UserRegistrationBiz;
import com.example.demoscope.common.user.JdbcUserAccountRepository;
import com.example.demoscope.common.user.RedisLoginFailureStore;
import com.example.demoscope.common.user.RedissonUserSessionStore;
import com.example.demoscope.common.user.SecureSessionTokenService;
import com.example.demoscope.common.user.Slf4jUserSecurityEventRecorder;
import com.example.demoscope.common.user.SpringPasswordHasher;
import com.example.demoscope.config.auth.AuthProperties;
import com.example.demoscope.domain.user.LoginFailureStore;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.user.UserAuthService;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.UUID;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.datasource.init.DataSourceInitializer;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
        UserManagementProperties.class,
        AuthProperties.class
})
@ConditionalOnProperty(
        name = "agentscope.user.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class UserManagementConfig {

    @Bean
    @ConditionalOnMissingBean(UserAccountRepository.class)
    UserAccountRepository userAccountRepository(JdbcOperations jdbc) {
        return new JdbcUserAccountRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean(PasswordEncoder.class)
    PasswordEncoder userPasswordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    @ConditionalOnMissingBean(PasswordHasher.class)
    PasswordHasher passwordHasher(PasswordEncoder encoder) {
        return new SpringPasswordHasher(encoder);
    }

    @Bean
    @ConditionalOnMissingBean(SessionTokenService.class)
    SessionTokenService sessionTokenService() {
        return new SecureSessionTokenService();
    }

    @Bean
    @ConditionalOnMissingBean(UserSessionStore.class)
    UserSessionStore userSessionStore(
            RedissonClient redisson,
            AuthProperties properties) {
        return new RedissonUserSessionStore(
                redisson,
                properties.getRedisKeyPrefix());
    }

    @Bean
    @ConditionalOnMissingBean(LoginFailureStore.class)
    LoginFailureStore loginFailureStore(
            RedissonClient redisson,
            AuthProperties properties) {
        return new RedisLoginFailureStore(
                redisson,
                properties.getRedisKeyPrefix());
    }

    @Bean
    LoginFailureLimiter loginFailureLimiter(
            LoginFailureStore store,
            AuthProperties properties) {
        return new LoginFailureLimiter(
                store,
                properties.getLoginMaxFailures(),
                properties.getLoginFailureWindow());
    }

    @Bean
    UserInputNormalizer userInputNormalizer() {
        return new UserInputNormalizer();
    }

    @Bean
    @ConditionalOnMissingBean(UserSecurityEventRecorder.class)
    UserSecurityEventRecorder userSecurityEventRecorder() {
        return new Slf4jUserSecurityEventRecorder();
    }

    @Bean
    UserRegistrationBiz userRegistrationBiz(
            UserInputNormalizer normalizer,
            UserAccountRepository repository,
            PasswordHasher passwordHasher,
            UserSecurityEventRecorder recorder,
            Clock clock) {
        return new UserRegistrationBiz(
                normalizer,
                repository,
                passwordHasher,
                recorder,
                UUID::randomUUID,
                clock);
    }

    @Bean
    UserLoginBiz userLoginBiz(
            UserInputNormalizer normalizer,
            UserAccountRepository repository,
            PasswordHasher passwordHasher,
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            LoginFailureLimiter limiter,
            UserSecurityEventRecorder recorder,
            Clock clock,
            AuthProperties properties) {
        String dummyPasswordHash = passwordHasher.hash(
                "dummy-password-never-authenticates");
        return new UserLoginBiz(
                normalizer,
                repository,
                passwordHasher,
                tokenService,
                sessionStore,
                limiter,
                recorder,
                clock,
                properties.getSessionTtl(),
                dummyPasswordHash);
    }

    @Bean
    UserLogoutBiz userLogoutBiz(
            SessionTokenService tokenService,
            UserSessionStore sessionStore,
            UserSecurityEventRecorder recorder,
            AuthProperties properties) {
        return new UserLogoutBiz(
                tokenService,
                sessionStore,
                recorder,
                properties.getSessionTtl());
    }

    @Bean
    UserAuthService userAuthService(
            UserRegistrationBiz registration,
            UserLoginBiz login,
            UserLogoutBiz logout,
            TransactionOperations transactions) {
        return new UserAuthService(
                registration,
                login,
                logout,
                transactions);
    }

    @Bean
    @ConditionalOnMissingBean(name = "userSchemaInitializer")
    DataSourceInitializer userSchemaInitializer(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        DataSourceInitializer initializer = new DataSourceInitializer();
        initializer.setDataSource(dataSource);
        initializer.setDatabasePopulator(new ResourceDatabasePopulator(
                new ClassPathResource("user-schema.sql")));
        return initializer;
    }
}
