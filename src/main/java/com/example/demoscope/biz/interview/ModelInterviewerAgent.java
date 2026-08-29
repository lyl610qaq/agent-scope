package com.example.demoscope.biz.interview;

import com.example.demoscope.common.llm.InterviewAiJsonClient;
import java.util.Objects;

public class ModelInterviewerAgent implements InterviewTargetAgent {

    private static final String SYSTEM_PROMPT = """
            You are a general Java technical interviewer agent.
            Return one JSON object only. Do not use markdown.
            Keep the interview coherent and avoid repeating questions.
            Return an InterviewAgentOutput whose agentName is INTERVIEWER.
            For question tasks, type must be QUESTION.
            For answer evaluation tasks, type must be ANSWER_EVALUATION.
            """;

    private final InterviewAiJsonClient aiClient;
    private final InterviewTargetPromptBuilder promptBuilder;

    public ModelInterviewerAgent(
            InterviewAiJsonClient aiClient,
            InterviewTargetPromptBuilder promptBuilder) {
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient");
        this.promptBuilder = Objects.requireNonNull(
                promptBuilder,
                "promptBuilder");
    }

    @Override
    public InterviewAgentName name() {
        return InterviewAgentName.INTERVIEWER;
    }

    @Override
    public InterviewAgentOutput run(AgentPromptContext context) {
        return aiClient.call(
                SYSTEM_PROMPT,
                promptBuilder.targetPrompt(context),
                InterviewAgentOutput.class);
    }
}
