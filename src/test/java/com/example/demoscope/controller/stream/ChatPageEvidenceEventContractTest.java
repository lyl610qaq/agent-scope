package com.example.demoscope.controller.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ChatPageEvidenceEventContractTest {

    @Test
    void rendersEvidenceProgressWithoutWritingEvidenceIntoAnswer() throws IOException {
        String page = new String(
                getClass().getResourceAsStream("/static/index.html").readAllBytes(),
                StandardCharsets.UTF_8);

        String started = branch(
                page,
                "evidence_analysis_started",
                "evidence_analysis_completed");
        String completed = branch(
                page,
                "evidence_analysis_completed",
                "evidence_analysis_degraded");
        String degraded = branch(
                page,
                "evidence_analysis_degraded",
                "delta");

        assertThat(started).contains("正在分析召回证据...");
        assertThat(completed).contains("证据分析完成，正在生成回答...");
        assertThat(degraded).contains("证据分析已降级，正在生成回答...");
        assertThat(page).contains("流式输出中...");
        assertThat(started + completed + degraded)
                .doesNotContain(
                        "answerBox",
                        "payload.content",
                        "payload.data",
                        "payload.rawContent",
                        "payload.modelResponse");
    }

    private String branch(String page, String type, String nextType) {
        int start = page.indexOf("payload.type === \"" + type + "\"");
        int end = page.indexOf("payload.type === \"" + nextType + "\"", start);
        assertThat(start).isNotNegative();
        assertThat(end).isGreaterThan(start);
        return page.substring(start, end);
    }
}
