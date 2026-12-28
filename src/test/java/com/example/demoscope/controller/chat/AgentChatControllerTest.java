package com.example.demoscope.controller.chat;

import com.example.demoscope.service.chat.AgentChatService;
import com.example.demoscope.biz.auth.AnonymousCurrentUserProvider;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.controller.user.UserAuthExceptionHandler;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.auth.AuthenticationServiceUnavailableException;
import com.example.demoscope.domain.auth.UnauthenticatedUserException;
import com.example.demoscope.domain.request.RequestMetadata;
import com.example.demoscope.testsupport.TestRedissonConfig;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "agentscope.openai.api-key=",
        "agentscope.interview.enabled=false",
        "agentscope.user.enabled=false",
        "agentscope.evidence-analysis.enabled=false"
})
@AutoConfigureMockMvc
@Import(TestRedissonConfig.class)
class AgentChatControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FakeCurrentUserProvider currentUserProvider;

    @Autowired
    private CapturingAgentChatService agentChatService;

    @BeforeEach
    void resetFakes() {
        currentUserProvider.failure = null;
        agentChatService.fail = false;
        agentChatService.lastUserId = null;
        agentChatService.lastConversationId = null;
        agentChatService.lastMessage = null;
        agentChatService.lastMetadata = null;
    }

    @Test
    void rootPreviewPageLoads() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));
    }

    @Test
    void previewHtmlContainsDemoTitleAndLoginTokenInput() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("AgentScope Java Demo")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"token\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("agentscope.authToken")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("config.embeddingModel"))))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString("config.auth")))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString("config.authEnabled")))
                .andExpect(result -> assertTrue(
                        result.getResponse()
                                .getContentAsString(StandardCharsets.UTF_8)
                                .contains("短期记忆在 Redis 中滚动保留 7 天")));
    }

    @Test
    void previewPageStylesChatSendButtonBlue() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "class=\"send-button\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "--chat-send-bg: #2563eb")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "--chat-send-bg-hover: #1d4ed8")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "background: var(--chat-send-bg)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "background: var(--chat-send-bg-hover)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "--accent: #2563eb")));
    }

    @Test
    void chatRejectsBlankMessage() throws Exception {
        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "   "
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void chatRejectsBlankConversationId() throws Exception {
        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "   ",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void chatPassesAuthenticatedUserIdToService() throws Exception {
        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer valid-token")
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isOk());

        assertEquals("user-42", agentChatService.lastUserId);
        assertEquals("conversation-a", agentChatService.lastConversationId);
        assertEquals("Hello", agentChatService.lastMessage);
    }

    @Test
    void chatRejectsMissingToken() throws Exception {
        currentUserProvider.failure =
                new UnauthenticatedUserException("invalid token");

        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void chatReturnsServiceUnavailableWhenAuthenticationBackendFails()
            throws Exception {
        currentUserProvider.failure =
                new AuthenticationServiceUnavailableException(
                        "authentication service unavailable");

        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void anonymousProviderAllowsRequestWithoutToken() throws Exception {
        CapturingAgentChatService service = new CapturingAgentChatService();
        MockMvc anonymousMvc = MockMvcBuilders.standaloneSetup(
                        new AgentChatController(
                                service,
                                new AnonymousCurrentUserProvider("anonymous"),
                                fixedClock()))
                .setControllerAdvice(new UserAuthExceptionHandler())
                .build();

        anonymousMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isOk());

        assertEquals("anonymous", service.lastUserId);
    }

    @Test
    void controllerCreatesRequestMetadataBeforeCallingService()
            throws Exception {
        CapturingAgentChatService service = new CapturingAgentChatService();
        MockMvc contextMvc = MockMvcBuilders.standaloneSetup(
                        new AgentChatController(
                                service,
                                new AnonymousCurrentUserProvider("anonymous"),
                                fixedClock()))
                .setControllerAdvice(new UserAuthExceptionHandler())
                .build();

        contextMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Hello"
                                }
                                """))
                .andExpect(status().isOk());

        assertEquals(fixedClock().instant(), service.lastMetadata.requestAt());
    }

    private Clock fixedClock() {
        return Clock.fixed(
                Instant.parse("2026-07-21T02:00:00Z"),
                ZoneOffset.UTC);
    }

    @Test
    void chatReturnsServerErrorWhenServiceFails() throws Exception {
        agentChatService.fail = true;

        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "conversationId": "conversation-a",
                                  "message": "Introduce AgentScope Java"
                                }
                                """))
                .andExpect(status().isInternalServerError());
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        FakeCurrentUserProvider testCurrentUserProvider() {
            return new FakeCurrentUserProvider();
        }

        @Bean
        @Primary
        CapturingAgentChatService testAgentChatService() {
            return new CapturingAgentChatService();
        }
    }

    static final class FakeCurrentUserProvider implements CurrentUserProvider {
        RuntimeException failure;

        @Override
        public String requireUserId(HttpServletRequest request) {
            if (failure != null) throw failure;
            return "user-42";
        }

        @Override
        public String requireUserId(String rawToken) {
            if (failure != null) throw failure;
            return "user-42";
        }
    }

    static final class CapturingAgentChatService implements AgentChatService {
        boolean fail;
        String lastUserId;
        String lastConversationId;
        String lastMessage;
        RequestMetadata lastMetadata;

        @Override
        public String chat(String userId, String conversationId, String message) {
            if (fail) {
                throw new IllegalStateException("api key missing");
            }
            this.lastUserId = userId;
            this.lastConversationId = conversationId;
            this.lastMessage = message;
            this.lastMetadata = RequestMetadataContextHolder.current()
                    .orElse(null);
            return "ok";
        }
    }
}
