package com.example.demoscope.common.memory;

import com.example.demoscope.domain.memory.MemoryTurn;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REDIS_INTEGRATION", matches = "true")
class RedisShortTermMemoryStoreIntegrationTest {

    private RedissonClient redisson;
    private RedisShortTermMemoryStore store;
    private String userId;
    private String conversationId;

    @BeforeEach
    void setUp() {
        Config config = new Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:6379");
        redisson = Redisson.create(config);
        store = new RedisShortTermMemoryStore(
                redisson,
                new ObjectMapper().registerModule(new JavaTimeModule()),
                Duration.ofDays(7));
        userId = "integration-user-" + UUID.randomUUID();
        conversationId = "integration-conversation-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        redisson.getKeys().delete(
                ShortTermMemoryKeyFactory.create(userId, conversationId));
        redisson.shutdown();
    }

    @Test
    void keepsSevenDayBoundaryRefreshesTtlAndPreservesConcurrentTurns()
            throws Exception {
        Instant requestAt = Instant.parse("2026-07-21T02:00:00Z");
        store.append(userId, conversationId, new MemoryTurn(
                "expired",
                "old",
                "old-answer",
                requestAt.minus(Duration.ofDays(7)).minusMillis(1)));
        store.append(userId, conversationId, new MemoryTurn(
                "boundary",
                "boundary",
                "boundary-answer",
                requestAt.minus(Duration.ofDays(7))));

        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> writes = IntStream.range(0, 20)
                    .mapToObj(index -> (Callable<Void>) () -> {
                        store.append(userId, conversationId, new MemoryTurn(
                                "request-" + index,
                                "question-" + index,
                                "answer-" + index,
                                requestAt));
                        return null;
                    })
                    .toList();
            for (Future<Void> future : executor.invokeAll(writes)) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        List<MemoryTurn> turns =
                store.recent(userId, conversationId, requestAt, 100);
        assertFalse(turns.stream()
                .anyMatch(turn -> turn.requestId().equals("expired")));
        assertTrue(turns.stream()
                .anyMatch(turn -> turn.requestId().equals("boundary")));
        assertEquals(20, turns.stream()
                .filter(turn -> turn.requestId().startsWith("request-"))
                .count());
        assertEquals(
                5,
                store.recent(userId, conversationId, requestAt, 5).size());

        long ttl = redisson.getScoredSortedSet(
                ShortTermMemoryKeyFactory.create(userId, conversationId),
                StringCodec.INSTANCE).remainTimeToLive();
        assertTrue(ttl > 0 && ttl <= Duration.ofDays(7).toMillis());
    }
}
