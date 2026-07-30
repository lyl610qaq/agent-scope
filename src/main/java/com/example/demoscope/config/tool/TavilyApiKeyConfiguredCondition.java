package com.example.demoscope.config.tool;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

final class TavilyApiKeyConfiguredCondition implements Condition {

    @Override
    public boolean matches(
            ConditionContext context,
            AnnotatedTypeMetadata metadata) {
        return StringUtils.hasText(context.getEnvironment()
                .getProperty("agentscope.tavily.api-key"));
    }
}
