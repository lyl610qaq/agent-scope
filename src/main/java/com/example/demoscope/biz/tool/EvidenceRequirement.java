package com.example.demoscope.biz.tool;

import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallStatus;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record EvidenceRequirement(Set<String> componentCodes) {

    private static final String COMPONENT_EVIDENCE_TOOL = "search_component_evidence";

    public EvidenceRequirement {
        Objects.requireNonNull(componentCodes, "componentCodes");
        LinkedHashSet<String> copy = new LinkedHashSet<>();
        for (String componentCode : componentCodes) {
            Objects.requireNonNull(componentCode, "componentCode");
            if (componentCode.isBlank()) {
                throw new IllegalArgumentException("componentCode must not be blank");
            }
            copy.add(componentCode.strip());
        }
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("componentCodes must not be empty");
        }
        componentCodes = Collections.unmodifiableSet(copy);
    }

    public EvidenceRequirement(Collection<String> componentCodes) {
        this(new LinkedHashSet<>(Objects.requireNonNull(componentCodes, "componentCodes")));
    }

    public boolean isSatisfiedBy(ToolCallResult result) {
        if (result == null
                || !COMPONENT_EVIDENCE_TOOL.equals(result.toolName())
                || result.status() != ToolCallStatus.SUCCESS
                || result.evidenceCount() <= 0) {
            return false;
        }
        Object componentCode = result.payload().get("componentCode");
        return componentCode instanceof String code
                && componentCodes.contains(code.strip());
    }
}
