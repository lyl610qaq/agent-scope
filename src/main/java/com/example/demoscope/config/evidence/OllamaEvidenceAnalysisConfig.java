package com.example.demoscope.config.evidence;

import com.example.demoscope.common.llm.TokenUsageRecorder;
import com.example.demoscope.common.ollama.OllamaEvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EvidenceAnalysisProperties.class)
public class OllamaEvidenceAnalysisConfig {

    @Bean
    @ConditionalOnMissingBean(EvidenceAnalysisModel.class)
    EvidenceAnalysisModel evidenceAnalysisModel(
            EvidenceAnalysisProperties properties,
            ObjectMapper objectMapper,
            TokenUsageRecorder tokenUsageRecorder,
            Clock clock) {
        EvidenceAnalysisProperties.Ollama ollama = properties.getOllama();
        return new OllamaEvidenceAnalysisModel(
                ollama.getBaseUrl(),
                ollama.getModel(),
                ollama.getTimeout(),
                objectMapper,
                tokenUsageRecorder,
                clock);
    }
}
