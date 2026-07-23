package com.example.demoscope.common.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

class JdbcComponentKnowledgeConfigRepositoryTest {

    @Test
    void readsEnabledConfigsInDeterministicOrderAndParsesJsonArrays() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet("spring-websocket", "[\"spring ws\"]");
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<ComponentKnowledgeConfig>>any()))
                .thenAnswer(invocation -> {
            RowMapper<ComponentKnowledgeConfig> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(resultSet, 0));
        });
        JdbcComponentKnowledgeConfigRepository repository =
                new JdbcComponentKnowledgeConfigRepository(jdbc, new ObjectMapper());
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        List<ComponentKnowledgeConfig> result = repository.findAllEnabled();

        verify(jdbc).query(
                sqlCaptor.capture(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<ComponentKnowledgeConfig>>any());
        assertThat(normalizeSql(sqlCaptor.getValue()))
                .contains("where enabled = true")
                .contains("order by priority desc, component_code asc");
        assertThat(result).containsExactly(new ComponentKnowledgeConfig(
                "spring-websocket",
                "Spring WebSocket",
                List.of("spring ws"),
                List.of("docs.spring.io"),
                List.of("https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                List.of("spring-websocket"),
                List.of("websocket", "stomp"),
                100,
                true));
    }

    @Test
    void reportsComponentCodeWhenJsonArrayCannotBeParsed() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet("broken-component", "{\"not\":\"an-array\"}");
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<ComponentKnowledgeConfig>>any()))
                .thenAnswer(invocation -> {
            RowMapper<ComponentKnowledgeConfig> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(resultSet, 0));
        });
        JdbcComponentKnowledgeConfigRepository repository =
                new JdbcComponentKnowledgeConfigRepository(jdbc, new ObjectMapper());

        assertThatThrownBy(repository::findAllEnabled)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("broken-component")
                .hasMessageContaining("aliases_json");
    }

    @Test
    void reportsComponentAndColumnWhenJsonArrayContainsBlankElement() throws Exception {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ResultSet resultSet = resultSet("blank-alias", "[\"\"]");
        when(jdbc.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<ComponentKnowledgeConfig>>any()))
                .thenAnswer(invocation -> {
            RowMapper<ComponentKnowledgeConfig> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(resultSet, 0));
        });
        JdbcComponentKnowledgeConfigRepository repository =
                new JdbcComponentKnowledgeConfigRepository(jdbc, new ObjectMapper());

        assertThatThrownBy(repository::findAllEnabled)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("blank-alias")
                .hasMessageContaining("aliases_json");
    }

    @Test
    void rejectsNullDependencies() {
        JdbcOperations jdbc = mock(JdbcOperations.class);
        ObjectMapper objectMapper = new ObjectMapper();

        assertThatThrownBy(() -> new JdbcComponentKnowledgeConfigRepository(null, objectMapper))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new JdbcComponentKnowledgeConfigRepository(jdbc, null))
                .isInstanceOf(NullPointerException.class);
    }

    private ResultSet resultSet(String componentCode, String aliasesJson) throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("component_code")).thenReturn(componentCode);
        when(resultSet.getString("component_name")).thenReturn("Spring WebSocket");
        when(resultSet.getString("aliases_json")).thenReturn(aliasesJson);
        when(resultSet.getString("official_domains_json"))
                .thenReturn("[\"docs.spring.io\"]");
        when(resultSet.getString("official_entry_urls_json"))
                .thenReturn("[\"https://docs.spring.io/spring-framework/reference/web/websocket.html\"]");
        when(resultSet.getString("stackoverflow_tags_json"))
                .thenReturn("[\"spring-websocket\"]");
        when(resultSet.getString("backend_keywords_json"))
                .thenReturn("[\"websocket\",\"stomp\"]");
        when(resultSet.getInt("priority")).thenReturn(100);
        when(resultSet.getBoolean("enabled")).thenReturn(true);
        return resultSet;
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim().toLowerCase();
    }
}
