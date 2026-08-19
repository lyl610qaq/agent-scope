package com.example.demoscope.controller.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.biz.user.LoginFailureLimiter;
import com.example.demoscope.biz.user.UserInputNormalizer;
import com.example.demoscope.biz.user.UserLoginBiz;
import com.example.demoscope.biz.user.UserLogoutBiz;
import com.example.demoscope.biz.user.UserRegistrationBiz;
import com.example.demoscope.common.user.SecureSessionTokenService;
import com.example.demoscope.common.user.SpringPasswordHasher;
import com.example.demoscope.config.request.RequestMetadataFilter;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.LoginFailureStore;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.user.UserAuthService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.mock;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class UserAuthFlowTest {

    private static final Duration SESSION_TTL = Duration.ofDays(7);
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-19T02:00:00Z"), ZoneOffset.UTC);

    private final JsonMapper json = JsonMapper.builder().build();
    private InMemoryUserSessionStore sessions;
    private SessionTokenService tokens;
    private LocalCurrentUserProvider currentUser;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        InMemoryUserAccountRepository users =
                new InMemoryUserAccountRepository();
        sessions = new InMemoryUserSessionStore();
        tokens = new SecureSessionTokenService();
        PasswordHasher passwords = new SpringPasswordHasher(
                PasswordEncoderFactories.createDelegatingPasswordEncoder());
        UserSecurityEventRecorder recorder =
                (action, result, userId, errorCode) -> { };
        UserInputNormalizer normalizer = new UserInputNormalizer();
        LoginFailureLimiter limiter = new LoginFailureLimiter(
                new InMemoryLoginFailureStore(), 5, Duration.ofMinutes(10));

        UserRegistrationBiz registration = new UserRegistrationBiz(
                normalizer,
                users,
                passwords,
                recorder,
                UUID::randomUUID,
                CLOCK);
        UserLoginBiz login = new UserLoginBiz(
                normalizer,
                users,
                passwords,
                tokens,
                sessions,
                limiter,
                recorder,
                CLOCK,
                SESSION_TTL,
                passwords.hash("dummy-password-not-used"));
        UserLogoutBiz logout = new UserLogoutBiz(
                tokens, sessions, recorder, SESSION_TTL);
        UserAuthService service = new UserAuthService(
                registration, login, logout, directTransactions());
        BearerTokenExtractor extractor =
                new BearerTokenExtractor("Authorization");
        currentUser = new LocalCurrentUserProvider(
                extractor, tokens, sessions, SESSION_TTL);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserAuthController(
                        service, extractor, new UserAuthResponseMapper()))
                .setControllerAdvice(new UserAuthExceptionHandler())
                .addFilters(new RequestMetadataFilter(CLOCK))
                .build();
    }

    @Test
    void supportsRegistrationBothLoginAccountsAndAllDeviceLogout()
            throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username":"ZhangSan",
                                  "phone":"13800138000",
                                  "password":"secret123",
                                  "nickname":"张三"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").isNotEmpty())
                .andExpect(jsonPath("$.username").value("zhangsan"))
                .andExpect(jsonPath("$.phone").value("138****8000"))
                .andExpect(jsonPath("$.createdAt").value(CLOCK.instant().toString()))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String first = loginAndGetToken("zhangsan");
        String second = loginAndGetToken("13800138000");
        String userId = currentUser.requireUserId(first);

        assertEquals(userId, currentUser.requireUserId(second));
        assertFalse(sessions.containsRawToken(first));
        assertFalse(sessions.containsRawToken(second));

        mockMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer " + first))
                .andExpect(status().isNoContent());

        assertThrows(
                UnauthenticatedUserException.class,
                () -> currentUser.requireUserId(first));
        assertThrows(
                UnauthenticatedUserException.class,
                () -> currentUser.requireUserId(second));
    }

    private String loginAndGetToken(String account) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.1");
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"account":"%s","password":"secret123"}
                                """.formatted(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(604800))
                .andReturn();
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        return body.get("accessToken").asText();
    }

    private TransactionOperations directTransactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
    }

    private static final class InMemoryUserAccountRepository
            implements UserAccountRepository {
        private final Map<String, UserAccount> usernames =
                new ConcurrentHashMap<>();
        private final Map<String, UserAccount> phones =
                new ConcurrentHashMap<>();

        @Override
        public Optional<UserAccount> findByAccount(String account) {
            return Optional.ofNullable(phones.getOrDefault(
                    account, usernames.get(account)));
        }

        @Override
        public boolean existsByUsername(String username) {
            return usernames.containsKey(username);
        }

        @Override
        public boolean existsByPhone(String phone) {
            return phones.containsKey(phone);
        }

        @Override
        public synchronized Optional<UserAccount> insert(UserAccount user) {
            if (existsByUsername(user.username()) || existsByPhone(user.phone())) {
                return Optional.empty();
            }
            usernames.put(user.username(), user);
            phones.put(user.phone(), user);
            return Optional.of(user);
        }
    }

    private static final class InMemoryUserSessionStore
            implements UserSessionStore {
        private final Map<String, String> sessions = new ConcurrentHashMap<>();
        private final Map<String, Set<String>> userSessions =
                new ConcurrentHashMap<>();

        @Override
        public void create(
                String userId,
                String tokenDigest,
                Instant createdAt,
                Duration ttl) {
            sessions.put(tokenDigest, userId);
            userSessions.computeIfAbsent(
                    userId, ignored -> ConcurrentHashMap.newKeySet())
                    .add(tokenDigest);
        }

        @Override
        public Optional<String> findUserIdAndRefresh(
                String tokenDigest,
                Duration ttl) {
            return Optional.ofNullable(sessions.get(tokenDigest));
        }

        @Override
        public void revokeAll(String userId) {
            userSessions.getOrDefault(userId, Set.of())
                    .forEach(sessions::remove);
            userSessions.remove(userId);
        }

        boolean containsRawToken(String rawToken) {
            return sessions.containsKey(rawToken)
                    || sessions.containsValue(rawToken)
                    || userSessions.containsKey(rawToken);
        }
    }

    private static final class InMemoryLoginFailureStore
            implements LoginFailureStore {
        private final Map<String, Integer> failures = new ConcurrentHashMap<>();

        @Override
        public int increment(String key, Duration window) {
            return failures.merge(key, 1, Integer::sum);
        }

        @Override
        public void decrement(String key) {
            failures.computeIfPresent(
                    key,
                    (ignored, count) -> count <= 1 ? null : count - 1);
        }

        @Override
        public void clear(String key) {
            failures.remove(key);
        }
    }
}
