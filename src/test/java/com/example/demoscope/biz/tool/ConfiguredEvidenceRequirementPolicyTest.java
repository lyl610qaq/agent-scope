package com.example.demoscope.biz.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.example.demoscope.common.tool.ToolCallResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfiguredEvidenceRequirementPolicyTest {

    @Test
    void requiresEvidenceForEveryComponentMatchedFromCurrentConfiguration() {
        ComponentKnowledgeConfigRepository repository = () -> List.of(
                component(
                        "spring-boot",
                        "Spring Boot",
                        List.of("springboot"),
                        List.of("Spring Boot", "spring-boot")),
                component(
                        "mybatis-plus",
                        "MyBatis-Plus",
                        List.of("mybatis plus"),
                        List.of("MyBatis-Plus", "mybatis plus")));
        ConfiguredEvidenceRequirementPolicy policy =
                new ConfiguredEvidenceRequirementPolicy(repository);

        EvidenceRequirement requirement = policy.requirementFor(
                        "Spring Boot 如何集成 MyBatis-Plus？")
                .orElseThrow();

        assertThat(requirement.componentCodes())
                .containsExactly("mybatis-plus", "spring-boot");
    }

    @Test
    void doesNotRequireEvidenceWhenNoConfiguredComponentMatches() {
        ConfiguredEvidenceRequirementPolicy policy =
                new ConfiguredEvidenceRequirementPolicy(() -> List.of(
                        component(
                                "spring-boot",
                                "Spring Boot",
                                List.of("springboot"),
                                List.of("Spring Boot", "spring-boot"))));

        assertThat(policy.requirementFor("帮我润色这段自我介绍")).isEmpty();
    }

    @Test
    void acceptsOnlySuccessfulEvidenceForARequiredComponent() {
        EvidenceRequirement requirement =
                new EvidenceRequirement(List.of("spring-boot"));

        assertThat(requirement.isSatisfiedBy(ToolCallResult.success(
                "search_component_evidence",
                Map.of("componentCode", "spring-boot"),
                2))).isTrue();
        assertThat(requirement.isSatisfiedBy(ToolCallResult.success(
                "search_component_evidence",
                Map.of("componentCode", "mybatis-plus"),
                2))).isFalse();
        assertThat(requirement.isSatisfiedBy(ToolCallResult.success(
                "query_rag_knowledge",
                Map.of("componentCode", "spring-boot"),
                2))).isFalse();
        assertThat(requirement.isSatisfiedBy(ToolCallResult.success(
                "search_component_evidence",
                Map.of("componentCode", "spring-boot"),
                0))).isFalse();
        assertThat(requirement.isSatisfiedBy(ToolCallResult.failed(
                "search_component_evidence",
                "Tavily unavailable"))).isFalse();
    }

    private static ComponentKnowledgeConfig component(
            String code,
            String name,
            List<String> aliases,
            List<String> backendKeywords) {
        return new ComponentKnowledgeConfig(
                code,
                name,
                aliases,
                List.of("docs.example.test"),
                List.of("https://docs.example.test/" + code),
                List.of(code),
                backendKeywords,
                100,
                true);
    }
}
