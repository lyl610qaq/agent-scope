package com.example.demoscope.common.memory;

import com.example.demoscope.domain.memory.MemoryTurn;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RedisShortTermMemoryStoreTest {

    private static final Duration TTL = Duration.ofDays(7);
    private static final Instant REQUEST_AT =
            Instant.parse("2026-07-21T02:00:00Z");

    @Test
    void keyUsesDelimitedIdentityHash() {
        assertEquals(
                ShortTermMemoryKeyFactory.create("user-a", "conversation-a"),
                ShortTermMemoryKeyFactory.create("user-a", "conversation-a"));
        assertNotEquals(
                ShortTermMemoryKeyFactory.create("ab", "c"),
                ShortTermMemoryKeyFactory.create("a", "bc"));
        assertFalse(ShortTermMemoryKeyFactory
                .create("user-a", "conversation-a")
                .contains("user-a"));
    }

    @Test
    void appendPassesOriginalPayloadRequestTimeCutoffAndTtlToLua() {
        RScript script = mock(RScript.class);
        RedisShortTermMemoryStore store = store(script);

        store.append("user-a", "conversation-a", new MemoryTurn(
                "request-1", "原始问题", "完整回答", REQUEST_AT));

        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisMemoryScripts.APPEND),
                eq(RScript.ReturnType.INTEGER),
                anyList(),
                eq(REQUEST_AT.toEpochMilli()),
                contains("\"userMessage\":\"原始问题\""),
                eq(REQUEST_AT.minus(TTL).toEpochMilli()),
                eq(TTL.toMillis()));
    }

    @Test
    void recentSkipsMalformedJsonAndSortsEqualScoresByRequestId()
            throws Exception {
        RScript script = mock(RScript.class);
        ObjectMapper mapper = mapper();
        MemoryTurn second = new MemoryTurn(
                "request-b", "q2", "a2", REQUEST_AT);
        MemoryTurn first = new MemoryTurn(
                "request-a", "q1", "a1", REQUEST_AT);
        doReturn(List.of(
                mapper.writeValueAsString(second),
                "{broken-json",
                mapper.writeValueAsString(first)))
                .when(script).eval(
                        eq(RScript.Mode.READ_WRITE),
                        eq(RedisMemoryScripts.RECENT),
                        eq(RScript.ReturnType.MULTI),
                        anyList(), any(), any(), any(), any());
        RedisShortTermMemoryStore store =
                new RedisShortTermMemoryStore(script, mapper, TTL);

        assertEquals(
                List.of(first, second),
                store.recent(
                        "user-a", "conversation-a", REQUEST_AT, 10));
    }

    @Test
    void recentPassesExclusiveSevenDayCutoffUpperBoundAndLimitToLua() {
        RScript script = mock(RScript.class);
        doReturn(List.of()).when(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisMemoryScripts.RECENT),
                eq(RScript.ReturnType.MULTI),
                anyList(), any(), any(), any(), any());
        RedisShortTermMemoryStore store = store(script);

        assertEquals(
                List.of(),
                store.recent("user-a", "conversation-a", REQUEST_AT, 3));

        verify(script).eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedisMemoryScripts.RECENT),
                eq(RScript.ReturnType.MULTI),
                anyList(),
                eq(REQUEST_AT.minus(TTL).toEpochMilli()),
                eq(REQUEST_AT.toEpochMilli()),
                eq(3),
                eq(TTL.toMillis()));
        assertTrue(RedisMemoryScripts.APPEND.contains("'(' .. ARGV[3]"));
        assertTrue(RedisMemoryScripts.RECENT.contains("'(' .. ARGV[1]"));
    }

    @Test
    void rejectsInvalidLimitsAndTtl() {
        RScript script = mock(RScript.class);
        assertThrows(
                IllegalArgumentException.class,
                () -> new RedisShortTermMemoryStore(
                        script, mapper(), Duration.ZERO));
        RedisShortTermMemoryStore store = store(script);
        assertThrows(
                IllegalArgumentException.class,
                () -> store.recent(
                        "user-a", "conversation-a", REQUEST_AT, 0));
    }

    private RedisShortTermMemoryStore store(RScript script) {
        return new RedisShortTermMemoryStore(script, mapper(), TTL);
    }

    private ObjectMapper mapper() {
        return new ObjectMapper().registerModule(new JavaTimeModule());
    }
}
