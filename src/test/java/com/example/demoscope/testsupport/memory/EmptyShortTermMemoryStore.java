package com.example.demoscope.testsupport.memory;

import com.example.demoscope.domain.memory.MemoryTurn;
import com.example.demoscope.domain.memory.ShortTermMemoryStore;
import java.time.Instant;
import java.util.List;

public final class EmptyShortTermMemoryStore
        implements ShortTermMemoryStore {

    @Override
    public void append(
            String userId,
            String conversationId,
            MemoryTurn turn) {
    }

    @Override
    public List<MemoryTurn> recent(
            String userId,
            String conversationId,
            Instant requestAt,
            int maxTurns) {
        return List.of();
    }
}
