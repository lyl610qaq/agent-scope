package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.demoscope.biz.evidence.*;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.biz.interview.InterviewEvidenceMapper;
import com.example.demoscope.biz.tool.ToolEvidenceBatchMapper;
import com.example.demoscope.domain.evidence.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class QuestionReviewEvidenceSupplierTest {
    @Test void officialSupplementFlowsThroughTheExistingMapperAndAnalysisPipeline() {
        var tool = mock(ComponentEvidenceTool.class);
        when(tool.name()).thenReturn("search_component_evidence");
        when(tool.execute(any(), any())).thenReturn(com.example.demoscope.common.tool.ToolCallResult.success(
                "search_component_evidence", Map.of("evidence", List.of(Map.of(
                        "type", "OFFICIAL_DOC", "title", "Java reference", "url", "https://docs.example.org/java",
                        "content", "Java 17 records reference", "score", 1.0))), 1));
        var rag = mock(InterviewEvidenceProvider.class); when(rag.retrieve(anyString())).thenReturn(List.of());
        var pipeline = mock(EvidenceAnalysisPipeline.class);
        var expected = QuestionReviewValidatorTest.evidence(List.of(
                QuestionReviewValidatorTest.item("OFFICIAL_DOC", "Java 17 records reference")));
        when(pipeline.analyze(any())).thenReturn(expected);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var supplier = new QuestionReviewEvidenceSupplier(Optional.of(tool), mock(ComponentKnowledgeConfigRepository.class),
                rag, new InterviewEvidenceMapper(), pipeline, new ToolEvidenceBatchMapper(json), json);
        var request = new com.example.demoscope.domain.interview.QuestionReviewRequest(
                com.example.demoscope.testsupport.interview.QuestionReviewFixtures.snapshot(List.of()),
                com.example.demoscope.domain.interview.InterviewQuestion.Type.MAIN, 1, null);
        var draft = new com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion(
                "Explain Java 17 records", List.of("JAVA"), List.of());
        var budget = new com.example.demoscope.domain.interview.QuestionReviewBudget(java.time.Duration.ofSeconds(5), () -> 0L);
        assertThat(supplier.retrieve(request, draft, budget)).isSameAs(expected);
        var command = org.mockito.ArgumentCaptor.forClass(EvidenceAnalysisCommand.class);
        verify(pipeline).analyze(command.capture());
        assertThat(command.getValue().userId()).isEqualTo("review-user");
        assertThat(command.getValue().rawEvidence()).hasSize(1);
        assertThat(command.getValue().rawEvidence().get(0).metadata()).containsEntry("authorityType", "OFFICIAL_DOC");
        assertThat(command.getValue().rawEvidence().get(0).sourceType()).isEqualTo(EvidenceSourceType.TAVILY);
        var cancelled = new com.example.demoscope.domain.interview.QuestionReviewBudget(java.time.Duration.ofSeconds(5), () -> 0L);
        cancelled.cancel();
        clearInvocations(tool, pipeline, rag);
        assertThatThrownBy(() -> supplier.retrieve(request, draft, cancelled))
                .isInstanceOf(com.example.demoscope.domain.interview.QuestionReviewFailure.class);
        verifyNoInteractions(tool, pipeline, rag);
    }
    @Test void trustsOnlyBackendOfficialEvidenceFromConfiguredHttpsHosts() {
        var repository = mock(ComponentKnowledgeConfigRepository.class);
        when(repository.findAllEnabled()).thenReturn(List.of(new ComponentKnowledgeConfig(
                "java", "Java", List.of("jdk"), List.of("docs.example.org"), List.of(), List.of(),
                List.of("java"), 1, true)));
        var supplier = new QuestionReviewEvidenceSupplier(Optional.empty(), repository,
                mock(InterviewEvidenceProvider.class), new InterviewEvidenceMapper(),
                mock(EvidenceAnalysisPipeline.class), new ToolEvidenceBatchMapper(new com.fasterxml.jackson.databind.ObjectMapper()),
                new com.fasterxml.jackson.databind.ObjectMapper());
        for (String source : List.of("https://docs.example.org/java", "http://docs.example.org/java",
                "https://docs.example.org.evil.test/java", "https://user@docs.example.org/java")) {
            var item = new EvidenceItem(UUID.randomUUID(), EvidenceSourceType.TAVILY, source,
                    "reference", "text", Map.of("authorityType", "OFFICIAL_DOC"), "a".repeat(64), 1, 1.0);
            assertThat(supplier.isAuthoritative(item)).as(source).isEqualTo(source.equals("https://docs.example.org/java"));
        }
        var rag = new EvidenceItem(UUID.randomUUID(), EvidenceSourceType.RAG, "https://docs.example.org/java",
                "reference", "unverified upload", Map.of("authorityType", "OFFICIAL_DOC"), "a".repeat(64), 1, 1.0);
        assertThat(supplier.isAuthoritative(rag)).isFalse();
    }
}
