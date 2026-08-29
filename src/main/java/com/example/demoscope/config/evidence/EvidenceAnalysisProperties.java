package com.example.demoscope.config.evidence;

import com.example.demoscope.domain.evidence.EvidenceAnalysisSettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.evidence-analysis")
public class EvidenceAnalysisProperties {

    private boolean enabled = true;
    private Ollama ollama = new Ollama();
    private int maxInputItems = 20;
    private int maxItemCharacters = 3000;
    private int maxSelectedItems = 8;
    private double minRelevanceScore = 0.55;
    private boolean websocketEventsEnabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Ollama getOllama() {
        if (ollama == null) {
            throw new IllegalArgumentException("ollama must not be null");
        }
        return ollama;
    }

    public void setOllama(Ollama ollama) {
        this.ollama = ollama;
    }

    public int getMaxInputItems() {
        return requirePositive(maxInputItems, "max-input-items");
    }

    public void setMaxInputItems(int maxInputItems) {
        this.maxInputItems = maxInputItems;
    }

    public int getMaxItemCharacters() {
        return requirePositive(
                maxItemCharacters,
                "max-item-characters");
    }

    public void setMaxItemCharacters(int maxItemCharacters) {
        this.maxItemCharacters = maxItemCharacters;
    }

    public int getMaxSelectedItems() {
        return requirePositive(maxSelectedItems, "max-selected-items");
    }

    public void setMaxSelectedItems(int maxSelectedItems) {
        this.maxSelectedItems = maxSelectedItems;
    }

    public double getMinRelevanceScore() {
        if (!Double.isFinite(minRelevanceScore)
                || minRelevanceScore < 0.0
                || minRelevanceScore > 1.0) {
            throw new IllegalArgumentException(
                    "min-relevance-score must be between 0 and 1");
        }
        return minRelevanceScore;
    }

    public void setMinRelevanceScore(double minRelevanceScore) {
        this.minRelevanceScore = minRelevanceScore;
    }

    public boolean isWebsocketEventsEnabled() {
        return websocketEventsEnabled;
    }

    public void setWebsocketEventsEnabled(boolean websocketEventsEnabled) {
        this.websocketEventsEnabled = websocketEventsEnabled;
    }

    public EvidenceAnalysisSettings toSettings() {
        int inputLimit = getMaxInputItems();
        int selectedLimit = getMaxSelectedItems();
        if (selectedLimit > inputLimit) {
            throw new IllegalArgumentException(
                    "max-selected-items must not exceed max-input-items");
        }
        return new EvidenceAnalysisSettings(
                isEnabled(),
                inputLimit,
                getMaxItemCharacters(),
                selectedLimit,
                getMinRelevanceScore());
    }

    private static int requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    public static class Ollama {

        private String baseUrl = "http://127.0.0.1:11434";
        private String model = "qwen3:8b";
        private Duration timeout = Duration.ofSeconds(15);

        public String getBaseUrl() {
            return requireText(baseUrl, "ollama.base-url");
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return requireText(model, "ollama.model");
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Duration getTimeout() {
            if (timeout == null
                    || timeout.isZero()
                    || timeout.isNegative()) {
                throw new IllegalArgumentException(
                        "ollama.timeout must be positive");
            }
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        private static String requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(
                        name + " must not be blank");
            }
            return value.strip();
        }
    }
}
