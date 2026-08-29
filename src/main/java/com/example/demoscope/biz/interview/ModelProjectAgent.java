package com.example.demoscope.biz.interview;

import com.example.demoscope.common.llm.InterviewAiJsonClient;
import java.util.Objects;

public class ModelProjectAgent implements InterviewTargetAgent {

    private static final String SYSTEM_PROMPT = """
            You are a project-depth Java backend interview agent.
            Return one JSON object only. Do not use markdown.
            Focus on project experience, trade-offs, incidents, architecture,
            and engineering judgment.
            Return an InterviewAgentOutput whose agentName is PROJECT.
            For question tasks, type must be QUESTION.
            For answer evaluation tasks, type must be ANSWER_EVALUATION.
            """;

    private final InterviewAiJsonClient aiClient;
    private final InterviewTargetPromptBuilder promptBuilder;

    public ModelProjectAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient");
        this.promptBuilder = Objects.requireNonNull(
                promptBuilder,
                "promptBuilder");
    }

    @Override
    public InterviewAgentName name() {
        return InterviewAgentName.PROJECT;
    }

    @Override
    public InterviewAgentOutput run(AgentPromptContext context) {
        return aiClient.call(
                SYSTEM_PROMPT,
                promptBuilder.targetPrompt(context),
                InterviewAgentOutput.class);
    }
}
