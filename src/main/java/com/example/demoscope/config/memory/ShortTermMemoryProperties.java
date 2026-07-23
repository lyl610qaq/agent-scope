package com.example.demoscope.config.memory;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.memory.short-term")
public class ShortTermMemoryProperties {

    private int maxTurns = 10;
    private Duration ttl = Duration.ofDays(7);

    public int getMaxTurns() {
        return maxTurns;
    }

    public void setMaxTurns(int maxTurns) {
        if (maxTurns <= 0) {
            throw new IllegalArgumentException("max-turns must be positive");
        }
        this.maxTurns = maxTurns;
    }

    public Duration getTtl() {
        return ttl;
    }

    public void setTtl(Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        this.ttl = ttl;
    }
}
