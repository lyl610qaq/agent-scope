package com.example.demoscope.controller.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.LocalCurrentUserProvider;
import com.example.demoscope.common.user.SecureSessionTokenService;
import com.example.demoscope.controller.chat.AgentChatController;
import com.example.demoscope.domain.user.SessionToken;
import com.example.demoscope.domain.user.SessionTokenService;
import com.example.demoscope.domain.user.UserSessionStore;
import com.example.demoscope.service.chat.AgentChatService;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AuthenticatedUserIsolationTest {

    @Test
    void chatReceivesDifferentLocalUuidForEachAuthenticatedUser()
            throws Exception {
        Duration ttl = Duration.ofDays(7);
        SessionTokenService tokens = new SecureSessionTokenService();
        SessionToken firstToken = tokens.generate();
        SessionToken secondToken = tokens.generate();
        String firstUser = UUID.randomUUID().toString();
        String secondUser = UUID.randomUUID().toString();
        Map<String, String> sessions = Map.of(
                firstToken.digest(), firstUser,
                secondToken.digest(), secondUser);
        UserSessionStore store = mock(UserSessionStore.class);
        when(store.findUserIdAndRefresh(anyString(), any(Duration.class)))
                .thenAnswer(invocation -> Optional.ofNullable(
                        sessions.get(invocation.getArgument(0))));
        CapturingChatService chat = new CapturingChatService();
        LocalCurrentUserProvider currentUser = new LocalCurrentUserProvider(
                new BearerTokenExtractor("Authorization"),
                tokens,
                store,
                ttl);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(
                        new AgentChatController(chat, currentUser, Clock.systemUTC()))
                .setControllerAdvice(new UserAuthExceptionHandler())
                .build();

        performChat(mockMvc, firstToken.rawToken(), "conversation-1");
        performChat(mockMvc, secondToken.rawToken(), "conversation-2");

        assertEquals(List.of(firstUser, secondUser), chat.userIds);
    }

    private void performChat(
            MockMvc mockMvc,
            String token,
            String conversationId) throws Exception {
        mockMvc.perform(post("/api/chat")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"conversationId":"%s","message":"hello"}
                                """.formatted(conversationId)))
                .andExpect(status().isOk());
    }

    private static final class CapturingChatService
            implements AgentChatService {
        private final List<String> userIds = new ArrayList<>();

        @Override
        public String chat(String userId, String conversationId, String message) {
            userIds.add(userId);
            return "ok";
        }
    }
}
