package com.example.demoscope.controller.chat;

import com.example.demoscope.service.chat.AgentChatService;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.request.RequestMetadata;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;

import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/chat")
public class AgentChatController {

    private final AgentChatService agentChatService;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public AgentChatController(
            AgentChatService agentChatService,
            CurrentUserProvider currentUserProvider,
            Clock clock) {
        this.agentChatService = agentChatService;
        this.currentUserProvider = currentUserProvider;
        this.clock = clock;
    }

    @PostMapping
    public ChatResponse chat(
            HttpServletRequest servletRequest,
            @RequestBody ChatRequest request) {
        RequestMetadata metadata = RequestMetadata.create(clock);
        return RequestMetadataContextHolder.callWithContext(
                metadata,
                () -> chatWithinContext(servletRequest, request));
    }

    private ChatResponse chatWithinContext(
            HttpServletRequest servletRequest,
            ChatRequest request) {
        if (request == null || !StringUtils.hasText(request.message())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        if (!StringUtils.hasText(request.conversationId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId must not be blank");
        }

        String userId = currentUserProvider.requireUserId(servletRequest);

        try {
            return new ChatResponse(agentChatService.chat(userId, request.conversationId(), request.message()));
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, ex.getMessage(), ex);
        }
    }

    public record ChatRequest(String conversationId, String message) {
    }

    public record ChatResponse(String answer) {
    }
}
