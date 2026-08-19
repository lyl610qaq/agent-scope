package com.example.demoscope.config.user;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import com.example.demoscope.biz.user.LoginFailureLimiter;
import com.example.demoscope.biz.user.UserInputNormalizer;
import com.example.demoscope.biz.user.UserLoginBiz;
import com.example.demoscope.biz.user.UserLogoutBiz;
import com.example.demoscope.biz.user.UserRegistrationBiz;
import com.example.demoscope.config.auth.AuthProperties;
import com.example.demoscope.config.auth.LocalSessionConfig;
import com.example.demoscope.domain.user.LoginFailureStore;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.user.UserAuthService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

class UserManagementConfigTest {

    @Test
    void assemblesCompleteLocalUserService() {
        UserManagementConfig config = new UserManagementConfig();
        LocalSessionConfig sessionConfig = new LocalSessionConfig();
        AuthProperties auth = new AuthProperties();
        RedissonClient redisson = mock(RedissonClient.class);
        UserAccountRepository repository = mock(UserAccountRepository.class);
        TransactionOperations transactions = mock(TransactionOperations.class);
        Clock clock = Clock.systemUTC();

        PasswordEncoder encoder = config.userPasswordEncoder();
        PasswordHasher hasher = config.passwordHasher(encoder);
        SessionTokenService tokens = sessionConfig.sessionTokenService();
        UserSessionStore sessions = sessionConfig.userSessionStore(redisson, auth);
        LoginFailureStore failures = config.loginFailureStore(redisson, auth);
        LoginFailureLimiter limiter = config.loginFailureLimiter(failures, auth);
        UserInputNormalizer normalizer = config.userInputNormalizer();
        UserSecurityEventRecorder recorder =
                sessionConfig.userSecurityEventRecorder();
        UserRegistrationBiz registration = config.userRegistrationBiz(
                normalizer, repository, hasher, recorder, clock);
        UserLoginBiz login = config.userLoginBiz(
                normalizer,
                repository,
                hasher,
                tokens,
                sessions,
                limiter,
                recorder,
                clock,
                auth);
        UserLogoutBiz logout = config.userLogoutBiz(
                tokens, sessions, recorder, auth);
        UserAuthService service = config.userAuthService(
                registration, login, logout, transactions);

        assertNotNull(service);
        assertNotNull(new UserManagementProperties());
    }
}
