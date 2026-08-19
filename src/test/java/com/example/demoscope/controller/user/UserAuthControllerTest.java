package com.example.demoscope.controller.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.config.request.RequestMetadataFilter;
import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.SessionToken;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserStatus;
import com.example.demoscope.service.user.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UserAuthControllerTest {

    private static final Instant NOW = Instant.parse("2026-08-19T01:00:00Z");

    private UserAuthService service;
    private BearerTokenExtractor tokenExtractor;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(UserAuthService.class);
        tokenExtractor = mock(BearerTokenExtractor.class);
        UserAuthController controller = new UserAuthController(
                service,
                tokenExtractor,
                new UserAuthResponseMapper());
        RequestMetadataFilter filter = new RequestMetadataFilter(
                Clock.fixed(NOW, ZoneOffset.UTC));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new UserAuthExceptionHandler())
                .addFilters(filter)
                .build();
    }

    @Test
    void registerReturnsCreatedUserWithoutSecrets() throws Exception {
        when(service.register("zhangsan", "13800138000", "secret123", "张三"))
                .thenReturn(user());

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username":"zhangsan",
                                  "phone":"13800138000",
                                  "password":"secret123",
                                  "nickname":"张三"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(user().id().toString()))
                .andExpect(jsonPath("$.username").value("zhangsan"))
                .andExpect(jsonPath("$.phone").value("138****8000"))
                .andExpect(jsonPath("$.createdAt").value(NOW.toString()))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void loginReturnsRawTokenOnceAndUsesRemoteAddress() throws Exception {
        when(service.login("13800138000", "secret123", "127.0.0.9"))
                .thenReturn(new LoginResult(
                        new SessionToken("raw-token", "digest-1"),
                        Duration.ofDays(7),
                        user()));

        mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.9");
                            request.addHeader("X-Forwarded-For", "203.0.113.8");
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account":"13800138000",
                                  "password":"secret123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").value("raw-token"))
                .andExpect(jsonPath("$.expiresInSeconds").value(604800))
                .andExpect(jsonPath("$.user.phone").value("138****8000"))
                .andExpect(jsonPath("$.tokenDigest").doesNotExist());

        verify(service).login("13800138000", "secret123", "127.0.0.9");
    }

    @Test
    void logoutUsesBearerExtractorAndReturnsNoContent() throws Exception {
        when(tokenExtractor.extract(any(HttpServletRequest.class)))
                .thenReturn("raw-token");

        mockMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer raw-token"))
                .andExpect(status().isNoContent());

        verify(service).logout("raw-token");
    }

    @Test
    void validationFailureIncludesMatchingRequestId() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"","phone":"","password":"short"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists(RequestMetadataFilter.REQUEST_ID_HEADER))
                .andExpect(jsonPath("$.code").value("USER_INVALID_REQUEST"))
                .andExpect(jsonPath("$.requestId").isNotEmpty())
                .andExpect(result -> org.junit.jupiter.api.Assertions.assertEquals(
                        result.getResponse().getHeader(
                                RequestMetadataFilter.REQUEST_ID_HEADER),
                        com.fasterxml.jackson.databind.json.JsonMapper.builder()
                                .build()
                                .readTree(result.getResponse().getContentAsString())
                                .get("requestId")
                                .asText()));
    }

    @Test
    void mapsStableBusinessErrors() throws Exception {
        assertError(
                new UserAuthException(
                        UserAuthErrorCode.USER_USERNAME_CONFLICT,
                        "username already exists"),
                409,
                "USER_USERNAME_CONFLICT");
        assertError(
                new UserAuthException(
                        UserAuthErrorCode.AUTH_INVALID_CREDENTIALS,
                        "invalid account or password"),
                401,
                "AUTH_INVALID_CREDENTIALS");
        assertError(
                new UserAuthException(
                        UserAuthErrorCode.AUTH_LOGIN_RATE_LIMITED,
                        "too many login attempts"),
                429,
                "AUTH_LOGIN_RATE_LIMITED");
    }

    @Test
    void mapsAuthenticationInfrastructureErrorsToJson() throws Exception {
        doThrow(new UnauthenticatedUserException("details must be hidden"))
                .when(service).logout("raw-token");
        when(tokenExtractor.extract(any(HttpServletRequest.class)))
                .thenReturn("raw-token");

        mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_INVALID_TOKEN"))
                .andExpect(jsonPath("$.message")
                        .value("invalid authentication token"));

        when(service.login("zhangsan", "secret123", "127.0.0.1"))
                .thenThrow(new AuthenticationServiceUnavailableException(
                        "redis connection details"));
        mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.1");
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"account":"zhangsan","password":"secret123"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code")
                        .value("USER_SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message")
                        .value("user service unavailable"));
    }

    private void assertError(
            UserAuthException exception,
            int expectedStatus,
            String expectedCode) throws Exception {
        doThrow(exception).when(service)
                .login("zhangsan", "secret123", "127.0.0.1");
        mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.1");
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"account":"zhangsan","password":"secret123"}
                                """))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private UserAccount user() {
        return new UserAccount(
                UUID.fromString("56ac759b-b965-432f-852a-1cf21557c00c"),
                "zhangsan",
                "13800138000",
                "{bcrypt}must-not-leak",
                "张三",
                UserStatus.ACTIVE,
                NOW,
                NOW);
    }
}
