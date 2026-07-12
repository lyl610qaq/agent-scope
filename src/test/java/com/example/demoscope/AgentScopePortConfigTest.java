package com.example.demoscope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class AgentScopePortConfigTest {

    @Test
    void defaultsToPort8081AndAllowsServerPortOverride() throws IOException {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application.properties")) {
            properties.load(input);
        }

        assertThat(properties.getProperty("server.port")).isEqualTo("${SERVER_PORT:8081}");
    }
}
