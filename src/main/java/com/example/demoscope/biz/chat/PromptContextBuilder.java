package com.example.demoscope.biz.chat;

import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.example.demoscope.domain.memory.MemoryContext;
import com.example.demoscope.domain.memory.MemoryTurn;
import java.util.Objects;

public class PromptContextBuilder {

    private final EvidencePromptRenderer evidencePromptRenderer;

    public PromptContextBuilder(
            EvidencePromptRenderer evidencePromptRenderer) {
        this.evidencePromptRenderer = Objects.requireNonNull(
                evidencePromptRenderer,
                "evidencePromptRenderer");
    }

    public String build(
            String systemInstructions,
            MemoryContext context,
            EvidenceAnalysisResult evidenceAnalysis,
            String userMessage) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(evidenceAnalysis, "evidenceAnalysis");
        StringBuilder prompt = new StringBuilder();
        appendSection(prompt, "System instructions", systemInstructions);

        if (!context.shortTermTurns().isEmpty()) {
            StringBuilder turns = new StringBuilder();
            for (MemoryTurn turn : context.shortTermTurns()) {
                turns.append("User: ")
                        .append(turn.userMessage())
                        .append('\n')
                        .append("Assistant: ")
                        .append(turn.assistantMessage())
                        .append('\n');
            }
            appendSection(
                    prompt,
                    "Short-term memory",
                    turns.toString().trim());
        }

        appendSection(
                prompt,
                "Evidence analysis",
                evidencePromptRenderer.render(evidenceAnalysis).trim());
        prompt.append("User question:\n").append(userMessage);
        return prompt.toString();
    }

    private void appendSection(
            StringBuilder target,
            String title,
            String content) {
        target.append(title)
                .append(":\n")
                .append(content)
                .append("\n\n");
    }
}
