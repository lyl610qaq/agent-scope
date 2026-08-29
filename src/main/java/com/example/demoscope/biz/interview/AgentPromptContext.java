package com.example.demoscope.biz.interview;

import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.interview.InterviewQuestion;
import com.example.demoscope.domain.interview.InterviewSnapshot;
import com.example.demoscope.domain.memory.LongTermMemory;
import com.example.demoscope.domain.memory.MemoryTurn;
import java.util.List;
import java.util.Objects;

public record AgentPromptContext(
        InterviewSnapshot snapshot,
        InterviewAgentTask task,
        InterviewQuestion currentQuestion,
        String candidateAnswer,
        List<MemoryTurn> shortTermMemory,
        List<LongTermMemory> longTermMemory,
        EvidenceAnalysisResult evidenceAnalysis,
        RouterDecision routerDecision) {

    public AgentPromptContext {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(task, "task");
        shortTermMemory = List.copyOf(
                Objects.requireNonNull(shortTermMemory, "shortTermMemory"));
        longTermMemory = List.copyOf(
                Objects.requireNonNull(longTermMemory, "longTermMemory"));
    }

    public AgentPromptContext withRouterDecision(RouterDecision decision) {
        return new AgentPromptContext(
                snapshot,
                task,
                currentQuestion,
                candidateAnswer,
                shortTermMemory,
                longTermMemory,
                evidenceAnalysis,
                decision);
    }

    public AgentPromptContext withEvidenceAnalysis(
            EvidenceAnalysisResult analysis) {
        return new AgentPromptContext(
                snapshot,
                task,
                currentQuestion,
                candidateAnswer,
                shortTermMemory,
                longTermMemory,
                Objects.requireNonNull(analysis, "analysis"),
                routerDecision);
    }
}
