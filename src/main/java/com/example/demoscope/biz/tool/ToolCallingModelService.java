package com.example.demoscope.biz.tool;

import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.common.llm.OpenAiChatCompletion;
import com.example.demoscope.common.llm.OpenAiChatCompletionClient;
import com.example.demoscope.common.llm.OpenAiChatMessage;
import com.example.demoscope.common.llm.OpenAiToolCall;
import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.SensitiveJsonSanitizer;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallRecord;
import com.example.demoscope.common.tool.ToolCallRecorder;
import com.example.demoscope.common.tool.ToolCallResult;
import com.example.demoscope.common.tool.ToolCallEventSink;
import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceAnalysisCommand;
import com.example.demoscope.domain.evidence.EvidenceAnalysisResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ToolCallingModelService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallingModelService.class);

    public static final String MAX_ROUNDS_CLARIFICATION =
            "当前无法在限定工具调用轮次内确认答案，请补充组件、业务范围或查询条件。";

    private static final String INVALID_ARGUMENTS_MESSAGE = "工具参数 JSON 无法解析。";

    private static final String EVIDENCE_REQUIRED_REMINDER =
            "当前问题需要一手证据。请先调用 search_component_evidence "
                    + "获取对应组件的官方文档和 Stack Overflow 证据，再回答用户。";
    private static final String TRUNCATED = "[TRUNCATED]";

    private final OpenAiChatCompletionClient model;
    private final FunctionToolRegistry registry;
    private final ToolCallRecorder recorder;
    private final ToolCallingPromptPolicy promptPolicy;
    private final EvidenceRequirementPolicy evidenceRequirementPolicy;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int maxRounds;
    private final SensitiveJsonSanitizer sanitizer;
    private final EvidenceAnalysisPipeline evidenceAnalysisPipeline;
    private final ToolEvidenceBatchMapper toolEvidenceBatchMapper;
    private final ToolEvidenceResultAssembler toolEvidenceResultAssembler;

    public ToolCallingModelService(
            OpenAiChatCompletionClient model,
            FunctionToolRegistry registry,
            ToolCallRecorder recorder,
            ToolCallingPromptPolicy promptPolicy,
            EvidenceRequirementPolicy evidenceRequirementPolicy,
            ObjectMapper objectMapper,
            Clock clock,
            int maxRounds,
            EvidenceAnalysisPipeline evidenceAnalysisPipeline,
            ToolEvidenceBatchMapper toolEvidenceBatchMapper,
            ToolEvidenceResultAssembler toolEvidenceResultAssembler) {
        this.model = Objects.requireNonNull(model, "model");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.promptPolicy = Objects.requireNonNull(promptPolicy, "promptPolicy");
        this.evidenceRequirementPolicy =
                Objects.requireNonNull(evidenceRequirementPolicy, "evidenceRequirementPolicy");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.evidenceAnalysisPipeline = Objects.requireNonNull(
                evidenceAnalysisPipeline,
                "evidenceAnalysisPipeline");
        this.toolEvidenceBatchMapper = Objects.requireNonNull(
                toolEvidenceBatchMapper,
                "toolEvidenceBatchMapper");
        this.toolEvidenceResultAssembler = Objects.requireNonNull(
                toolEvidenceResultAssembler,
                "toolEvidenceResultAssembler");
        if (maxRounds <= 0) {
            throw new IllegalArgumentException("maxRounds must be positive");
        }
        this.maxRounds = maxRounds;
        this.sanitizer = new SensitiveJsonSanitizer(objectMapper);
    }

    public String generate(
            String systemPrompt,
            String userPrompt,
            ToolCallContext context) {
        return generate(systemPrompt, userPrompt, userPrompt, context);
    }

    public String generate(
            String systemPrompt,
            String userPrompt,
            String analysisQuery,
            ToolCallContext context) {
        List<OpenAiChatMessage> messages = initialMessages(systemPrompt, userPrompt);
        ToolCallContext safeContext = safeContext(context);
        String safeAnalysisQuery = safeAnalysisQuery(
                analysisQuery,
                userPrompt);
        Optional<EvidenceRequirement> requirement =
                com.example.demoscope.common.llm.QuestionReviewBudgetContext.drafting()
                        ? Optional.empty() : evidenceRequirementPolicy.requirementFor(safeAnalysisQuery);
        boolean evidenceSatisfied = requirement.isEmpty();

        for (int round = 0; round < maxRounds; round++) {
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            OpenAiChatCompletion completion = model.complete(messages, registry.definitions());
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            if (completion.toolCalls().isEmpty()) {
                if (evidenceSatisfied) {
                    return contentOf(completion);
                }
                appendEvidenceReminder(messages, completion);
                continue;
            }
            List<ExecutedToolCall> executed = executeAll(
                    messages,
                    completion,
                    safeContext);
            List<ToolCallResult> modelResults = analyzeAndAssemble(
                    executed,
                    safeContext,
                    round + 1,
                    safeAnalysisQuery);
            appendToolMessages(messages, executed, modelResults);
            evidenceSatisfied = evidenceSatisfied
                    || satisfies(
                            requirement,
                            originalResults(executed));
        }

        return MAX_ROUNDS_CLARIFICATION;
    }

    public String generateStream(
            String systemPrompt,
            String userPrompt,
            ToolCallContext context,
            Consumer<String> onDelta) {
        return generateStream(
                systemPrompt,
                userPrompt,
                userPrompt,
                context,
                onDelta);
    }

    public String generateStream(
            String systemPrompt,
            String userPrompt,
            String analysisQuery,
            ToolCallContext context,
            Consumer<String> onDelta) {
        Objects.requireNonNull(onDelta, "onDelta");
        com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
        if (com.example.demoscope.common.llm.QuestionReviewBudgetContext.drafting())
            throw new com.example.demoscope.domain.interview.QuestionReviewFailure(
                    com.example.demoscope.constant.interview.QuestionReviewCode.INVALID_REVIEW);
        Consumer<String> safeOnDelta = delta -> {
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            onDelta.accept(delta);
        };
        List<OpenAiChatMessage> messages = initialMessages(systemPrompt, userPrompt);
        ToolCallContext safeContext = safeContext(context);
        String safeAnalysisQuery = safeAnalysisQuery(
                analysisQuery,
                userPrompt);
        Optional<EvidenceRequirement> requirement =
                evidenceRequirementPolicy.requirementFor(safeAnalysisQuery);
        boolean evidenceSatisfied = requirement.isEmpty();

        for (int round = 0; round < maxRounds; round++) {
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            List<String> bufferedDeltas = new ArrayList<>();
            boolean streamDirectly = evidenceSatisfied
                    && registry.definitions().isEmpty();
            Consumer<String> roundConsumer = streamDirectly
                    ? safeOnDelta
                    : delta -> {
                        com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
                        bufferedDeltas.add(delta);
                    };
            OpenAiChatCompletion completion =
                    model.completeStream(messages, registry.definitions(), roundConsumer);
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            if (completion.toolCalls().isEmpty()) {
                if (evidenceSatisfied) {
                    if (!streamDirectly) {
                        bufferedDeltas.forEach(safeOnDelta);
                    }
                    return contentOf(completion);
                }
                appendEvidenceReminder(messages, completion);
                continue;
            }
            List<ExecutedToolCall> executed = executeAll(
                    messages,
                    completion,
                    safeContext);
            List<ToolCallResult> modelResults = analyzeAndAssemble(
                    executed,
                    safeContext,
                    round + 1,
                    safeAnalysisQuery);
            appendToolMessages(messages, executed, modelResults);
            evidenceSatisfied = evidenceSatisfied
                    || satisfies(
                            requirement,
                            originalResults(executed));
        }

        safeOnDelta.accept(MAX_ROUNDS_CLARIFICATION);
        return MAX_ROUNDS_CLARIFICATION;
    }

    private List<OpenAiChatMessage> initialMessages(
            String systemPrompt,
            String userPrompt) {
        List<OpenAiChatMessage> messages = new ArrayList<>();
        String effectiveSystemPrompt = registry.definitions().isEmpty()
                ? systemPrompt
                : promptPolicy.apply(systemPrompt);
        if (com.example.demoscope.common.llm.QuestionReviewBudgetContext.drafting()) {
            effectiveSystemPrompt = systemPrompt + "\nGenerate an unapproved draft only. "
                    + "General foundation questions may have no external references. "
                    + "Use available tools for component behavior, versions and configuration. "
                    + "An independent review must approve before publication. "
                    + "Return only the requested JSON schema, not an answer or a list of source URLs.";
        }
        messages.add(OpenAiChatMessage.system(effectiveSystemPrompt));
        messages.add(OpenAiChatMessage.user(userPrompt));
        return messages;
    }

    private List<ExecutedToolCall> executeAll(
            List<OpenAiChatMessage> messages,
            OpenAiChatCompletion completion,
            ToolCallContext context) {
        messages.add(OpenAiChatMessage.assistant(completion.content(), completion.toolCalls()));
        List<ExecutedToolCall> executed = new ArrayList<>();
        for (OpenAiToolCall call : completion.toolCalls()) {
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            ToolCallResult result = executeToolCall(call, context);
            executed.add(new ExecutedToolCall(call, result));
        }
        return List.copyOf(executed);
    }

    private List<ToolCallResult> analyzeAndAssemble(
            List<ExecutedToolCall> executed,
            ToolCallContext context,
            int round,
            String analysisQuery) {
        com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
        EvidenceAnalysisResult analysis = evidenceAnalysisPipeline.analyze(
                new EvidenceAnalysisCommand(
                        context.userId(),
                        context.conversationId(),
                        evidenceBusinessType(context.businessType()),
                        evidenceBusinessId(context.businessId()),
                        round,
                        analysisQuery,
                        toolEvidenceBatchMapper.map(executed),
                        context.eventSink()));
        com.example.demoscope.common.llm.QuestionReviewBudgetContext.recordEvidence(analysis);
        return toolEvidenceResultAssembler.assemble(executed, analysis);
    }

    private void appendToolMessages(
            List<OpenAiChatMessage> messages,
            List<ExecutedToolCall> executed,
            List<ToolCallResult> modelResults) {
        if (executed.size() != modelResults.size()) {
            throw new IllegalStateException(
                    "tool result count must match tool call count");
        }
        for (int index = 0; index < executed.size(); index++) {
            OpenAiToolCall call = executed.get(index).call();
            messages.add(OpenAiChatMessage.tool(
                    call.id(),
                    call.functionName(),
                    sanitizedResultJson(modelResults.get(index))));
        }
    }

    private List<ToolCallResult> originalResults(
            List<ExecutedToolCall> executed) {
        return executed.stream().map(ExecutedToolCall::result).toList();
    }

    private void appendEvidenceReminder(
            List<OpenAiChatMessage> messages,
            OpenAiChatCompletion completion) {
        messages.add(OpenAiChatMessage.assistant(completion.content(), List.of()));
        messages.add(OpenAiChatMessage.user(EVIDENCE_REQUIRED_REMINDER));
    }

    private boolean satisfies(
            Optional<EvidenceRequirement> requirement,
            List<ToolCallResult> results) {
        return requirement.isEmpty()
                || results.stream().anyMatch(requirement.orElseThrow()::isSatisfiedBy);
    }

    private ToolCallResult executeToolCall(
            OpenAiToolCall call,
            ToolCallContext context) {
        UUID toolCallId = UUID.randomUUID();
        Instant createdAt = clock.instant();
        long startedNanos = System.nanoTime();
        String toolName = call.functionName();
        logToolCallStartedSafely(toolCallId, toolName, context, call.argumentsJson());
        context = withBestEffortEventSink(context, toolCallId);
        ToolCallResult result;
        boolean toolStarted = false;

        try {
            FunctionTool tool = registry.findRequired(call.functionName());
            toolName = tool.name();
            JsonNode parsedArguments = parseArguments(call.argumentsJson());
            context.eventSink().started(toolName, "正在调用 " + toolName);
            toolStarted = true;
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            result = executeResolvedTool(tool, call, parsedArguments, context, toolCallId);
        }
        catch (InvalidToolArgumentsException exception) {
            result = ToolCallResult.failed(toolName, INVALID_ARGUMENTS_MESSAGE);
        }
        catch (UncheckedIOException exception) {
            logInterruptedToolCallFinishedSafely(
                    toolCallId,
                    toolName,
                    context,
                    exception,
                    startedNanos);
            throw exception;
        }
        catch (RuntimeException exception) {
            result = ToolCallResult.failed(toolName, safeFailureMessage(exception));
        }

        long durationMs = durationMsSince(startedNanos);
        logToolCallFinishedSafely(
                toolCallId,
                toolName,
                context,
                result,
                durationMs);
        recordToolCallSafely(
                toolCallId,
                toolName,
                context,
                call.argumentsJson(),
                result,
                durationMs,
                createdAt);
        if (toolStarted) {
            context.eventSink().finished(toolName, result.status(), result.evidenceCount());
        }
        return result;
    }

    private void logInterruptedToolCallFinishedSafely(
            UUID toolCallId,
            String toolName,
            ToolCallContext context,
            UncheckedIOException interruption,
            long startedNanos) {
        try {
            if (!LOGGER.isInfoEnabled()) {
                return;
            }
            ToolCallResult result = ToolCallResult.failed(
                    toolName,
                    safeFailureMessage(interruption));
            logToolCallFinishedSafely(
                    toolCallId,
                    toolName,
                    context,
                    result,
                    durationMsSince(startedNanos));
        }
        catch (RuntimeException exception) {
            logToolCallFailureSafely("TOOL_CALL_FINISHED", exception);
        }
    }

    private ToolCallContext withBestEffortEventSink(
            ToolCallContext context,
            UUID toolCallId) {
        ToolCallEventSink delegate = context.eventSink();
        ToolCallEventSink bestEffort = new ToolCallEventSink() {
            @Override
            public void started(String toolName, String message) {
                started(toolCallId, toolName, message);
            }

            @Override
            public void finished(
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
                finished(toolCallId, toolName, status, evidenceCount);
            }

            @Override
            public void started(
                    UUID eventToolCallId,
                    String toolName,
                    String message) {
                try {
                    delegate.started(eventToolCallId, toolName, message);
                }
                catch (UncheckedIOException exception) {
                    throw exception;
                }
                catch (RuntimeException exception) {
                    warnSafely(
                            "Failed to emit tool call started event: {}",
                            exception);
                }
            }

            @Override
            public void finished(
                    UUID eventToolCallId,
                    String toolName,
                    ToolCallStatus status,
                    int evidenceCount) {
                try {
                    delegate.finished(eventToolCallId, toolName, status, evidenceCount);
                }
                catch (UncheckedIOException exception) {
                    throw exception;
                }
                catch (RuntimeException exception) {
                    warnSafely(
                            "Failed to emit tool call finished event: {}",
                            exception);
                }
            }
        };
        return new ToolCallContext(
                context.userId(),
                context.conversationId(),
                context.businessType(),
                context.businessId(),
                context.toolCallId(),
                bestEffort);
    }

    private ToolCallResult executeResolvedTool(
            FunctionTool tool,
            OpenAiToolCall call,
            JsonNode parsedArguments,
            ToolCallContext context,
            UUID toolCallId) {
        ToolCallContext childContext = new ToolCallContext(
                context.userId(),
                context.conversationId(),
                context.businessType(),
                context.businessId(),
                toolCallId,
                context.eventSink());
        try {
            com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
            return tool.execute(
                    new ToolCallArguments(call.argumentsJson(), parsedArguments),
                    childContext);
        }
        catch (UncheckedIOException exception) {
            throw exception;
        }
        catch (RuntimeException exception) {
            return ToolCallResult.failed(tool.name(), safeFailureMessage(exception));
        }
    }

    private JsonNode parseArguments(String rawArgumentsJson) {
        try {
            JsonNode parsedArguments = objectMapper.readTree(rawArgumentsJson);
            if (parsedArguments == null) {
                throw new InvalidToolArgumentsException();
            }
            return parsedArguments;
        }
        catch (JsonProcessingException exception) {
            throw new InvalidToolArgumentsException();
        }
    }

    private String contentOf(OpenAiChatCompletion completion) {
        return completion.content() == null ? "" : completion.content();
    }

    private void recordToolCallSafely(
            UUID toolCallId,
            String toolName,
            ToolCallContext context,
            String rawArgumentsJson,
            ToolCallResult result,
            long durationMs,
            Instant createdAt) {
        try {
            recordToolCall(
                    toolCallId,
                    toolName,
                    context,
                    rawArgumentsJson,
                    result,
                    durationMs,
                    createdAt);
        }
        catch (RuntimeException exception) {
            warnSafely(
                    "Failed to record tool call audit: {}",
                    exception);
        }
    }

    private void logToolCallStartedSafely(
            UUID toolCallId,
            String toolName,
            ToolCallContext context,
            String rawArgumentsJson) {
        try {
            if (!LOGGER.isInfoEnabled()) {
                return;
            }
            LOGGER.info(
                    "TOOL_CALL_STARTED id={} businessType={} conversationId={} "
                            + "tool={} arguments={}",
                    toolCallId,
                    structuredLogValue(context.businessType()),
                    structuredLogValue(context.conversationId()),
                    structuredLogValue(toolName),
                    sanitizedJsonLogValue(rawArgumentsJson));
        }
        catch (RuntimeException exception) {
            logToolCallFailureSafely("TOOL_CALL_STARTED", exception);
        }
    }

    private void logToolCallFinishedSafely(
            UUID toolCallId,
            String toolName,
            ToolCallContext context,
            ToolCallResult result,
            long durationMs) {
        try {
            if (!LOGGER.isInfoEnabled()) {
                return;
            }
            String error = result.errorMessage() == null
                    || result.errorMessage().isBlank()
                    ? "none"
                    : sanitizedPlainTextLogValue(result.errorMessage());
            LOGGER.info(
                    "TOOL_CALL_FINISHED id={} businessType={} conversationId={} "
                            + "tool={} status={} durationMs={} evidenceCount={} "
                            + "result={} error={}",
                    toolCallId,
                    structuredLogValue(context.businessType()),
                    structuredLogValue(context.conversationId()),
                    structuredLogValue(toolName),
                    result.status(),
                    Math.max(0, durationMs),
                    Math.max(0, result.evidenceCount()),
                    encodeLogValue(sanitizedResultJson(result), false),
                    error);
        }
        catch (RuntimeException exception) {
            logToolCallFailureSafely("TOOL_CALL_FINISHED", exception);
        }
    }

    private void logToolCallFailureSafely(
            String event,
            RuntimeException exception) {
        try {
            LOGGER.warn(
                    "TOOL_CALL_LOG_FAILED event={} error={}",
                    event,
                    sanitizedPlainTextLogValue(
                            recorderFailureMessage(exception)));
        }
        catch (RuntimeException ignored) {
            // Tool-call logging must never affect execution.
        }
    }

    private void warnSafely(
            String message,
            RuntimeException exception) {
        try {
            LOGGER.warn(
                    message,
                    sanitizedPlainTextLogValue(
                            recorderFailureMessage(exception)));
        }
        catch (RuntimeException ignored) {
            // Audit and event failures remain best-effort if logging also fails.
        }
    }

    private void recordToolCall(
            UUID toolCallId,
            String toolName,
            ToolCallContext context,
            String rawArgumentsJson,
            ToolCallResult result,
            long durationMs,
            Instant createdAt) {
        recorder.record(new ToolCallRecord(
                toolCallId,
                toolName,
                nonBlankOrUnknown(context.businessType()),
                context.userId(),
                context.conversationId(),
                context.businessId(),
                sanitizer.sanitize(rawArgumentsJson),
                sanitizedResultJson(result),
                result.status(),
                result.errorMessage() == null
                        ? null
                        : sanitizer.sanitizePlainText(result.errorMessage()),
                durationMs,
                createdAt));
    }

    private String sanitizedResultJson(ToolCallResult result) {
        return sanitizer.sanitize(serializeResult(result));
    }

    private String serializeResult(ToolCallResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("failed to serialize tool call result", exception);
        }
    }

    private String safeFailureMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "工具调用失败。";
        }
        return "工具调用失败：" + sanitizer.sanitizePlainText(message);
    }

    private String recorderFailureMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "unknown";
        }
        return message;
    }

    private String sanitizedJsonLogValue(String value) {
        return encodeLogValue(sanitizer.sanitize(value), false);
    }

    private String sanitizedPlainTextLogValue(String value) {
        return encodeLogValue(sanitizer.sanitizePlainText(value), false);
    }

    private String structuredLogValue(String value) {
        String sanitized =
                sanitizer.sanitizePlainText(nonBlankOrUnknown(value));
        return encodeLogValue(
                sanitized,
                requiresStructuredLogQuoting(sanitized));
    }

    private boolean requiresStructuredLogQuoting(String value) {
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            if (requiresLogEscape(codePoint)
                    || Character.isWhitespace(codePoint)
                    || codePoint == '='
                    || codePoint == '"'
                    || codePoint == '\\') {
                return true;
            }
            index += Character.charCount(codePoint);
        }
        return false;
    }

    private String encodeLogValue(String value, boolean quoted) {
        int encodedLength = quoted ? 2 : 0;
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            encodedLength += encodedCodePointLength(codePoint, quoted);
            index += Character.charCount(codePoint);
        }

        boolean truncated =
                encodedLength > SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH;
        String source = truncated && value.endsWith(TRUNCATED)
                ? value.substring(0, value.length() - TRUNCATED.length())
                : value;
        int contentLimit = SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH
                - (quoted ? 2 : 0)
                - (truncated ? TRUNCATED.length() : 0);
        StringBuilder encoded = new StringBuilder(
                Math.min(
                        SensitiveJsonSanitizer.DEFAULT_MAX_LENGTH,
                        encodedLength));
        if (quoted) {
            encoded.append('"');
        }
        int contentLength = 0;
        for (int index = 0; index < source.length();) {
            int codePoint = source.codePointAt(index);
            int codePointLength = encodedCodePointLength(codePoint, quoted);
            if (contentLength + codePointLength > contentLimit) {
                truncated = true;
                break;
            }
            appendEncodedCodePoint(encoded, codePoint, quoted);
            contentLength += codePointLength;
            index += Character.charCount(codePoint);
        }
        if (truncated) {
            encoded.append(TRUNCATED);
        }
        if (quoted) {
            encoded.append('"');
        }
        return encoded.toString();
    }

    private int encodedCodePointLength(int codePoint, boolean quoted) {
        if ((quoted && (codePoint == '"' || codePoint == '\\'))
                || codePoint == '\b'
                || codePoint == '\t'
                || codePoint == '\n'
                || codePoint == '\f'
                || codePoint == '\r') {
            return 2;
        }
        if (requiresLogEscape(codePoint)) {
            return 6;
        }
        return Character.charCount(codePoint);
    }

    private void appendEncodedCodePoint(
            StringBuilder encoded,
            int codePoint,
            boolean quoted) {
        if (quoted && (codePoint == '"' || codePoint == '\\')) {
            encoded.append('\\').appendCodePoint(codePoint);
            return;
        }
        switch (codePoint) {
            case '\b' -> encoded.append("\\b");
            case '\t' -> encoded.append("\\t");
            case '\n' -> encoded.append("\\n");
            case '\f' -> encoded.append("\\f");
            case '\r' -> encoded.append("\\r");
            default -> {
                if (requiresLogEscape(codePoint)) {
                    encoded.append("\\u");
                    String hex = Integer.toHexString(codePoint).toUpperCase();
                    encoded.append("0".repeat(4 - hex.length())).append(hex);
                }
                else {
                    encoded.appendCodePoint(codePoint);
                }
            }
        }
    }

    private boolean requiresLogEscape(int codePoint) {
        return Character.isISOControl(codePoint)
                || codePoint == 0x0085
                || codePoint == 0x2028
                || codePoint == 0x2029;
    }

    private long durationMsSince(long startedNanos) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
    }

    private ToolCallContext safeContext(ToolCallContext context) {
        return context == null ? ToolCallContext.unknown() : context;
    }

    private String safeAnalysisQuery(
            String analysisQuery,
            String userPrompt) {
        if (analysisQuery != null && !analysisQuery.isBlank()) {
            return analysisQuery.strip();
        }
        if (userPrompt != null && !userPrompt.isBlank()) {
            return userPrompt.strip();
        }
        return "UNKNOWN";
    }

    private String evidenceBusinessType(String value) {
        String candidate = nonBlankOrUnknown(value).strip();
        return candidate.matches("[A-Za-z0-9_-]{1,64}")
                ? candidate
                : "UNKNOWN";
    }

    private String evidenceBusinessId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String candidate = value.strip();
        return candidate.matches("[A-Za-z0-9._:-]{1,128}")
                ? candidate
                : "[REDACTED]";
    }

    private String nonBlankOrUnknown(String value) {
        if (value == null || value.isBlank()) {
            return "UNKNOWN";
        }
        return value;
    }

    private static final class InvalidToolArgumentsException extends RuntimeException {
    }
}
