package com.example.demoscope.biz.interview;

import com.example.demoscope.common.llm.InterviewAiJsonClient;
import java.util.Objects;

public class ModelJavaSkillAgent implements InterviewTargetAgent {

    private static final String SYSTEM_PROMPT = """
            You are a Java skill interview agent.
            Return one JSON object only. Do not use markdown.
            Focus on Java fundamentals, JVM, concurrency, collections, and Spring.
            Return an InterviewAgentOutput whose agentName is JAVA_SKILL.
            For question tasks, type must be QUESTION.
            For answer evaluation tasks, type must be ANSWER_EVALUATION.
            Schema for QUESTION:
            {"agentName":"JAVA_SKILL","type":"QUESTION",
            "generatedQuestion":{"question":"non-blank",
            "skillTags":["tag"],"evidenceIds":["id"]},
            "usedEvidenceIds":["id"]}
            Schema for ANSWER_EVALUATION:
            {"agentName":"JAVA_SKILL","type":"ANSWER_EVALUATION",
            "answerEvaluation":{"internalEvaluation":"non-blank",
            "abilityTags":["tag"],"decision":"FOLLOW_UP|NEXT_MAIN_QUESTION",
            "followUpQuestion":"required only for FOLLOW_UP",
            "decisionReason":"non-blank"},"usedEvidenceIds":["id"]}
            """;

    private final InterviewAiJsonClient aiClient;
    private final InterviewTargetPromptBuilder promptBuilder;

    public ModelJavaSkillAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient");
        this.promptBuilder = Objects.requireNonNull(
                promptBuilder,
                "promptBuilder");
    }

    @Override
    public InterviewAgentName name() {
        return InterviewAgentName.JAVA_SKILL;
    }

    @Override
    public InterviewAgentOutput run(AgentPromptContext context) {
        return aiClient.call(
                SYSTEM_PROMPT,
                promptBuilder.targetPrompt(context),
                InterviewAgentOutput.class);
    }
}
