package com.example.demoscope.config.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class QuestionReviewPropertiesTest {
    @Test
    void exposesBoundedDefaultsWithoutRegisteringProductionBeans() {
        var properties = new QuestionReviewProperties();
        properties.validate();
        assertThat(properties.getMaxAttempts()).isEqualTo(3);
        assertThat(properties.getTotalTimeout()).isEqualTo(Duration.ofSeconds(120));
        assertThat(properties.getMinLength()).isEqualTo(8);
        assertThat(properties.getMaxLength()).isEqualTo(2000);
        assertThat(properties.getSemanticTopK()).isEqualTo(5);
        assertThat(properties.getAllowedDomains()).contains("JAVA", "CONCURRENCY", "JVM",
                "SPRING", "DATABASE", "CACHE", "MESSAGING", "NETWORK", "SYSTEM_DESIGN", "TROUBLESHOOTING");
        assertThat(properties.getAllowedTags()).contains("JAVA", "JVM");
        assertThat(properties.getBlockedPatterns()).isNotEmpty();
        assertThat(properties.getTechnicalExamples()).isEmpty();
        assertThat(properties.getNonTechnicalExamples()).isEmpty();
    }

    @Test
    void bindsDeploymentOverridesIncludingLists() {
        String prefix = "agentscope.interview.question-review.";
        var source = new MapConfigurationPropertySource(Map.of(
                prefix + "max-attempts", "2", prefix + "total-timeout", "45s",
                prefix + "min-length", "5", prefix + "max-length", "300",
                prefix + "semantic-top-k", "2", prefix + "allowed-domains[0]", "DATABASE",
                prefix + "allowed-tags[0]", "SQL", prefix + "rule-version", "sql-v2",
                prefix + "technical-examples[0]", "Explain a SQL execution plan"));
        var properties = new Binder(source).bind("agentscope.interview.question-review",
                Bindable.of(QuestionReviewProperties.class)).get();
        properties.validate();
        assertThat(properties.getTotalTimeout()).isEqualTo(Duration.ofSeconds(45));
        assertThat(properties.getMaxAttempts()).isEqualTo(2);
        assertThat(properties.getMaxLength()).isEqualTo(300);
        assertThat(properties.getSemanticTopK()).isEqualTo(2);
        assertThat(properties.getAllowedDomains()).containsExactly("DATABASE");
        assertThat(properties.getAllowedTags()).containsExactly("SQL");
        assertThat(properties.getRuleVersion()).isEqualTo("sql-v2");
        assertThat(properties.getTechnicalExamples()).containsExactly("Explain a SQL execution plan");
    }

    @Test
    void rejectsInvalidLimitsAndMissingRequiredPolicy() {
        List<Consumer<QuestionReviewProperties>> invalid = List.of(
                p -> p.setMaxAttempts(0), p -> p.setMaxAttempts(101),
                p -> p.setTotalTimeout(Duration.ZERO), p -> p.setTotalTimeout(null),
                p -> p.setTotalTimeout(Duration.ofSeconds(-1)),
                p -> p.setTotalTimeout(Duration.ofDays(1)),
                p -> p.setMinLength(0), p -> p.setMaxLength(7), p -> p.setMaxLength(100_001),
                p -> p.setSemanticTopK(0), p -> p.setSemanticTopK(101),
                p -> p.setRuleVersion(" "), p -> p.setAllowedDomains(List.of()),
                p -> p.setAllowedTags(List.of(" ")), p -> p.setAllowedDomains(null),
                p -> p.setBlockedPatterns(null), p -> p.setTechnicalExamples(null));
        for (var mutation : invalid) {
            var properties = new QuestionReviewProperties();
            mutation.accept(properties);
            assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsInvalidOrUnsafeRegularExpressionsBeforeUse() {
        for (String pattern : List.of("[", "(a+)+$", "(a|aa){2,100}", "a*",
                "(?=answer)", "(a)\\1", "a{1,}", "a{1,10000}", "\\c[(a+)+$")) {
            var properties = new QuestionReviewProperties();
            properties.setBlockedPatterns(List.of(pattern));
            assertThatThrownBy(properties::validate).as(pattern)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void usesNonBacktrackingEngineForCombinationsOfBoundedRepeats() {
        var properties = new QuestionReviewProperties();
        properties.setBlockedPatterns(List.of("^" + "a{0,256}".repeat(16) + "b$"));
        properties.validate();
        var pattern = properties.compiledPatterns().get(0);
        assertThat(pattern.getClass().getName()).isEqualTo("com.google.re2j.Pattern");
        assertThat(pattern.matcher("a".repeat(100) + "!").find()).isFalse();
    }

    @Test
    void boundsExampleInputsAndCopiesMutablePolicyLists() {
        var properties = new QuestionReviewProperties();
        var tags = new ArrayList<>(List.of("JAVA"));
        properties.setAllowedTags(tags);
        tags.add("UNTRUSTED");
        assertThat(properties.getAllowedTags()).containsExactly("JAVA");
        assertThatThrownBy(() -> properties.getAllowedTags().add("NEW"))
                .isInstanceOf(UnsupportedOperationException.class);
        properties.setTechnicalExamples(List.of(" "));
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        properties.setTechnicalExamples(List.of("x".repeat(2001)));
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
    }
}
