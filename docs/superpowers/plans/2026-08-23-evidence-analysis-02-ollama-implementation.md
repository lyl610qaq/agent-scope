# 本地 Ollama 证据分析适配模块 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现固定使用本地 Ollama 的证据分析模型适配器，并把该模型调用纳入现有 Token 审计且不持久化完整证据 Prompt。

**Architecture:** `OllamaEvidenceAnalysisModel` 实现核心模块的 `EvidenceAnalysisModel` 端口，直接调用 Ollama OpenAI 兼容的 `/v1/chat/completions` 非流式接口。适配器只解析传输外壳并返回模型正文；业务 JSON 校验仍由核心模块完成。

**Tech Stack:** Java `HttpClient`、Jackson、Spring Boot Configuration Properties、JUnit `HttpServer`、现有 TokenUsageRecorder。

---

## 依赖与边界

**Depends on:** `2026-08-23-evidence-analysis-01-core-implementation.md`

本模块与 PostgreSQL 证据审计模块低耦合，可与模块 03 并行实现。

本模块不实现：

- 证据筛选和冲突判断。
- 分析批次与证据明细表。
- 聊天、工具循环和面试接入。

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModel.java`
- `src/main/java/com/example/demoscope/config/evidence/EvidenceAnalysisProperties.java`
- `src/main/java/com/example/demoscope/config/evidence/OllamaEvidenceAnalysisConfig.java`
- `src/test/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModelTest.java`
- `src/test/java/com/example/demoscope/config/evidence/EvidenceAnalysisPropertiesTest.java`
- `src/test/java/com/example/demoscope/config/evidence/OllamaEvidenceAnalysisConfigTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/common/llm/ModelCallPurpose.java`
- `src/main/java/com/example/demoscope/common/llm/TokenUsageRecord.java`
- `src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java`
- `src/main/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorder.java`
- `src/main/resources/application.properties`
- `src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelTest.java`
- `src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelToolCallTest.java`
- `src/test/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorderTest.java`
- `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`

### Task 1: 为 Token 审计增加模型调用用途

**Files:**

- Modify: `src/main/java/com/example/demoscope/common/llm/ModelCallPurpose.java`
- Modify: `src/main/java/com/example/demoscope/common/llm/TokenUsageRecord.java`
- Modify: `src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java`
- Modify: `src/main/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorder.java`
- Modify: `src/test/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorderTest.java`

- [ ] **Step 1: 写失败测试，要求 Token 表保存 purpose**

在 `JdbcTokenUsageRecorderTest` 中把测试记录构造改为：

```java
TokenUsageRecord record = new TokenUsageRecord(
        id, "user-42", "conversation-a", "CHAT", null,
        ModelCallPurpose.EVIDENCE_ANALYSIS,
        "test-model", "http://127.0.0.1:11434", "/v1/chat/completions",
        false, "{\"batchId\":\"batch-1\"}", "hash-123", "response-1",
        11, 22, 33,
        "{\"prompt_tokens\":11,\"completion_tokens\":22,\"total_tokens\":33}",
        "SUCCESS", null,
        Instant.parse("2026-06-25T00:00:00Z"),
        Instant.parse("2026-06-25T00:00:01Z"));
```

并要求 `jdbc.update` 的第六个业务参数为 `"EVIDENCE_ANALYSIS"`。Schema 测试必须断言：

```java
verify(jdbc).execute(contains(
        "alter table llm_call_records add column if not exists purpose"));
```

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=JdbcTokenUsageRecorderTest test
```

Expected: 编译失败，`EVIDENCE_ANALYSIS` 和 Token 记录新字段尚不存在。

- [ ] **Step 3: 实现向后兼容的 Token 表迁移**

在 `ModelCallPurpose` 增加：

```java
EVIDENCE_ANALYSIS,
```

在 `TokenUsageRecord` 的 `businessId` 后增加：

```java
ModelCallPurpose purpose,
```

构造器中把 `null` 规范为 `UNSPECIFIED`。`AgentScopeChatTextModel.record` 传入：

```java
ModelCallPurposeContextHolder.current(),
```

`JdbcTokenUsageRecorder.initializeSchema` 的建表 SQL 增加：

```sql
purpose text not null default 'UNSPECIFIED',
```

并在建表后执行可重复迁移：

```sql
alter table llm_call_records
add column if not exists purpose text not null default 'UNSPECIFIED'
```

INSERT 字段顺序固定为 `business_id, purpose, model_name`，参数使用
`record.purpose().name()`。更新 `AgentScopeChatTextModel` 两个测试类中 Token 断言，确保聊天仍记录
`CHAT_RESPONSE`，工具循环仍保持外层调用用途。

- [ ] **Step 4: 运行 Token 和模型测试**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=JdbcTokenUsageRecorderTest,AgentScopeChatTextModelTest,AgentScopeChatTextModelToolCallTest' test
```

Expected: 所有测试通过，旧记录通过默认值兼容。

- [ ] **Step 5: 提交 Token 用途迁移**

```powershell
git add -- src/main/java/com/example/demoscope/common/llm/ModelCallPurpose.java src/main/java/com/example/demoscope/common/llm/TokenUsageRecord.java src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java src/main/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorder.java src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelTest.java src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelToolCallTest.java src/test/java/com/example/demoscope/common/jdbc/JdbcTokenUsageRecorderTest.java
git commit -m "feat: record model call purpose in token audit"
```

### Task 2: 实现本地 Ollama HTTP 适配器

**Files:**

- Create: `src/main/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModel.java`
- Test: `src/test/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModelTest.java`

- [ ] **Step 1: 写成功请求和安全 Token 审计失败测试**

使用 JDK `HttpServer` 监听随机回环端口：

```java
@Test
void callsOpenAiCompatibleEndpointAndRecordsOnlyAuditSafeEnvelope() throws Exception {
    AtomicReference<String> requestBody = new AtomicReference<>();
    startServer(exchange -> {
        requestBody.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
        respond(exchange, 200, """
                {"id":"response-1","model":"qwen3:8b",
                 "choices":[{"message":{"role":"assistant","content":"{\\"summary\\":\\"ok\\"}"}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                """);
    });
    RecordingTokenUsageRecorder recorder = new RecordingTokenUsageRecorder();
    OllamaEvidenceAnalysisModel model = new OllamaEvidenceAnalysisModel(
            baseUrl(), "qwen3:8b", Duration.ofSeconds(2),
            new ObjectMapper(), recorder, fixedClock());
    EvidenceItem item = evidence("evidence-secret-body");

    EvidenceModelResponse response = model.analyze(new EvidenceModelRequest(
            UUID.randomUUID(), "system", "user evidence-secret-body", List.of(item)));

    assertThat(requestBody.get()).contains("qwen3:8b", "evidence-secret-body", "\"stream\":false");
    assertThat(response.content()).isEqualTo("{\"summary\":\"ok\"}");
    assertThat(recorder.records).singleElement().satisfies(record -> {
        assertThat(record.purpose()).isEqualTo(ModelCallPurpose.EVIDENCE_ANALYSIS);
        assertThat(record.rawRequestJson()).contains(item.id().toString(), item.contentHash());
        assertThat(record.rawRequestJson()).doesNotContain("evidence-secret-body");
        assertThat(record.totalTokens()).isEqualTo(15);
    });
}
```

再覆盖连接拒绝、超时、非 2xx、空 choices、非文本 content 和非法 usage。

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=OllamaEvidenceAnalysisModelTest test`

Expected: 编译失败，Ollama 适配器尚不存在。

- [ ] **Step 3: 实现请求、响应和失败映射**

构造器签名固定为：

```java
public OllamaEvidenceAnalysisModel(
        String baseUrl,
        String modelName,
        Duration timeout,
        ObjectMapper objectMapper,
        TokenUsageRecorder tokenUsageRecorder,
        Clock clock)
```

请求体固定为：

```java
ObjectNode body = objectMapper.createObjectNode();
body.put("model", modelName);
body.put("stream", false);
ArrayNode messages = body.putArray("messages");
messages.addObject().put("role", "system").put("content", request.systemPrompt());
messages.addObject().put("role", "user").put("content", request.userPrompt());
```

请求发送至规范化后的 `<base-url>/v1/chat/completions`。HTTP 明文只允许
`127.0.0.0/8`、`localhost` 和 IPv6 loopback；其他地址必须使用 HTTPS。禁止 URL 中出现
userinfo、query 和 fragment。

失败映射：

```java
HttpTimeoutException -> OLLAMA_TIMEOUT
ConnectException/IOException -> OLLAMA_UNAVAILABLE
non-2xx -> OLLAMA_HTTP_ERROR
invalid envelope -> INVALID_MODEL_RESPONSE
```

中断时恢复线程中断标记。错误消息不得包含响应正文。

Token 记录使用实际完整请求体的 SHA-256，但 `rawRequestJson` 只能写入以下安全包络：

```json
{
  "batchId": "...",
  "model": "qwen3:8b",
  "evidence": [
    {"id": "...", "contentHash": "..."}
  ]
}
```

调用和记录均在 `ModelCallPurposeContextHolder.callWithPurpose(
ModelCallPurpose.EVIDENCE_ANALYSIS, ...)` 内执行。Token Recorder 失败不能吞掉原模型失败；
如果模型成功但 Token 写入失败，抛出 `INVALID_MODEL_RESPONSE`，保持当前 Token 审计的强一致行为。

- [ ] **Step 4: 运行 Ollama 适配器测试**

Run: `.\mvnw.cmd -B -Dtest=OllamaEvidenceAnalysisModelTest test`

Expected: 成功、超时、连接失败、HTTP 错误和非法响应测试全部通过。

- [ ] **Step 5: 提交 Ollama 适配器**

```powershell
git add -- src/main/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModel.java src/test/java/com/example/demoscope/common/ollama/OllamaEvidenceAnalysisModelTest.java
git commit -m "feat: analyze evidence with local ollama"
```

### Task 3: 增加配置绑定和 Spring 装配

**Files:**

- Create: `src/main/java/com/example/demoscope/config/evidence/EvidenceAnalysisProperties.java`
- Create: `src/main/java/com/example/demoscope/config/evidence/OllamaEvidenceAnalysisConfig.java`
- Create: `src/test/java/com/example/demoscope/config/evidence/EvidenceAnalysisPropertiesTest.java`
- Create: `src/test/java/com/example/demoscope/config/evidence/OllamaEvidenceAnalysisConfigTest.java`
- Modify: `src/main/resources/application.properties`
- Modify: `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`

- [ ] **Step 1: 写默认值和非法配置测试**

```java
@Test
void exposesConfirmedDefaultsAndMapsCoreSettings() {
    EvidenceAnalysisProperties properties = new EvidenceAnalysisProperties();

    assertThat(properties.isEnabled()).isTrue();
    assertThat(properties.getOllama().getBaseUrl()).isEqualTo("http://127.0.0.1:11434");
    assertThat(properties.getOllama().getModel()).isEqualTo("qwen3:8b");
    assertThat(properties.getOllama().getTimeout()).isEqualTo(Duration.ofSeconds(15));
    assertThat(properties.toSettings()).isEqualTo(
            new EvidenceAnalysisSettings(true, 20, 3000, 8, 0.55));
}

@Test
void rejectsSelectedLimitAboveInputLimit() {
    EvidenceAnalysisProperties properties = new EvidenceAnalysisProperties();
    properties.setMaxInputItems(3);
    properties.setMaxSelectedItems(4);
    assertThatThrownBy(properties::toSettings)
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("max-selected-items");
}
```

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=EvidenceAnalysisPropertiesTest,OllamaEvidenceAnalysisConfigTest test`

Expected: 编译失败，配置类型尚不存在。

- [ ] **Step 3: 实现配置类和 Bean**

属性前缀：

```java
@ConfigurationProperties("agentscope.evidence-analysis")
public class EvidenceAnalysisProperties {
    private boolean enabled = true;
    private Ollama ollama = new Ollama();
    private int maxInputItems = 20;
    private int maxItemCharacters = 3000;
    private int maxSelectedItems = 8;
    private double minRelevanceScore = 0.55;
    private boolean websocketEventsEnabled = true;
    // getters/setters and toSettings()
}
```

嵌套 `Ollama` 默认值为：`baseUrl=http://127.0.0.1:11434`、`model=qwen3:8b`、
`timeout=PT15S`。所有 getter 返回前完成非空、非空白和正数校验。

`OllamaEvidenceAnalysisConfig` 使用 `@EnableConfigurationProperties`，创建唯一
`EvidenceAnalysisModel` Bean；Bean 构造只校验配置，不在启动阶段连接 Ollama。

在 `application.properties` 增加：

```properties
agentscope.evidence-analysis.enabled=${AGENTSCOPE_EVIDENCE_ANALYSIS_ENABLED:true}
agentscope.evidence-analysis.ollama.base-url=${AGENTSCOPE_EVIDENCE_OLLAMA_BASE_URL:http://127.0.0.1:11434}
agentscope.evidence-analysis.ollama.model=${AGENTSCOPE_EVIDENCE_OLLAMA_MODEL:qwen3:8b}
agentscope.evidence-analysis.ollama.timeout=${AGENTSCOPE_EVIDENCE_OLLAMA_TIMEOUT:15s}
agentscope.evidence-analysis.max-input-items=${AGENTSCOPE_EVIDENCE_MAX_INPUT_ITEMS:20}
agentscope.evidence-analysis.max-item-characters=${AGENTSCOPE_EVIDENCE_MAX_ITEM_CHARACTERS:3000}
agentscope.evidence-analysis.max-selected-items=${AGENTSCOPE_EVIDENCE_MAX_SELECTED_ITEMS:8}
agentscope.evidence-analysis.min-relevance-score=${AGENTSCOPE_EVIDENCE_MIN_RELEVANCE_SCORE:0.55}
agentscope.evidence-analysis.websocket-events-enabled=${AGENTSCOPE_EVIDENCE_WEBSOCKET_EVENTS_ENABLED:true}
```

- [ ] **Step 4: 运行配置和属性文件测试**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=EvidenceAnalysisPropertiesTest,OllamaEvidenceAnalysisConfigTest,ApplicationPropertiesTest' test
```

Expected: 默认值、覆盖值、非法值和 Bean 条件测试全部通过。

- [ ] **Step 5: 提交配置**

```powershell
git add -- src/main/java/com/example/demoscope/config/evidence src/main/resources/application.properties src/test/java/com/example/demoscope/config/evidence src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java
git commit -m "feat: configure local evidence analysis model"
```

## 模块验收

- [ ] Ollama 只通过回环 HTTP 或 HTTPS 地址访问。
- [ ] 请求固定使用非流式 `/v1/chat/completions`。
- [ ] 连接、超时、HTTP 和响应结构失败有稳定错误码。
- [ ] Token 记录用途为 `EVIDENCE_ANALYSIS`。
- [ ] Token 表向后兼容已有数据库。
- [ ] Token 审计不保存完整证据 Prompt 或模型响应。
- [ ] 配置默认值与设计文档一致。
- [ ] 本模块聚焦测试全部通过。
