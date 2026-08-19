package com.example.demoscope.common.user;

import com.example.demoscope.domain.user.SessionToken;
import com.example.demoscope.domain.user.SessionTokenService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

public final class SecureSessionTokenService implements SessionTokenService {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom secureRandom;

    public SecureSessionTokenService() {
        this(new SecureRandom());
    }

    SecureSessionTokenService(SecureRandom secureRandom) {
        this.secureRandom = secureRandom;
    }

    @Override
    public SessionToken generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new SessionToken(rawToken, digest(rawToken));
    }

    @Override
    public String digest(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
