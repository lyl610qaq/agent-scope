package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.demoscope.domain.user.SessionToken;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SecureSessionTokenServiceTest {

    @Test
    void generatesUrlSafe256BitTokenAndStableDigest() {
        SecureSessionTokenService service = new SecureSessionTokenService();

        SessionToken first = service.generate();
        SessionToken second = service.generate();

        assertNotEquals(first.rawToken(), second.rawToken());
        assertFalse(first.rawToken().contains("="));
        assertEquals(32, Base64.getUrlDecoder().decode(first.rawToken()).length);
        assertEquals(first.digest(), service.digest(first.rawToken()));
        assertEquals(64, first.digest().length());
        assertTrue(first.digest().matches("[0-9a-f]{64}"));
    }
}
