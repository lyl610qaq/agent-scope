package com.example.demoscope.biz.tool;

import java.util.Optional;

@FunctionalInterface
public interface EvidenceRequirementPolicy {

    Optional<EvidenceRequirement> requirementFor(String userInput);

    static EvidenceRequirementPolicy none() {
        return ignored -> Optional.empty();
    }
}
