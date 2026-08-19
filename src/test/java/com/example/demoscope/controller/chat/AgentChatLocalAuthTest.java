package com.example.demoscope.controller.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.controller.user.UserAuthExceptionHandler;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.chat.AgentChatService;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AgentChatLocalAuthTest {

    private CapturingAgentChatService agentChatService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        agentChatService = new CapturingAgentChatService();
        SessionTokenService tokenService = mock(SessionTokenService.class);
        UserSessionStore sessionStore = mock(UserSessionStore.class);
        when(tokenService.digest(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(sessionStore.findUserIdAndRefresh(
                anyString(), any(Duration.class)))
                .thenAnswer(invocation -> "valid-token".equals(invocation.getArgument(0))
                        ? Optional.of("user-42")
                        : Optional.empty());
        CurrentUserProvider userContext = new LocalCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                tokenService,
                sessionStore,
                Duration.ofDays(7));
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AgentChatController(
                                agentChatService,
                                userContext,
                                Clock.systemUTC()))
                .setControllerAdvice(new UserAuthExceptionHandler())
                .build();
    }

    @Test
    void missingTokenReturnsUnauthorized() throws Exception {
        performChat(null).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidTokenReturnsUnauthorized() throws Exception {
        performChat("Bearer invalid-token").andExpect(status().isUnauthorized());
    }

    @Test
    void validLocalTokenPassesUserIdToChatService() throws Exception {
        performChat("Bearer valid-token").andExpect(status().isOk());

        assertEquals("user-42", agentChatService.lastUserId);
        assertEquals("conversation-a", agentChatService.lastConversationId);
    }

    private org.springframework.test.web.servlet.ResultActions performChat(
            String authorization) throws Exception {
        var request = post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "conversationId": "conversation-a",
                          "message": "Hello"
                        }
                        """);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mockMvc.perform(request);
    }

    private static final class CapturingAgentChatService
            implements AgentChatService {
        private String lastUserId;
        private String lastConversationId;

        @Override
        public String chat(String userId, String conversationId, String message) {
            this.lastUserId = userId;
            this.lastConversationId = conversationId;
            return "ok";
        }
    }
}
