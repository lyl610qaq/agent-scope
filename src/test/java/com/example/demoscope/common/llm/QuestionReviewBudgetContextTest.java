package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.demoscope.biz.tool.*;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.common.tool.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.evidence.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class QuestionReviewBudgetContextTest {
    @Test void newerRejectionWithdrawsPreviouslySelectedEvidence() {
        var initial = evidence("old selected source");
        var item = initial.selectedEvidence().get(0);
        var withdrawn = new EvidenceAnalysisResult(UUID.randomUUID(), EvidenceAnalysisStatus.SUCCESS, "", List.of(),
                List.of(), List.of(), List.of(new EvidenceDecision(item, 0.1, false, "obsolete")), "test", 0, null, null);
        var result = QuestionReviewBudgetContext.call(new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime), () -> {
            QuestionReviewBudgetContext.recordEvidence(withdrawn);
            return QuestionReviewBudgetContext.augment(initial);
        });
        assertThat(result.selectedEvidence()).isEmpty();
    }
    @Test void cancellationByStartedEventPreventsTheActualToolCall() {
        var budget = new QuestionReviewBudget(Duration.ofSeconds(5), () -> 0L);
        var model = mock(OpenAiChatCompletionClient.class);
        when(model.complete(any(), any())).thenReturn(new OpenAiChatCompletion("id", null,
                List.of(new OpenAiToolCall("call", "query_database", "{}"))));
        var registry = mock(FunctionToolRegistry.class); when(registry.definitions()).thenReturn(List.of());
        var tool = mock(FunctionTool.class); when(tool.name()).thenReturn("query_database");
        when(tool.execute(any(), any())).thenReturn(ToolCallResult.success("query_database", Map.of(), 0));
        when(registry.findRequired("query_database")).thenReturn(tool);
        var pipeline = mock(EvidenceAnalysisPipeline.class);
        when(pipeline.analyze(any())).thenReturn(evidence("source"));
        var mapper = mock(ToolEvidenceBatchMapper.class); when(mapper.map(any())).thenReturn(List.of());
        var assembler = mock(ToolEvidenceResultAssembler.class);
        when(assembler.assemble(any(), any())).thenReturn(List.of(ToolCallResult.success("query_database", Map.of(), 0)));
        var service = new ToolCallingModelService(model, registry, mock(ToolCallRecorder.class),
                new ToolCallingPromptPolicy(), s -> Optional.empty(), new ObjectMapper(), Clock.systemUTC(), 1,
                pipeline, mapper, assembler);
        var sink = new ToolCallEventSink() {
            public void started(String name, String message) { budget.cancel(); }
            public void finished(String name, ToolCallStatus status, int count) {}
        };
        assertThatThrownBy(() -> QuestionReviewBudgetContext.call(budget, () -> service.generate("s", "u",
                new ToolCallContext("u", null, "INTERVIEW", "i", sink)))).isInstanceOf(QuestionReviewFailure.class);
        verify(tool, never()).execute(any(), any());
    }
    @Test void cancelledStreamingCannotForwardLateDeltas() {
        var budget = new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime);
        var model = mock(OpenAiChatCompletionClient.class);
        when(model.completeStream(any(), any(), any())).thenAnswer(inv -> {
            budget.cancel();
            inv.<java.util.function.Consumer<String>>getArgument(2).accept("late delta");
            return new OpenAiChatCompletion("id", "late delta", List.of());
        });
        var registry = mock(FunctionToolRegistry.class); when(registry.definitions()).thenReturn(List.of());
        var service = new ToolCallingModelService(model, registry, mock(ToolCallRecorder.class),
                new ToolCallingPromptPolicy(), s -> Optional.empty(), new ObjectMapper(), Clock.systemUTC(), 1,
                mock(EvidenceAnalysisPipeline.class), mock(ToolEvidenceBatchMapper.class), mock(ToolEvidenceResultAssembler.class));
        var sent = new ArrayList<String>();
        assertThatThrownBy(() -> QuestionReviewBudgetContext.call(budget, () -> service.generateStream("s", "u",
                ToolCallContext.unknown(), sent::add))).isInstanceOf(QuestionReviewFailure.class);
        assertThat(sent).isEmpty();
    }
    @Test void toolEvidenceIsPreservedAcrossNestedCallsButNotAcrossRequests() {
        var budget = new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime);
        var initial = evidence("initial"); var tool = evidence("tool");
        var merged = QuestionReviewBudgetContext.call(budget, () -> {
            QuestionReviewBudgetContext.recordEvidence(tool);
            return QuestionReviewBudgetContext.call(budget, () -> QuestionReviewBudgetContext.augment(initial));
        });
        assertThat(merged.selectedEvidence()).hasSize(2);
        assertThat(QuestionReviewBudgetContext.call(new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime),
                () -> QuestionReviewBudgetContext.augment(initial)).selectedEvidence()).hasSize(1);
    }
    @Test void lateModelResultCannotStartATool() {
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(1), nanos::get);
        var model = mock(OpenAiChatCompletionClient.class);
        when(model.complete(any(), any())).thenAnswer(inv -> {
            nanos.set(1_000_000_000);
            return new OpenAiChatCompletion("late", null, List.of(new OpenAiToolCall("id", "query_database", "{}")));
        });
        var registry = mock(FunctionToolRegistry.class); when(registry.definitions()).thenReturn(List.of());
        var service = new ToolCallingModelService(model, registry, mock(ToolCallRecorder.class),
                new ToolCallingPromptPolicy(), input -> Optional.empty(), new ObjectMapper(), Clock.systemUTC(),
                3, mock(EvidenceAnalysisPipeline.class), mock(ToolEvidenceBatchMapper.class), mock(ToolEvidenceResultAssembler.class));
        assertThatThrownBy(() -> QuestionReviewBudgetContext.call(budget,
                () -> service.generate("s", "u", ToolCallContext.unknown()))).isInstanceOf(QuestionReviewFailure.class);
        verify(registry, never()).findRequired(anyString());
    }
    @Test void draftMayUseFoundationKnowledgeButStillHasAnIndependentFinalReview() {
        var model = mock(OpenAiChatCompletionClient.class);
        when(model.complete(any(), any())).thenReturn(new OpenAiChatCompletion("id", "draft", List.of()));
        var registry = mock(FunctionToolRegistry.class); when(registry.definitions()).thenReturn(List.of(
                new FunctionToolDefinition("search_component_evidence", "search",
                        Map.of("type", "object", "properties", Map.of()))));
        EvidenceRequirementPolicy required = input -> { throw new AssertionError("draft classified later"); };
        var service = new ToolCallingModelService(model, registry, mock(ToolCallRecorder.class),
                new ToolCallingPromptPolicy(), required, new ObjectMapper(), Clock.systemUTC(), 3,
                mock(EvidenceAnalysisPipeline.class), mock(ToolEvidenceBatchMapper.class), mock(ToolEvidenceResultAssembler.class));
        var result = QuestionReviewBudgetContext.call(new QuestionReviewBudget(Duration.ofSeconds(5), System::nanoTime),
                () -> QuestionReviewBudgetContext.draft(() -> service.generate("s", "u", ToolCallContext.unknown())));
        assertThat(result).isEqualTo("draft");
        @SuppressWarnings("unchecked") var messages = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(model).complete(messages.capture(), any());
        assertThat(((OpenAiChatMessage) messages.getValue().get(0)).content()).contains("unapproved draft");
    }
    private static EvidenceAnalysisResult evidence(String content) {
        var item = new EvidenceItem(UUID.randomUUID(), EvidenceSourceType.RAG, "source", "source", content,
                Map.of(), "a".repeat(64), 1, 1.0);
        return new EvidenceAnalysisResult(UUID.randomUUID(), EvidenceAnalysisStatus.SUCCESS, "", List.of(), List.of(),
                List.of(), List.of(new EvidenceDecision(item, 1.0, true, "selected")), "test", 0, null, null);
    }
}
