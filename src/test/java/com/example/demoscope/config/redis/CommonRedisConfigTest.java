package com.example.demoscope.config.redis;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.redisson.api.Node;
import org.redisson.api.NodesGroup;
import org.redisson.api.RedissonClient;
import org.redisson.codec.CompositeCodec;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.ApplicationRunner;

class CommonRedisConfigTest {

    @Test
    void createsRuoYiCompatibleSingleServerConfig() {
        Config config = CommonRedisConfig.redissonConfig(
                "localhost",
                6379,
                2,
                "",
                "");

        SingleServerConfig server = config.useSingleServer();
        assertEquals("redis://localhost:6379", server.getAddress());
        assertEquals(2, server.getDatabase());
        assertNull(server.getUsername());
        assertNull(server.getPassword());
        assertInstanceOf(CompositeCodec.class, config.getCodec());
    }

    @Test
    void appliesConfiguredRedisCredentials() {
        Config config = CommonRedisConfig.redissonConfig(
                "redis.internal",
                6380,
                5,
                "agent",
                "secret");

        SingleServerConfig server = config.useSingleServer();
        assertEquals("agent", server.getUsername());
        assertEquals("secret", server.getPassword());
    }

    @Test
    void startupVerifierRejectsUnavailableRedis() {
        RedissonClient client = clientWithPingResult(false);
        ApplicationRunner runner = CommonRedisConfig.redisStartupVerifier(client);

        assertThrows(IllegalStateException.class, () -> runner.run(null));
    }

    @Test
    void startupVerifierAcceptsAvailableRedis() {
        RedissonClient client = clientWithPingResult(true);
        ApplicationRunner runner = CommonRedisConfig.redisStartupVerifier(client);

        assertDoesNotThrow(() -> runner.run(null));
    }

    @SuppressWarnings("unchecked")
    private RedissonClient clientWithPingResult(boolean available) {
        RedissonClient client = mock(RedissonClient.class);
        NodesGroup<Node> nodes = mock(NodesGroup.class);
        when(client.getNodesGroup()).thenReturn(nodes);
        when(nodes.pingAll(5, TimeUnit.SECONDS)).thenReturn(available);
        return client;
    }
}
