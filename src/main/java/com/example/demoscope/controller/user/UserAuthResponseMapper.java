package com.example.demoscope.controller.user;

import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.UserAccount;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
public final class UserAuthResponseMapper {

    public UserResponse toUser(UserAccount user) {
        return new UserResponse(
                user.id().toString(),
                user.username(),
                maskPhone(user.phone()),
                user.nickname(),
                user.status().name(),
                user.createdAt());
    }

    public LoginResponse toLogin(LoginResult result) {
        return new LoginResponse(
                "Bearer",
                result.token().rawToken(),
                result.ttl().toSeconds(),
                toUser(result.user()));
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "****";
        }
        return phone.substring(0, 3)
                + "****"
                + phone.substring(phone.length() - 4);
    }

    public record UserResponse(
            String userId,
            String username,
            String phone,
            String nickname,
            String status,
            Instant createdAt) {
    }

    public record LoginResponse(
            String tokenType,
            String accessToken,
            long expiresInSeconds,
            UserResponse user) {
    }
}
