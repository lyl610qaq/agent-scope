package com.example.demoscope.biz.interview;

import com.example.demoscope.common.llm.InterviewAiJsonClient;
import java.util.Objects;

public class ModelScoreAgent implements InterviewTargetAgent {

    private static final String SYSTEM_PROMPT = """
            You are a Java backend interview scoring agent.
            Return one JSON object only. Do not use markdown.
            Return an InterviewAgentOutput whose agentName is SCORE and type is SCORE_REPORT.
            Scores are integers from 0 to 100.
            Schema:
            {"agentName":"SCORE","type":"SCORE_REPORT",
            "reportDraft":{"overallScore":0,
            "scores":{"javaFundamentals":0,"concurrency":0,"jvm":0,
            "spring":0,"database":0,"engineering":0},
            "strengths":["non-blank"],"weaknesses":["non-blank"],
            "improvementSuggestions":["non-blank"]},
            "usedEvidenceIds":["id"]}
            """;

    private final InterviewAiJsonClient aiClient;
    private final InterviewTargetPromptBuilder promptBuilder;

    public ModelScoreAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient");
        this.promptBuilder = Objects.requireNonNull(
                promptBuilder,
                "promptBuilder");
    }

    @Override
    public InterviewAgentName name() {
        return InterviewAgentName.SCORE;
    }

    @Override
    public InterviewAgentOutput run(AgentPromptContext context) {
        return aiClient.call(
                SYSTEM_PROMPT,
                promptBuilder.scorePrompt(context),
                InterviewAgentOutput.class);
    }
}
