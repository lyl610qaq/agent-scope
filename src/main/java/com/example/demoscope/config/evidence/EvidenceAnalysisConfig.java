package com.example.demoscope.config.evidence;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPromptBuilder;
import com.example.demoscope.biz.evidence.EvidenceAnalysisResponseValidator;
import com.example.demoscope.biz.evidence.EvidenceNormalizer;
import com.example.demoscope.biz.evidence.EvidencePromptRenderer;
import com.example.demoscope.biz.evidence.EvidenceResultAssembler;
import com.example.demoscope.biz.evidence.RuleBasedEvidenceFilter;
import com.example.demoscope.common.jdbc.JdbcEvidenceAnalysisRecorder;
import com.example.demoscope.common.jdbc.JdbcEvidenceAnalysisSchemaInitializer;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecord;
import com.example.demoscope.domain.evidence.EvidenceAnalysisRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EvidenceAnalysisProperties.class)
public class EvidenceAnalysisConfig {

    @Bean
    EvidenceNormalizer evidenceNormalizer() {
        return new EvidenceNormalizer(UUID::randomUUID);
    }

    @Bean
    RuleBasedEvidenceFilter ruleBasedEvidenceFilter() {
        return new RuleBasedEvidenceFilter();
    }

    @Bean
    EvidenceAnalysisPromptBuilder evidenceAnalysisPromptBuilder(
            ObjectMapper objectMapper,
            EvidenceAnalysisProperties properties) {
        return new EvidenceAnalysisPromptBuilder(
                objectMapper,
                properties.getMaxItemCharacters());
    }

    @Bean
    EvidenceAnalysisResponseValidator evidenceAnalysisResponseValidator(
            ObjectMapper objectMapper,
            EvidenceAnalysisProperties properties) {
        return new EvidenceAnalysisResponseValidator(
                objectMapper,
                properties.getMinRelevanceScore(),
                properties.getMaxSelectedItems());
    }

    @Bean
    EvidenceResultAssembler evidenceResultAssembler(
            EvidenceAnalysisProperties properties) {
        return new EvidenceResultAssembler(
                properties.getMaxSelectedItems());
    }

    @Bean
    EvidencePromptRenderer evidencePromptRenderer() {
        return new EvidencePromptRenderer();
    }

    @Bean
    @ConditionalOnProperty(
            name = "agentscope.evidence-analysis.enabled",
            havingValue = "true",
            matchIfMissing = true)
    JdbcEvidenceAnalysisSchemaInitializer evidenceAnalysisSchemaInitializer(
            JdbcOperations jdbc) {
        JdbcEvidenceAnalysisSchemaInitializer initializer =
                new JdbcEvidenceAnalysisSchemaInitializer(jdbc);
        initializer.initializeSchema();
        return initializer;
    }

    @Bean
    @ConditionalOnProperty(
            name = "agentscope.evidence-analysis.enabled",
            havingValue = "true",
            matchIfMissing = true)
    JdbcEvidenceAnalysisRecorder jdbcEvidenceAnalysisRecorder(
            JdbcOperations jdbc,
            TransactionOperations transactions,
            ObjectMapper objectMapper,
            JdbcEvidenceAnalysisSchemaInitializer schemaInitializer) {
        return new JdbcEvidenceAnalysisRecorder(
                jdbc,
                transactions,
                objectMapper);
    }

    @Bean
    @ConditionalOnProperty(
            name = "agentscope.evidence-analysis.enabled",
            havingValue = "false")
    EvidenceAnalysisRecorder disabledEvidenceAnalysisRecorder() {
        return new DisabledEvidenceAnalysisRecorder();
    }

    @Bean
    EvidenceAnalysisPipeline evidenceAnalysisPipeline(
            EvidenceAnalysisModel model,
            EvidenceAnalysisRecorder recorder,
            EvidenceNormalizer normalizer,
            RuleBasedEvidenceFilter filter,
            EvidenceAnalysisPromptBuilder promptBuilder,
            EvidenceAnalysisResponseValidator validator,
            EvidenceResultAssembler assembler,
            EvidenceAnalysisProperties properties,
            Clock clock) {
        return new EvidenceAnalysisPipeline(
                model,
                recorder,
                normalizer,
                filter,
                promptBuilder,
                validator,
                assembler,
                properties.toSettings(),
                clock,
                UUID::randomUUID);
    }

    static final class DisabledEvidenceAnalysisRecorder
            implements EvidenceAnalysisRecorder {

        @Override
        public void record(EvidenceAnalysisRecord record) {
        }
    }
}
