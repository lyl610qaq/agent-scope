package com.example.demoscope.biz.tool;

import java.util.Objects;

public final class ToolCallingPromptPolicy {

    private static final String TOOL_CALLING_RULES = """
            工具调用规则：
            - 你可以调用后端工具获取证据。
            - 技术事实、组件用法、系统数据和知识库内容必须先调用工具确认。
            - 没有工具证据时不要猜测结论。
            - 组件不明确、证据不足或查询条件缺失时，追问用户。
            - 最终回答必须列出来源 URL、知识库来源或数据库查询依据。""";

    public String apply(String systemPrompt) {
        if (systemPrompt == null || systemPrompt.isBlank()) {
            return TOOL_CALLING_RULES;
        }
        return Objects.requireNonNull(systemPrompt, "systemPrompt")
                + System.lineSeparator()
                + System.lineSeparator()
                + TOOL_CALLING_RULES;
    }
}
