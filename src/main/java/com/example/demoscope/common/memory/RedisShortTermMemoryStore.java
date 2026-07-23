package com.example.demoscope.common.memory;

import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.memory.ShortTermMemoryStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RedisShortTermMemoryStore
        implements ShortTermMemoryStore {

    private static final Logger log = LoggerFactory.getLogger(
            RedisShortTermMemoryStore.class);

    private final RScript script;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public RedisShortTermMemoryStore(
            RedissonClient redissonClient,
            ObjectMapper objectMapper,
            Duration ttl) {
        this(redissonClient.getScript(StringCodec.INSTANCE), objectMapper, ttl);
    }

    RedisShortTermMemoryStore(
            RScript script,
            ObjectMapper objectMapper,
            Duration ttl) {
        this.script = Objects.requireNonNull(script, "script");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        this.ttl = ttl;
    }

    @Override
    public void append(
            String userId,
            String conversationId,
            MemoryTurn turn) {
        Objects.requireNonNull(turn, "turn");
        String key = ShortTermMemoryKeyFactory.create(
                userId,
                conversationId);
        try {
            String json = objectMapper.writeValueAsString(turn);
            script.eval(
                    RScript.Mode.READ_WRITE,
                    RedisMemoryScripts.APPEND,
                    RScript.ReturnType.INTEGER,
                    List.of(key),
                    turn.createdAt().toEpochMilli(),
                    json,
                    turn.createdAt().minus(ttl).toEpochMilli(),
                    ttl.toMillis());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "short-term memory serialization failed",
                    exception);
        }
    }

    @Override
    public List<MemoryTurn> recent(
            String userId,
            String conversationId,
            Instant requestAt,
            int maxTurns) {
        Objects.requireNonNull(requestAt, "requestAt");
        if (maxTurns <= 0) {
            throw new IllegalArgumentException("maxTurns must be positive");
        }
        String key = ShortTermMemoryKeyFactory.create(
                userId,
                conversationId);
        List<Object> values = script.eval(
                RScript.Mode.READ_WRITE,
                RedisMemoryScripts.RECENT,
                RScript.ReturnType.MULTI,
                List.of(key),
                requestAt.minus(ttl).toEpochMilli(),
                requestAt.toEpochMilli(),
                maxTurns,
                ttl.toMillis());
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<MemoryTurn> turns = new ArrayList<>();
        for (Object value : values) {
            try {
                turns.add(objectMapper.readValue(
                        String.valueOf(value),
                        MemoryTurn.class));
            } catch (JsonProcessingException exception) {
                log.warn(
                        "跳过损坏的短期记忆，key={}，异常={}",
                        key,
                        exception.getClass().getSimpleName());
            }
        }
        return turns.stream()
                .sorted(Comparator.comparing(MemoryTurn::createdAt)
                        .thenComparing(MemoryTurn::requestId))
                .toList();
    }
}
