package com.example.demoscope.config.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.common.llm.TokenUsageRecorder;
import com.example.demoscope.common.ollama.OllamaEvidenceAnalysisModel;
import com.example.demoscope.domain.evidence.EvidenceAnalysisModel;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class OllamaEvidenceAnalysisConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            Dependencies.class,
                            OllamaEvidenceAnalysisConfig.class);

    @Test
    void createsOneModelWithoutConnectingAtStartupAndBindsOverrides() {
        contextRunner.withPropertyValues(
                        "agentscope.evidence-analysis.enabled=true",
                        "agentscope.evidence-analysis.ollama.base-url=http://127.0.0.1:1",
                        "agentscope.evidence-analysis.ollama.model=local-test",
                        "agentscope.evidence-analysis.ollama.timeout=250ms",
                        "agentscope.evidence-analysis.max-input-items=9",
                        "agentscope.evidence-analysis.max-item-characters=800",
                        "agentscope.evidence-analysis.max-selected-items=4",
                        "agentscope.evidence-analysis.min-relevance-score=0.6",
                        "agentscope.evidence-analysis.websocket-events-enabled=false")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EvidenceAnalysisModel.class);
                    assertThat(context.getBean(EvidenceAnalysisModel.class))
                            .isInstanceOf(OllamaEvidenceAnalysisModel.class);
                    EvidenceAnalysisProperties properties = context.getBean(
                            EvidenceAnalysisProperties.class);
                    assertThat(properties.getOllama().getModel())
                            .isEqualTo("local-test");
                    assertThat(properties.toSettings().maxInputItems())
                            .isEqualTo(9);
                    assertThat(properties.isWebsocketEventsEnabled())
                            .isFalse();
                });
    }

    @Test
    void backsOffWhenAnEvidenceModelAlreadyExists() {
        EvidenceAnalysisModel custom = request -> null;

        contextRunner
                .withBean(EvidenceAnalysisModel.class, () -> custom)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EvidenceAnalysisModel.class);
                    assertThat(context.getBean(EvidenceAnalysisModel.class))
                            .isSameAs(custom);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class Dependencies {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        TokenUsageRecorder tokenUsageRecorder() {
            return record -> {
            };
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
