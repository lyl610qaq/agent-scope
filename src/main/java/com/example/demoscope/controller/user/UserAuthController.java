package com.example.demoscope.controller.user;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.controller.user.UserAuthResponseMapper.LoginResponse;
import com.example.demoscope.controller.user.UserAuthResponseMapper.UserResponse;
import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.service.user.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@ConditionalOnProperty(
        name = "agentscope.user.enabled",
        havingValue = "true",
        matchIfMissing = true)
public final class UserAuthController {

    private final UserAuthService service;
    private final BearerTokenExtractor tokenExtractor;
    private final UserAuthResponseMapper responseMapper;

    public UserAuthController(
            UserAuthService service,
            BearerTokenExtractor tokenExtractor,
            UserAuthResponseMapper responseMapper) {
        this.service = Objects.requireNonNull(service, "service");
        this.tokenExtractor = Objects.requireNonNull(tokenExtractor, "tokenExtractor");
        this.responseMapper = Objects.requireNonNull(responseMapper, "responseMapper");
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(
            @Valid @RequestBody RegisterRequest request) {
        UserAccount user = service.register(
                request.username(),
                request.phone(),
                request.password(),
                request.nickname());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(responseMapper.toUser(user));
    }

    @PostMapping("/login")
    public LoginResponse login(
            HttpServletRequest servletRequest,
            @Valid @RequestBody LoginRequest request) {
        LoginResult result = service.login(
                request.account(),
                request.password(),
                servletRequest.getRemoteAddr());
        return responseMapper.toLogin(result);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest servletRequest) {
        service.logout(tokenExtractor.extract(servletRequest));
        return ResponseEntity.noContent().build();
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 20) String phone,
            @NotBlank @Size(min = 8, max = 64) String password,
            @Size(max = 64) String nickname) {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 64) String account,
            @NotBlank @Size(min = 8, max = 64) String password) {
    }
}
