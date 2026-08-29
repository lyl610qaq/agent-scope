package com.example.demoscope.config.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.domain.evidence.EvidenceAnalysisSettings;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class EvidenceAnalysisPropertiesTest {

    @Test
    void exposesConfirmedDefaultsAndMapsCoreSettings() {
        EvidenceAnalysisProperties properties =
                new EvidenceAnalysisProperties();

        assertThat(properties.isEnabled()).isTrue();
        assertThat(properties.getOllama().getBaseUrl())
                .isEqualTo("http://127.0.0.1:11434");
        assertThat(properties.getOllama().getModel())
                .isEqualTo("qwen3:8b");
        assertThat(properties.getOllama().getTimeout())
                .isEqualTo(Duration.ofSeconds(15));
        assertThat(properties.isWebsocketEventsEnabled()).isTrue();
        assertThat(properties.toSettings()).isEqualTo(
                new EvidenceAnalysisSettings(true, 20, 3000, 8, 0.55));
    }

    @Test
    void mapsOverridesToCoreSettings() {
        EvidenceAnalysisProperties properties =
                new EvidenceAnalysisProperties();
        properties.setEnabled(false);
        properties.setMaxInputItems(12);
        properties.setMaxItemCharacters(900);
        properties.setMaxSelectedItems(5);
        properties.setMinRelevanceScore(0.7);
        properties.setWebsocketEventsEnabled(false);

        assertThat(properties.toSettings()).isEqualTo(
                new EvidenceAnalysisSettings(false, 12, 900, 5, 0.7));
        assertThat(properties.isWebsocketEventsEnabled()).isFalse();
    }

    @Test
    void rejectsSelectedLimitAboveInputLimit() {
        EvidenceAnalysisProperties properties =
                new EvidenceAnalysisProperties();
        properties.setMaxInputItems(3);
        properties.setMaxSelectedItems(4);

        assertThatThrownBy(properties::toSettings)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-selected-items");
    }

    @Test
    void rejectsInvalidScalarAndOllamaValuesBeforeUse() {
        EvidenceAnalysisProperties properties =
                new EvidenceAnalysisProperties();
        properties.setMaxInputItems(0);
        assertThatThrownBy(properties::getMaxInputItems)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-input-items");

        properties = new EvidenceAnalysisProperties();
        properties.setMinRelevanceScore(Double.NaN);
        assertThatThrownBy(properties::getMinRelevanceScore)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min-relevance-score");

        EvidenceAnalysisProperties.Ollama ollama =
                new EvidenceAnalysisProperties.Ollama();
        ollama.setModel(" ");
        assertThatThrownBy(ollama::getModel)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("model");

        ollama = new EvidenceAnalysisProperties.Ollama();
        ollama.setTimeout(Duration.ZERO);
        assertThatThrownBy(ollama::getTimeout)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
    }
}
