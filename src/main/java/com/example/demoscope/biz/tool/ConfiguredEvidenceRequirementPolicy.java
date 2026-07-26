package com.example.demoscope.biz.tool;

import com.example.demoscope.biz.evidence.ComponentKnowledgeConfig;
import com.example.demoscope.biz.evidence.ComponentKnowledgeConfigRepository;
import com.example.demoscope.biz.evidence.ComponentMatcher;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class ConfiguredEvidenceRequirementPolicy
        implements EvidenceRequirementPolicy {

    private final ComponentKnowledgeConfigRepository repository;

    public ConfiguredEvidenceRequirementPolicy(
            ComponentKnowledgeConfigRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public Optional<EvidenceRequirement> requirementFor(String userInput) {
        List<ComponentKnowledgeConfig> configurations =
                Objects.requireNonNull(repository.findAllEnabled(), "configurations");
        List<String> componentCodes = new ComponentMatcher(configurations)
                .match(userInput, null, List.of())
                .stream()
                .map(ComponentKnowledgeConfig::componentCode)
                .toList();
        if (componentCodes.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new EvidenceRequirement(componentCodes));
    }
}
