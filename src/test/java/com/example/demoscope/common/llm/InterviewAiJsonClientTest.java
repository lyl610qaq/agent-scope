package com.example.demoscope.common.llm;

import com.example.demoscope.biz.tool.ToolCallingModelService;
import com.example.demoscope.domain.interview.InterviewAiContracts;
import com.example.demoscope.common.llm.InterviewAiJsonClient;
import com.example.demoscope.common.tool.ToolCallContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InterviewAiJsonClientTest {

    @Test
    void parsesDirectJsonAndRejectsMarkdownFences() {
        InterviewAiJsonClient client = clientReturning("""
                {"question":"Explain volatile","skillTags":["CONCURRENCY"],"evidenceIds":[]}
                """);

        InterviewAiContracts.GeneratedQuestion question = client.call(
                "system",
                "prompt",
                InterviewAiContracts.GeneratedQuestion.class);

        assertEquals("Explain volatile", question.question());

        InterviewAiJsonClient fenced = clientReturning("""
                ```json
                {"question":"bad","skillTags":[],"evidenceIds":[]}
                ```
                """);
        assertThrows(
                InterviewAiJsonClient.InvalidOutputException.class,
                () -> fenced.call(
                        "system",
                        "prompt",
                        InterviewAiContracts.GeneratedQuestion.class));
    }

    @Test
    void rejectsMissingQuestionAndInvalidFollowUpDecision() {
        assertThrows(
                InterviewAiJsonClient.InvalidOutputException.class,
                () -> clientReturning("{\"skillTags\":[],\"evidenceIds\":[]}")
                        .call(
                        "system",
                        "prompt",
                        InterviewAiContracts.GeneratedQuestion.class));

        InterviewAiJsonClient missingFollowUp = clientReturning("""
                {
                  "internalEvaluation":"partial",
                  "abilityTags":["JVM"],
                  "decision":"FOLLOW_UP",
                  "decisionReason":"needs detail"
                }
                """);
        assertThrows(
                InterviewAiJsonClient.InvalidOutputException.class,
                () -> missingFollowUp.call(
                        "system",
                        "prompt",
                        InterviewAiContracts.AnswerEvaluation.class));
    }

    @Test
    void parsesNestedScoreReportAndRejectsOutOfRangeScore() {
        InterviewAiContracts.ReportDraft report =
                clientReturning(reportJson(78)).call(
                        "system",
                        "prompt",
                        InterviewAiContracts.ReportDraft.class);

        assertEquals(78, report.overallScore());
        assertEquals(70, report.scores().concurrency());

        assertThrows(
                InterviewAiJsonClient.InvalidOutputException.class,
                () -> clientReturning(reportJson(101)).call(
                        "system",
                        "prompt",
                        InterviewAiContracts.ReportDraft.class));
    }

    @Test
    void usesInterviewTokenUsageContextWhenNoContextExists() {
        AtomicReference<TokenUsageContext> context = new AtomicReference<>();
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        when(model.generate(
                anyString(),
                anyString(),
                anyString(),
                any(ToolCallContext.class)))
                .thenAnswer(invocation -> {
            context.set(TokenUsageContextHolder.current());
            modelPurpose.set(ModelCallPurposeContextHolder.current());
            return """
                    {"question":"Explain HashMap","skillTags":["JAVA"],"evidenceIds":[]}
                    """;
                });

        new InterviewAiJsonClient(model, new ObjectMapper()).call(
                "system",
                "prompt",
                InterviewAiContracts.GeneratedQuestion.class);

        assertEquals("INTERVIEW", context.get().businessType());
        assertEquals(ModelCallPurpose.INTERVIEW, modelPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    @Test
    void restoresPurposeWhenModelFails() {
        IllegalStateException failure = new IllegalStateException("model unavailable");
        AtomicReference<ModelCallPurpose> modelPurpose = new AtomicReference<>();
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        when(model.generate(
                anyString(),
                anyString(),
                anyString(),
                any(ToolCallContext.class)))
                .thenAnswer(invocation -> {
                    modelPurpose.set(ModelCallPurposeContextHolder.current());
                    throw failure;
                });
        InterviewAiJsonClient client =
                new InterviewAiJsonClient(model, new ObjectMapper());

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> client.call(
                        "system",
                        "prompt",
                        InterviewAiContracts.GeneratedQuestion.class));

        assertSame(failure, thrown);
        assertEquals(ModelCallPurpose.INTERVIEW, modelPurpose.get());
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    private InterviewAiJsonClient clientReturning(String raw) {
        ToolCallingModelService model = mock(ToolCallingModelService.class);
        when(model.generate(
                anyString(),
                anyString(),
                anyString(),
                any(ToolCallContext.class)))
                .thenReturn(raw);
        return new InterviewAiJsonClient(model, new ObjectMapper());
    }

    private String reportJson(int overallScore) {
        return """
                {
                  "overallScore": %d,
                  "scores": {
                    "javaFundamentals": 82,
                    "concurrency": 70,
                    "jvm": 75,
                    "spring": 80,
                    "database": 76,
                    "engineering": 84
                  },
                  "strengths": ["clear fundamentals"],
                  "weaknesses": ["concurrency depth"],
                  "improvementSuggestions": ["practice thread-safety design"]
                }
                """.formatted(overallScore);
    }
}
