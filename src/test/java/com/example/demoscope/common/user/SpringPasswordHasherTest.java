package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.demoscope.domain.user.PasswordHasher;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

class SpringPasswordHasherTest {

    @Test
    void hashesAndMatchesWithoutRetainingRawPassword() {
        PasswordHasher hasher = new SpringPasswordHasher(
                PasswordEncoderFactories.createDelegatingPasswordEncoder());

        String hash = hasher.hash("correct horse battery staple");

        assertNotEquals("correct horse battery staple", hash);
        assertTrue(hash.startsWith("{bcrypt}"));
        assertTrue(hasher.matches("correct horse battery staple", hash));
        assertFalse(hasher.matches("wrong password", hash));
    }
}
