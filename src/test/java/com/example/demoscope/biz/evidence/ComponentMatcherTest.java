package com.example.demoscope.biz.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComponentMatcherTest {

    @Test
    void matchesSpringWebSocketByAliasInsteadOfGenericSpringAlias() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "spring-websocket",
                        "Spring WebSocket",
                        List.of("spring ws", "websocket spring"),
                        List.of("websocket", "stomp"),
                        100,
                        true),
                config(
                        "spring-framework",
                        "Spring Framework",
                        List.of("spring"),
                        List.of("spring"),
                        90,
                        true)));

        assertThat(matcher.match(
                        "Spring WS \u8ba4\u8bc1\u600e\u4e48\u505a",
                        null,
                        List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("spring-websocket");
    }

    @Test
    void keepsIndependentlyMentionedComponentsRegardlessOfTermLength() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "redis",
                        "Redis",
                        List.of(),
                        List.of("redis"),
                        100,
                        true),
                config(
                        "postgresql",
                        "PostgreSQL",
                        List.of("postgres"),
                        List.of("postgresql"),
                        90,
                        true)));

        assertThat(matcher.match(
                        "Redis and PostgreSQL",
                        null,
                        List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("redis", "postgresql");
    }

    @Test
    void keepsBaseComponentWhenItIsAlsoMentionedOutsideLongerComponentSpan() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "mybatis-plus",
                        "MyBatis-Plus",
                        List.of("mybatis plus"),
                        List.of("mybatis plus"),
                        95,
                        true),
                config(
                        "mybatis",
                        "MyBatis",
                        List.of(),
                        List.of("mybatis"),
                        90,
                        true)));

        assertThat(matcher.match(
                        "MyBatis Plus and MyBatis",
                        null,
                        List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("mybatis-plus", "mybatis");
    }

    @Test
    void matchesConfiguredShortAliasesWithTokenBoundaries() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "mybatis-plus",
                        "MyBatis-Plus",
                        List.of("mp"),
                        List.of("mybatis plus"),
                        95,
                        true),
                config(
                        "ruoyi",
                        "RuoYi",
                        List.of("\u82e5\u4f9d"),
                        List.of("ruoyi"),
                        100,
                        true)));

        assertThat(matcher.match("MP \u5206\u9875", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("mybatis-plus");
        assertThat(matcher.match("\u82e5\u4f9d \u767b\u5f55", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("ruoyi");
    }

    @Test
    void matchesAsciiAliasBeforeAdjacentCjkText() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "mybatis-plus",
                        "MyBatis-Plus",
                        List.of("mp"),
                        List.of("mybatis plus"),
                        95,
                        true)));

        assertThat(matcher.match("MP\u5206\u9875", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("mybatis-plus");
    }

    @Test
    void matchesCjkAliasBeforeAdjacentCjkText() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "ruoyi",
                        "RuoYi",
                        List.of("\u82e5\u4f9d"),
                        List.of("ruoyi"),
                        100,
                        true)));

        assertThat(matcher.match("\u82e5\u4f9d\u767b\u5f55", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("ruoyi");
    }

    @Test
    void matchesAsciiComponentBeforeAdjacentCjkText() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "redis",
                        "Redis",
                        List.of(),
                        List.of("redis"),
                        100,
                        true)));

        assertThat(matcher.match("Redis\u7f13\u5b58", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("redis");
    }

    @Test
    void doesNotMatchAsciiTermInsideLongerAsciiIdentifier() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "redis",
                        "Redis",
                        List.of(),
                        List.of("redis"),
                        100,
                        true),
                config(
                        "redisson",
                        "Redisson",
                        List.of(),
                        List.of("redisson"),
                        110,
                        true)));

        assertThat(matcher.match("redisson", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("redisson");
    }

    @Test
    void returnsAllBestMatchesInPriorityThenComponentCodeOrder() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "spring-framework",
                        "Spring Framework",
                        List.of("spring"),
                        List.of("framework"),
                        90,
                        true),
                config(
                        "spring-boot",
                        "Spring Boot",
                        List.of("spring"),
                        List.of("boot"),
                        100,
                        true)));

        assertThat(matcher.match("spring \u914d\u7f6e", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("spring-boot", "spring-framework");
    }

    @Test
    void componentHintOutranksQuestionAndKeywordMatches() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "postgresql",
                        "PostgreSQL",
                        List.of("postgres"),
                        List.of("postgresql"),
                        80,
                        true),
                config(
                        "redis",
                        "Redis",
                        List.of(),
                        List.of("redis"),
                        100,
                        true)));

        assertThat(matcher.match(
                        "Redis \u7f13\u5b58\u600e\u4e48\u914d\u7f6e",
                        "postgres",
                        List.of("redis")))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("postgresql");
    }

    @Test
    void usesTokenBoundariesAndIgnoresDisabledConfigs() {
        ComponentMatcher matcher = new ComponentMatcher(List.of(
                config(
                        "redis",
                        "Redis",
                        List.of(),
                        List.of("redis"),
                        100,
                        true),
                config(
                        "redisson",
                        "Redisson",
                        List.of(),
                        List.of("redisson"),
                        110,
                        false)));

        assertThat(matcher.match(
                        "redisson \u5206\u5e03\u5f0f\u9501",
                        null,
                        List.of()))
                .isEmpty();
    }

    @Test
    void defensivelyCopiesConfigurationList() {
        List<ComponentKnowledgeConfig> configurations = new ArrayList<>();
        configurations.add(config(
                "redis",
                "Redis",
                List.of(),
                List.of("redis"),
                100,
                true));
        ComponentMatcher matcher = new ComponentMatcher(configurations);

        configurations.clear();

        assertThat(matcher.match("redis \u7f13\u5b58", null, List.of()))
                .extracting(ComponentKnowledgeConfig::componentCode)
                .containsExactly("redis");
    }

    @Test
    void componentConfigDefensivelyCopiesListsAndValidatesRequiredValues() {
        List<String> aliases = new ArrayList<>(List.of("spring ws"));
        List<String> domains = new ArrayList<>(List.of("docs.spring.io"));
        List<String> keywords = new ArrayList<>(List.of("websocket"));
        ComponentKnowledgeConfig config = new ComponentKnowledgeConfig(
                "spring-websocket",
                "Spring WebSocket",
                aliases,
                domains,
                List.of("https://docs.spring.io/spring-framework/reference/web/websocket.html"),
                List.of("spring-websocket"),
                keywords,
                100,
                true);

        aliases.clear();
        domains.clear();
        keywords.clear();

        assertThat(config.aliases()).containsExactly("spring ws");
        assertThat(config.officialDomains()).containsExactly("docs.spring.io");
        assertThat(config.backendKeywords()).containsExactly("websocket");
        assertThatThrownBy(() -> config.aliases().add("mutate"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> config(
                        " ",
                        "Spring",
                        List.of(),
                        List.of("spring"),
                        1,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config(
                        "spring",
                        " ",
                        List.of(),
                        List.of("spring"),
                        1,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config(
                        "spring",
                        "Spring",
                        List.of(),
                        List.of(),
                        1,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ComponentKnowledgeConfig(
                        "spring",
                        "Spring",
                        List.of(" "),
                        List.of("spring.io"),
                        List.of("https://spring.io"),
                        List.of("spring"),
                        List.of("spring"),
                        1,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void componentConfigTrimsScalarAndListValues() {
        ComponentKnowledgeConfig config = new ComponentKnowledgeConfig(
                " spring-websocket ",
                " Spring WebSocket ",
                List.of(" spring ws "),
                List.of(" docs.spring.io "),
                List.of(" https://docs.spring.io/websocket "),
                List.of(" spring-websocket "),
                List.of(" websocket "),
                100,
                true);

        assertThat(config.componentCode()).isEqualTo("spring-websocket");
        assertThat(config.componentName()).isEqualTo("Spring WebSocket");
        assertThat(config.aliases()).containsExactly("spring ws");
        assertThat(config.officialDomains()).containsExactly("docs.spring.io");
        assertThat(config.officialEntryUrls())
                .containsExactly("https://docs.spring.io/websocket");
        assertThat(config.stackOverflowTags()).containsExactly("spring-websocket");
        assertThat(config.backendKeywords()).containsExactly("websocket");
        assertThatThrownBy(() -> new ComponentKnowledgeConfig(
                        "spring-websocket",
                        "Spring WebSocket",
                        List.of("\t"),
                        List.of("docs.spring.io"),
                        List.of("https://docs.spring.io/websocket"),
                        List.of("spring-websocket"),
                        List.of("websocket"),
                        100,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ComponentKnowledgeConfig config(
            String componentCode,
            String componentName,
            List<String> aliases,
            List<String> backendKeywords,
            int priority,
            boolean enabled) {
        return new ComponentKnowledgeConfig(
                componentCode,
                componentName,
                aliases,
                enabled ? List.of("docs.example.com") : List.of(),
                enabled ? List.of("https://docs.example.com/" + componentCode) : List.of(),
                List.of(componentCode),
                backendKeywords,
                priority,
                enabled);
    }
}
