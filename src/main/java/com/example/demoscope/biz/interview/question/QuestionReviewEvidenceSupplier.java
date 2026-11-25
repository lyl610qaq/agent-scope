package com.example.demoscope.biz.interview.question;

import com.example.demoscope.biz.evidence.*;
import com.example.demoscope.biz.interview.InterviewEvidenceMapper;
import com.example.demoscope.biz.rag.InterviewEvidenceProvider;
import com.example.demoscope.biz.tool.*;
import com.example.demoscope.common.llm.*;
import com.example.demoscope.common.tool.*;
import com.example.demoscope.domain.evidence.*;
import com.example.demoscope.domain.interview.*;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.*;

public final class QuestionReviewEvidenceSupplier implements QuestionReviewBiz.EvidenceSupplement {
    private final Optional<ComponentEvidenceTool> officialTool;
    private final ComponentKnowledgeConfigRepository configurations;
    private final InterviewEvidenceProvider rag;
    private final InterviewEvidenceMapper mapper;
    private final EvidenceAnalysisPipeline pipeline;
    private final ToolEvidenceBatchMapper toolMapper;
    private final ObjectMapper json;
    public QuestionReviewEvidenceSupplier(Optional<ComponentEvidenceTool> officialTool,
            ComponentKnowledgeConfigRepository configurations, InterviewEvidenceProvider rag,
            InterviewEvidenceMapper mapper, EvidenceAnalysisPipeline pipeline,
            ToolEvidenceBatchMapper toolMapper, ObjectMapper json) {
        this.officialTool = officialTool; this.configurations = configurations; this.rag = rag;
        this.mapper = mapper; this.pipeline = pipeline; this.toolMapper = toolMapper; this.json = json;
    }
    public boolean isAuthoritative(EvidenceItem item) {
        QuestionReviewBudgetContext.check();
        if (item.sourceType() != EvidenceSourceType.TAVILY
                || !"OFFICIAL_DOC".equals(item.metadata().get("authorityType"))) return false;
        try {
            URI uri = URI.create(item.sourceRef());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return configurations.findAllEnabled().stream().filter(ComponentKnowledgeConfig::enabled)
                    .flatMap(config -> config.officialDomains().stream())
                    .map(domain -> domain.toLowerCase(Locale.ROOT))
                    .anyMatch(domain -> host.equals(domain) || host.endsWith("." + domain));
        } catch (IllegalArgumentException ex) { return false; }
    }
    public EvidenceAnalysisResult retrieve(QuestionReviewRequest request, GeneratedQuestion draft,
            QuestionReviewBudget budget) {
        budget.requireOpen();
        List<RawEvidence> raw = new ArrayList<>();
        officialTool.ifPresent(tool -> {
            budget.requireOpen();
            var args = json.createObjectNode().put("question", draft.question()).put("maxResults", 5);
            args.putArray("keywords");
            var call = new OpenAiToolCall(UUID.randomUUID().toString(), tool.name(), args.toString());
            var result = tool.execute(new ToolCallArguments(args.toString(), args), ToolCallContextHolder.current());
            budget.requireOpen();
            raw.addAll(toolMapper.map(List.of(new ExecutedToolCall(call, result))));
            org.slf4j.LoggerFactory.getLogger(getClass()).info(
                    "event=QUESTION_EVIDENCE_SUPPLEMENT sessionId={} status={} count={}",
                    request.snapshot().session().id(), result.status(), result.evidenceCount());
        });
        budget.requireOpen();
        try { raw.addAll(mapper.map(rag.retrieve(draft.question()))); }
        catch (RuntimeException failure) { budget.requireOpen(); }
        budget.requireOpen();
        var result = pipeline.analyze(new EvidenceAnalysisCommand(request.snapshot().session().userId(),
                request.snapshot().session().id().toString(), "INTERVIEW", request.snapshot().session().id().toString(),
                1, draft.question(), raw, ToolCallContextHolder.current().eventSink()));
        budget.requireOpen();
        return result;
    }
}
