# 模型请求与工具调用日志实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让每次真实模型 HTTP 请求明确标注调用用途和流式模式，并为 Tool Call 输出可关联、已脱敏的开始与完成日志。

**Architecture:** 使用轻量 ThreadLocal 上下文传递模型调用用途，在 `AgentScopeChatTextModel` 的 `complete()`/`completeStream()` HTTP 边界统一记录实际请求，避免入口层重复或伪造预览。Tool Call 日志保留在 `ToolCallingModelService` 执行边界，复用现有 `SensitiveJsonSanitizer`，并与数据库审计相互独立。

**Tech Stack:** Java 21、Spring Boot 4、SLF4J/Logback、Jackson、JUnit 6、Maven

---

### Task 1: 建立模型调用用途上下文

**Files:**
- Create: `src/main/java/com/example/demoscope/common/llm/ModelCallPurpose.java`
- Create: `src/main/java/com/example/demoscope/common/llm/ModelCallPurposeContextHolder.java`
- Create: `src/test/java/com/example/demoscope/common/llm/ModelCallPurposeContextHolderTest.java`

- [ ] **Step 1: 编写用途上下文失败测试**

```java
package com.example.demoscope.common.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ModelCallPurposeContextHolderTest {

    @Test
    void defaultsToUnspecified() {
        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    @Test
    void restoresNestedPurpose() {
        ModelCallPurposeContextHolder.runWithPurpose(
                ModelCallPurpose.CHAT_RESPONSE,
                () -> {
                    assertEquals(
                            ModelCallPurpose.CHAT_RESPONSE,
                            ModelCallPurposeContextHolder.current());
                    ModelCallPurposeContextHolder.runWithPurpose(
                            ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
                            () -> assertEquals(
                                    ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
                                    ModelCallPurposeContextHolder.current()));
                    assertEquals(
                            ModelCallPurpose.CHAT_RESPONSE,
                            ModelCallPurposeContextHolder.current());
                });

        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }

    @Test
    void restoresPurposeAfterFailure() {
        assertThrows(
                IllegalStateException.class,
                () -> ModelCallPurposeContextHolder.runWithPurpose(
                        ModelCallPurpose.INTERVIEW,
                        () -> {
                            throw new IllegalStateException("boom");
                        }));

        assertEquals(
                ModelCallPurpose.UNSPECIFIED,
                ModelCallPurposeContextHolder.current());
    }
}
```

- [ ] **Step 2: 运行测试并确认缺少类型**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' `
  -B '-Dtest=ModelCallPurposeContextHolderTest' test
```

Expected: FAIL，提示 `ModelCallPurpose` 或
`ModelCallPurposeContextHolder` 不存在。

- [ ] **Step 3: 实现用途枚举**

```java
package com.example.demoscope.common.llm;

public enum ModelCallPurpose {
    CHAT_RESPONSE,
    LONG_TERM_MEMORY_EXTRACTION,
    INTERVIEW,
    UNSPECIFIED
}
```

- [ ] **Step 4: 实现可嵌套恢复的上下文**

```java
package com.example.demoscope.common.llm;

import java.util.Objects;
import java.util.function.Supplier;

public final class ModelCallPurposeContextHolder {

    private static final ThreadLocal<ModelCallPurpose> CONTEXT =
            new ThreadLocal<>();

    private ModelCallPurposeContextHolder() {
    }

    public static ModelCallPurpose current() {
        ModelCallPurpose purpose = CONTEXT.get();
        return purpose == null ? ModelCallPurpose.UNSPECIFIED : purpose;
    }

    public static void runWithPurpose(
            ModelCallPurpose purpose,
            Runnable runnable) {
        callWithPurpose(purpose, () -> {
            runnable.run();
            return null;
        });
    }

    public static <T> T callWithPurpose(
            ModelCallPurpose purpose,
            Supplier<T> supplier) {
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(supplier, "supplier");
        ModelCallPurpose previous = CONTEXT.get();
        CONTEXT.set(purpose);
        try {
            return supplier.get();
        } finally {
            if (previous == null) {
                CONTEXT.remove();
            } else {
                CONTEXT.set(previous);
            }
        }
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: Task 1 Step 2 的 Maven 命令。

Expected: `Tests run: 3, Failures: 0, Errors: 0`。

- [ ] **Step 6: 提交用途上下文**

```powershell
git add -- `
  src/main/java/com/example/demoscope/common/llm/ModelCallPurpose.java `
  src/main/java/com/example/demoscope/common/llm/ModelCallPurposeContextHolder.java `
  src/test/java/com/example/demoscope/common/llm/ModelCallPurposeContextHolderTest.java
git commit -m "feat: 增加模型调用用途上下文"
```

### Task 2: 在真实 HTTP 边界记录模型请求

**Files:**
- Modify: `src/main/java/com/example/demoscope/common/llm/OpenAiRequestLogger.java`
- Modify: `src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java:119-169`
- Modify: `src/test/java/com/example/demoscope/common/llm/OpenAiRequestLoggerTest.java`
- Modify: `src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelTest.java`
- Modify: `src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelToolCallTest.java`

- [ ] **Step 1: 将日志预览测试改为实际请求体契约**

在 `OpenAiRequestLoggerTest` 中删除旧的 prompt 拼装断言，增加：

```java
@Test
void requestPreviewLabelsPurposeTransportAndActualBody() {
    OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();
    String requestBody = """
            {
              "model": "qwen3:8b",
              "stream": true,
              "messages": [{"role":"system","content":"real system"}],
              "tools": [{"type":"function"}]
            }
            """;

    String preview = requestLogger.buildRequestPreview(
            ModelCallPurpose.CHAT_RESPONSE,
            "ollama",
            "http://127.0.0.1:11434/v1/chat/completions",
            "qwen3:8b",
            true,
            1,
            requestBody);

    assertTrue(preview.contains(
            "MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP "
                    + "stream=true model=qwen3:8b tools=1"));
    assertTrue(preview.contains(
            "--url http://127.0.0.1:11434/v1/chat/completions"));
    assertTrue(preview.contains("\"content\":\"real system\""));
    assertFalse(preview.contains("\"content\":\"You are a helpful AI assistant.\""));
}

@Test
void requestPreviewMasksApiKeyAndSensitiveBodyFields() {
    OpenAiRequestLogger requestLogger = new OpenAiRequestLogger();

    String preview = requestLogger.buildRequestPreview(
            ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
            "sk-1234567890abcdef",
            "https://api.siliconflow.cn/v1/chat/completions",
            "model",
            false,
            0,
            "{\"token\":\"secret-token\",\"message\":\"safe\"}");

    assertTrue(preview.contains("Authorization: Bearer sk-1...cdef"));
    assertFalse(preview.contains("sk-1234567890abcdef"));
    assertFalse(preview.contains("secret-token"));
    assertTrue(preview.contains("\"message\":\"safe\""));
}
```

- [ ] **Step 2: 增加每个真实请求只记录一次的失败测试**

在 `AgentScopeChatTextModelTest` 中使用测试 Logger 记录调用：

```java
private static final class CapturingRequestLogger
        extends OpenAiRequestLogger {

    private final List<Boolean> streamModes = new ArrayList<>();
    private final List<String> requestBodies = new ArrayList<>();

    @Override
    public void logModelRequest(
            String apiKey,
            String completionsUrl,
            String modelName,
            boolean stream,
            int toolCount,
            String requestBody) {
        streamModes.add(stream);
        requestBodies.add(requestBody);
    }
}
```

对已有非流式与流式 HTTP Server 测试分别断言：

```java
assertEquals(List.of(false), logger.streamModes);
assertTrue(logger.requestBodies.getFirst().contains("\"stream\":false"));
```

```java
assertEquals(List.of(true), logger.streamModes);
assertTrue(logger.requestBodies.getFirst().contains("\"stream\":true"));
```

在 `AgentScopeChatTextModelToolCallTest` 的多轮 Tool Calling 场景断言每个
`complete()`/`completeStream()` 请求各产生一次日志，而不是只在最外层记录一次。

- [ ] **Step 3: 运行模型日志测试并确认旧 API 不满足契约**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' `
  -B '-Dtest=OpenAiRequestLoggerTest,AgentScopeChatTextModelTest,AgentScopeChatTextModelToolCallTest' test
```

Expected: FAIL，提示新 `buildRequestPreview()` 或
`logModelRequest()` 签名不存在，或调用次数为 0。

- [ ] **Step 4: 将 Logger 改为用途明确的实际请求预览**

`OpenAiRequestLogger` 保留 API Key 掩码逻辑，新增：

```java
private final SensitiveJsonSanitizer sanitizer =
        new SensitiveJsonSanitizer(new ObjectMapper());

public void logModelRequest(
        String apiKey,
        String completionsUrl,
        String modelName,
        boolean stream,
        int toolCount,
        String requestBody) {
    try {
        log.info("{}",
                buildRequestPreview(
                        ModelCallPurposeContextHolder.current(),
                        apiKey,
                        completionsUrl,
                        modelName,
                        stream,
                        toolCount,
                        requestBody));
    } catch (RuntimeException exception) {
        log.warn(
                "MODEL_REQUEST_LOG_FAILED purpose={} stream={} model={}",
                ModelCallPurposeContextHolder.current(),
                stream,
                modelName);
    }
}

String buildRequestPreview(
        ModelCallPurpose purpose,
        String apiKey,
        String completionsUrl,
        String modelName,
        boolean stream,
        int toolCount,
        String requestBody) {
    return """
            MODEL_REQUEST purpose=%s transport=HTTP stream=%s model=%s tools=%d
            curl --request POST \\
              --url %s \\
              -H "Content-Type: application/json" \\
              -H "Authorization: Bearer %s" \\
              -d '%s'
            """.formatted(
            purpose,
            stream,
            modelName,
            toolCount,
            completionsUrl,
            maskApiKey(apiKey),
            sanitizer.sanitize(requestBody));
}
```

删除 `logChatRequest()`、`logStreamingChatRequest()` 和固定 system prompt 的
`buildBody()`，避免日志与真实请求不一致。

- [ ] **Step 5: 将日志调用移动到 complete 边界**

在 `AgentScopeChatTextModel` 中：

```java
@Override
public String generate(String systemPrompt, String userPrompt) {
    validateApiKey();
    OpenAiChatCompletion completion = complete(
            promptMessages(systemPrompt, userPrompt),
            List.of());
    return completion.content() == null ? "" : completion.content();
}
```

```java
@Override
public void generateStream(
        String systemPrompt,
        String userPrompt,
        Consumer<String> onDelta) {
    validateApiKey();
    completeStream(promptMessages(systemPrompt, userPrompt), onDelta);
}
```

在 `complete()` 构造真实 `requestBody` 后调用：

```java
requestLogger.logModelRequest(
        apiKey,
        completionsUri.toString(),
        modelName,
        false,
        safeTools.size(),
        requestBody);
```

在 `completeStream()` 构造真实 `requestBody` 后调用：

```java
requestLogger.logModelRequest(
        apiKey,
        completionsUri.toString(),
        modelName,
        true,
        safeTools.size(),
        requestBody);
```

- [ ] **Step 6: 运行模型日志测试确认通过**

Run: Task 2 Step 3 的 Maven 命令。

Expected: 所有指定测试通过；每次真实 HTTP 请求日志调用次数为 1。

- [ ] **Step 7: 提交 HTTP 边界日志**

```powershell
git add -- `
  src/main/java/com/example/demoscope/common/llm/OpenAiRequestLogger.java `
  src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java `
  src/test/java/com/example/demoscope/common/llm/OpenAiRequestLoggerTest.java `
  src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelTest.java `
  src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelToolCallTest.java
git commit -m "fix: 在模型 HTTP 边界记录真实请求"
```

### Task 3: 标注聊天、长期记忆与面试用途

**Files:**
- Modify: `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java:81-86`
- Modify: `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java:65-68`
- Modify: `src/main/java/com/example/demoscope/biz/memory/ModelLongTermMemoryExtractor.java:34-60`
- Modify: `src/main/java/com/example/demoscope/common/llm/InterviewAiJsonClient.java:50-61`
- Modify: `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- Modify: `src/test/java/com/example/demoscope/biz/memory/ModelLongTermMemoryExtractorTest.java`
- Modify: `src/test/java/com/example/demoscope/common/llm/InterviewAiJsonClientTest.java`

- [ ] **Step 1: 编写聊天主回答用途失败测试**

在 `StreamingAgentChatServiceTest` 的测试模型中捕获：

```java
AtomicReference<ModelCallPurpose> observedPurpose =
        new AtomicReference<>();

OpenAiChatCompletionClient model = new TestModelClient() {
    @Override
    public OpenAiChatCompletion completeStream(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools,
            Consumer<String> onDelta) {
        observedPurpose.set(ModelCallPurposeContextHolder.current());
        onDelta.accept("answer");
        return new OpenAiChatCompletion("answer", null, null, List.of());
    }
};
```

调用 `service.chat(...)` 后断言：

```java
assertEquals(ModelCallPurpose.CHAT_RESPONSE, observedPurpose.get());
assertEquals(
        ModelCallPurpose.UNSPECIFIED,
        ModelCallPurposeContextHolder.current());
```

- [ ] **Step 2: 编写长期记忆与面试用途失败测试**

在 `ModelLongTermMemoryExtractorTest` 的假模型中记录：

```java
AtomicReference<ModelCallPurpose> observedPurpose =
        new AtomicReference<>();
ChatTextModel model = (systemPrompt, userPrompt) -> {
    observedPurpose.set(ModelCallPurposeContextHolder.current());
    return "[]";
};
```

断言用途为 `LONG_TERM_MEMORY_EXTRACTION`，调用完成后恢复
`UNSPECIFIED`。

在 `InterviewAiJsonClientTest` 的假模型中记录当前用途，断言为
`INTERVIEW`，并断言调用完成后恢复。

- [ ] **Step 3: 运行用途测试并确认当前值为 UNSPECIFIED**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' `
  -B '-Dtest=StreamingAgentChatServiceTest,ModelLongTermMemoryExtractorTest,InterviewAiJsonClientTest' test
```

Expected: FAIL，期望业务用途但实际为 `UNSPECIFIED`。

- [ ] **Step 4: 包裹聊天模型调用**

流式聊天：

```java
String completedAnswer =
        ModelCallPurposeContextHolder.callWithPurpose(
                ModelCallPurpose.CHAT_RESPONSE,
                () -> modelService.generateStream(
                        systemPrompt,
                        modelPrompt,
                        toolCallContext,
                        onDelta));
```

非流式聊天：

```java
String answer = ModelCallPurposeContextHolder.callWithPurpose(
        ModelCallPurpose.CHAT_RESPONSE,
        () -> modelService.generate(
                systemPrompt,
                modelPrompt,
                toolCallContext));
```

- [ ] **Step 5: 包裹长期记忆和面试模型调用**

长期记忆：

```java
String raw = ModelCallPurposeContextHolder.callWithPurpose(
        ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
        () -> model.generate(SYSTEM_PROMPT, userPrompt));
JsonNode root = objectMapper.readTree(raw);
```

面试 `generate()` 最外层：

```java
return ModelCallPurposeContextHolder.callWithPurpose(
        ModelCallPurpose.INTERVIEW,
        () -> generateWithTokenUsageContext(systemPrompt, userPrompt));
```

把现有 Token Usage 上下文逻辑提取到
`generateWithTokenUsageContext()`，保持原有行为不变。

- [ ] **Step 6: 运行用途测试确认通过**

Run: Task 3 Step 3 的 Maven 命令。

Expected: 所有指定测试通过，用途在嵌套和异常后均恢复。

- [ ] **Step 7: 提交业务用途标注**

```powershell
git add -- `
  src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java `
  src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java `
  src/main/java/com/example/demoscope/biz/memory/ModelLongTermMemoryExtractor.java `
  src/main/java/com/example/demoscope/common/llm/InterviewAiJsonClient.java `
  src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java `
  src/test/java/com/example/demoscope/biz/memory/ModelLongTermMemoryExtractorTest.java `
  src/test/java/com/example/demoscope/common/llm/InterviewAiJsonClientTest.java
git commit -m "feat: 标注模型调用业务用途"
```

### Task 4: 输出脱敏 Tool Call 生命周期日志

**Files:**
- Modify: `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java:205-245`
- Modify: `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`

- [ ] **Step 1: 增加测试日志捕获器**

在 `ToolCallingModelServiceTest` 中加入：

```java
private ListAppender<ILoggingEvent> attachLogAppender() {
    Logger logger = (Logger) LoggerFactory.getLogger(
            ToolCallingModelService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    return appender;
}

private List<String> formattedMessages(
        ListAppender<ILoggingEvent> appender) {
    return appender.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
}
```

测试结束时从 Logger 移除 appender，避免影响其他测试。

- [ ] **Step 2: 编写成功 Tool Call 日志失败测试**

复用已有工具成功场景，工具参数包含：

```json
{"component":"Spring","token":"secret-token"}
```

工具结果包含：

```json
{"summary":"official evidence","password":"secret-password"}
```

断言：

```java
assertTrue(logs.stream().anyMatch(message ->
        message.contains("TOOL_CALL_STARTED")
                && message.contains("businessType=CHAT")
                && message.contains("tool=search_component_evidence")
                && message.contains("component")
                && !message.contains("secret-token")));
assertTrue(logs.stream().anyMatch(message ->
        message.contains("TOOL_CALL_FINISHED")
                && message.contains("status=SUCCESS")
                && message.contains("evidenceCount=")
                && !message.contains("secret-password")));
```

从两条日志提取 `id=<UUID>`，断言开始和完成 ID 相同。

- [ ] **Step 3: 编写失败 Tool Call 日志失败测试**

让工具抛出包含 `api_key=secret-key` 的异常，断言：

```java
assertTrue(logs.stream().anyMatch(message ->
        message.contains("TOOL_CALL_FINISHED")
                && message.contains("status=FAILED")
                && message.contains("durationMs=")
                && !message.contains("secret-key")));
```

- [ ] **Step 4: 运行 Tool Call 日志测试并确认没有事件日志**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' `
  -B '-Dtest=ToolCallingModelServiceTest' test
```

Expected: FAIL，找不到 `TOOL_CALL_STARTED` 或
`TOOL_CALL_FINISHED`。

- [ ] **Step 5: 在工具执行边界记录开始日志**

解析参数成功、调用事件通知前记录：

```java
LOGGER.info(
        "TOOL_CALL_STARTED id={} businessType={} conversationId={} "
                + "tool={} arguments={}",
        toolCallId,
        nonBlankOrUnknown(context.businessType()),
        context.conversationId(),
        toolName,
        sanitizer.sanitize(call.argumentsJson()));
```

无效 JSON 也必须记录开始与完成；开始日志使用
`sanitizer.sanitizePlainText(call.argumentsJson())` 作为安全兜底。

- [ ] **Step 6: 在审计完成后记录结束日志**

只计算一次耗时：

```java
long durationMs = durationMsSince(startedNanos);
recordToolCallSafely(
        toolCallId,
        toolName,
        context,
        call.argumentsJson(),
        result,
        durationMs,
        createdAt);
LOGGER.info(
        "TOOL_CALL_FINISHED id={} businessType={} tool={} status={} "
                + "durationMs={} evidenceCount={} result={}",
        toolCallId,
        nonBlankOrUnknown(context.businessType()),
        toolName,
        result.status(),
        durationMs,
        result.evidenceCount(),
        sanitizedResultJson(result));
```

日志调用包裹在私有 `logToolCallStartedSafely()` 和
`logToolCallFinishedSafely()` 中；捕获 `RuntimeException` 后只输出不含业务
payload 的 WARN，保证日志失败不改变 Tool Call 结果。

- [ ] **Step 7: 运行 Tool Call 日志测试确认通过**

Run: Task 4 Step 4 的 Maven 命令。

Expected: `ToolCallingModelServiceTest` 全部通过，日志中不存在测试 secret。

- [ ] **Step 8: 提交 Tool Call 日志**

```powershell
git add -- `
  src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java `
  src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java
git commit -m "feat: 记录脱敏工具调用日志"
```

### Task 5: 完整回归与日志验收

**Files:**
- Verify only; no production files expected.

- [ ] **Step 1: 运行日志与调用链聚焦测试**

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' `
  -B `
  '-Dtest=ModelCallPurposeContextHolderTest,OpenAiRequestLoggerTest,AgentScopeChatTextModelTest,AgentScopeChatTextModelToolCallTest,StreamingAgentChatServiceTest,ModelLongTermMemoryExtractorTest,InterviewAiJsonClientTest,ToolCallingModelServiceTest' `
  test
```

Expected: 所有指定测试通过，Failures 和 Errors 均为 0。

- [ ] **Step 2: 运行完整测试与打包**

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
$env:AGENTSCOPE_AUTH_ENABLED='true'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B package
```

Expected: `BUILD SUCCESS`；完整测试 Failures 和 Errors 均为 0。

- [ ] **Step 3: 启动本地 Ollama 场景并核对真实日志**

使用：

```text
OPENAI_BASE_URL=http://127.0.0.1:11434/v1
OPENAI_API_KEY=ollama
AGENTSCOPE_OPENAI_MODEL_NAME=qwen3:8b
AGENTSCOPE_AUTH_ENABLED=false
```

通过 `/ws/chat` 发送一次能够触发 Tool Call 的问题，核对日志顺序：

```text
MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP stream=true
TOOL_CALL_STARTED id=<同一 UUID>
TOOL_CALL_FINISHED id=<同一 UUID>
MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP stream=true
MODEL_REQUEST purpose=LONG_TERM_MEMORY_EXTRACTION transport=HTTP stream=false
```

不要求每次问题都触发工具；若模型未选择工具，使用已有确定触发工具的自动化
测试作为 Tool Call 验收证据。

- [ ] **Step 4: 检查敏感信息与工作区**

```powershell
git diff --check
git status --short
```

Expected:

- 不出现完整 API Key、token、password、secret。
- `git diff --check` 无错误。
- 功能分支没有未提交的本次任务文件。
