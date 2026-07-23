package com.example.demoscope.biz.memory;

import com.example.demoscope.biz.interview.MemoryWriteDecision;
import com.example.demoscope.biz.memory.DefaultInterviewMemoryWriter;
import com.example.demoscope.biz.memory.InterviewMemoryContextProvider;
import com.example.demoscope.domain.interview.InterviewSession;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.domain.rag.SemanticQuery;
import com.example.demoscope.biz.memory.LongTermMemoryPolicy;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.LongTermMemoryCandidate;
import com.example.demoscope.domain.memory.LongTermMemoryCategory;
import com.example.demoscope.domain.memory.LongTermMemoryRepository;
import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.memory.ShortTermMemoryStore;
import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.request.RequestMetadata;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class InterviewMemorySupportTest {

    private static final Instant REQUEST_AT =
            Instant.parse("2026-07-21T02:00:00Z");
    private static final Clock CLOCK =
            Clock.fixed(REQUEST_AT, ZoneOffset.UTC);

    @Test
    void memoryProviderReadsShortAndLongTermMemoryForInterviewKey() {
        CapturingShortTermMemoryStore shortTerm = new CapturingShortTermMemoryStore();
        CapturingLongTermMemoryRepository longTerm =
                new CapturingLongTermMemoryRepository();
        InterviewSnapshot snapshot = snapshot();
        shortTerm.turns.add(new MemoryTurn(
                "interview-memory",
                "previous note",
                Instant.EPOCH));
        longTerm.memories.add(new LongTermMemory(
                "memory-1",
                "user-42",
                LongTermMemoryCategory.STABLE_FACT,
                "stable memory",
                "conversation",
                0.9,
                Instant.EPOCH,
                Instant.EPOCH));
        InterviewMemoryContextProvider provider =
                new InterviewMemoryContextProvider(
                        shortTerm,
                        longTerm,
                        input -> new float[] {0.1f},
                        CLOCK,
                        10);

        List<MemoryTurn> turns = RequestMetadataContextHolder.callWithContext(
                new RequestMetadata("request-42", REQUEST_AT),
                () -> provider.shortTerm(snapshot));

        assertEquals(List.of("previous note"), turns.stream()
                .map(MemoryTurn::assistantMessage)
                .toList());
        assertEquals(List.of("stable memory"), provider.longTerm(snapshot)
                .stream()
                .map(LongTermMemory::text)
                .toList());
        assertEquals("user-42", shortTerm.lastUserId);
        assertEquals("interview:" + snapshot.session().id(), shortTerm.lastConversationId);
        assertEquals(REQUEST_AT, shortTerm.lastRequestAt);
        assertEquals(10, shortTerm.lastMaxTurns);
        assertEquals("user-42", longTerm.lastUserId);
    }

    @Test
    void memoryWriterAppliesPolicyAndUsesInterviewKey() {
        CapturingShortTermMemoryStore shortTerm = new CapturingShortTermMemoryStore();
        CapturingLongTermMemoryRepository longTerm =
                new CapturingLongTermMemoryRepository();
        DefaultInterviewMemoryWriter writer = new DefaultInterviewMemoryWriter(
                shortTerm,
                longTerm,
                new LongTermMemoryPolicy(),
                CLOCK);
        InterviewSnapshot snapshot = snapshot();

        RequestMetadataContextHolder.runWithContext(
                new RequestMetadata("request-42", REQUEST_AT),
                () -> writer.write(
                        snapshot,
                        new MemoryWriteDecision(
                                List.of("candidate needs hashmap follow-up"),
                                List.of(
                                        "safe long memory",
                                        "Bearer secret-token"),
                                "continuity")));

        assertEquals("user-42", shortTerm.lastUserId);
        assertEquals("interview:" + snapshot.session().id(), shortTerm.lastConversationId);
        assertEquals(List.of("candidate needs hashmap follow-up"), shortTerm.appended
                .stream()
                .map(MemoryTurn::assistantMessage)
                .toList());
        assertEquals("request-42", shortTerm.appended.get(0).requestId());
        assertEquals(REQUEST_AT, shortTerm.appended.get(0).createdAt());
        assertEquals(List.of("safe long memory"), longTerm.saved
                .stream()
                .map(LongTermMemoryCandidate::text)
                .toList());
    }

    private InterviewSnapshot snapshot() {
        UUID interviewId = UUID.fromString(
                "00000000-0000-0000-0000-000000000801");
        InterviewSession session = new InterviewSession(
                interviewId,
                "user-42",
                InterviewSession.Direction.JAVA_BACKEND,
                InterviewSession.Difficulty.MIDDLE,
                InterviewSession.Status.IN_PROGRESS,
                1,
                null,
                0,
                1,
                Instant.EPOCH,
                Instant.EPOCH,
                null);
        return new InterviewSnapshot(session, List.of(), List.of(), null);
    }

    private static final class CapturingShortTermMemoryStore
            implements ShortTermMemoryStore {

        private final List<MemoryTurn> turns = new ArrayList<>();
        private final List<MemoryTurn> appended = new ArrayList<>();
        private String lastUserId;
        private String lastConversationId;
        private Instant lastRequestAt;
        private int lastMaxTurns;

        @Override
        public void append(String userId, String conversationId, MemoryTurn turn) {
            lastUserId = userId;
            lastConversationId = conversationId;
            appended.add(turn);
        }

        @Override
        public List<MemoryTurn> recent(
                String userId,
                String conversationId,
                Instant requestAt,
                int maxTurns) {
            lastRequestAt = requestAt;
            lastMaxTurns = maxTurns;
            lastUserId = userId;
            lastConversationId = conversationId;
            return List.copyOf(turns);
        }
    }

    private static final class CapturingLongTermMemoryRepository
            implements LongTermMemoryRepository {

        private final List<LongTermMemory> memories = new ArrayList<>();
        private final List<LongTermMemoryCandidate> saved = new ArrayList<>();
        private String lastUserId;

        @Override
        public List<LongTermMemory> findRelevant(String userId, SemanticQuery query) {
            lastUserId = userId;
            return List.copyOf(memories);
        }

        @Override
        public void save(
                String userId,
                String conversationId,
                LongTermMemoryCandidate candidate) {
            lastUserId = userId;
            saved.add(candidate);
        }
    }
}
