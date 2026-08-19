package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

@EnabledIfEnvironmentVariable(named = "REDIS_INTEGRATION", matches = "true")
class RedissonUserSessionStoreIntegrationTest {

    private static final Duration TTL = Duration.ofMinutes(5);

    private RedissonClient redisson;
    private RedissonUserSessionStore store;
    private String prefix;

    @BeforeEach
    void setUp() {
        Config config = new Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:6379");
        redisson = Redisson.create(config);
        prefix = "agentscope:test:auth:" + UUID.randomUUID();
        store = new RedissonUserSessionStore(redisson, prefix);
    }

    @AfterEach
    void tearDown() {
        if (redisson != null) {
            redisson.getKeys().deleteByPattern(prefix + "*");
            redisson.shutdown();
        }
    }

    @Test
    void revokeAllInvalidatesOnlyThatUsersDevices() {
        Instant now = Instant.now();
        store.create("user-1", "digest-1", now, TTL);
        store.create("user-1", "digest-2", now, TTL);
        store.create("user-2", "digest-3", now, TTL);

        assertEquals(
                Optional.of("user-1"),
                store.findUserIdAndRefresh("digest-1", TTL));

        store.revokeAll("user-1");

        assertEquals(Optional.empty(), store.findUserIdAndRefresh("digest-1", TTL));
        assertEquals(Optional.empty(), store.findUserIdAndRefresh("digest-2", TTL));
        assertEquals(
                Optional.of("user-2"),
                store.findUserIdAndRefresh("digest-3", TTL));
    }
}
