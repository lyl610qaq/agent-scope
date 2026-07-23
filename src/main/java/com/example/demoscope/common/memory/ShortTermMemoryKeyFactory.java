package com.example.demoscope.common.memory;

import com.example.demoscope.constant.memory.MemoryConstants;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class ShortTermMemoryKeyFactory {

    private ShortTermMemoryKeyFactory() {
    }

    static String create(String userId, String conversationId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException(
                    "conversationId must not be blank");
        }
        byte[] source = (userId + "\0" + conversationId)
                .getBytes(StandardCharsets.UTF_8);
        try {
            String hash = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(source));
            return MemoryConstants.SHORT_TERM_KEY_PREFIX
                    + "{" + hash + "}";
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }
}
