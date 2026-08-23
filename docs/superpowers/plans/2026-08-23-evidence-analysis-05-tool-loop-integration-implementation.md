# Function Calling 每轮证据分析接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在模型驱动的 Agent Loop 中，把同一轮 RAG、Tavily 和数据库工具结果合并分析一次，再以合法 tool 消息交给下一轮模型。

**Architecture:** 工具继续执行并保存原始工具审计；`ToolEvidenceBatchMapper` 只解析三种已知工具 payload；核心流水线完成批量分析；`ToolEvidenceResultAssembler` 为每个 tool_call 生成一个分析后响应。证据要求判定仍使用原始工具结果，避免分析包络破坏现有官方证据闭环。

**Tech Stack:** Java 17、现有 ToolCallingModelService、OpenAI tool message 协议、EvidenceAnalysisPipeline、Jackson、JUnit、AssertJ。

---

## 依赖与边界

**Depends on:** 模块 01、02、03。与聊天模块 04、面试模块 06 业务上低耦合；仅在最终调用签名处做兼容接入。

本模块不改动工具自身的召回、白名单、权限和原始审计行为。

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/biz/tool/ExecutedToolCall.java`
- `src/main/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapper.java`
- `src/main/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssembler.java`
- `src/test/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapperTest.java`
- `src/test/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssemblerTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
- `src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java`
- `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- `src/main/java/com/example/demoscope/common/llm/InterviewAiJsonClient.java`
- `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
- `src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java`
- 聊天和 InterviewAiJsonClient 的现有测试。

### Task 1: 把已知工具 payload 映射为证据

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/tool/ExecutedToolCall.java`
- Create: `src/main/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapper.java`
- Test: `src/test/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapperTest.java`

- [ ] **Step 1: 写三种 payload 和失败工具测试**

```java
@Test
void mapsRagTavilyAndDatabaseResultsWithOriginToolCallIds() {
    List<ExecutedToolCall> calls = List.of(
            executed("call-rag", "query_rag_knowledge", ragResult()),
            executed("call-web", "search_component_evidence", tavilyResult()),
            executed("call-db", "query_database", databaseResult()),
            executed("call-failed", "query_database",
                    ToolCallResult.failed("query_database", "unavailable")));

    List<RawEvidence> evidence = new ToolEvidenceBatchMapper(
            new ObjectMapper()).map(calls);

    assertThat(evidence).hasSize(4);
    assertThat(evidence).extracting(RawEvidence::sourceType)
            .containsExactly(
                    EvidenceSourceType.RAG,
                    EvidenceSourceType.TAVILY,
                    EvidenceSourceType.DATABASE,
                    EvidenceSourceType.DATABASE);
    assertThat(evidence).allSatisfy(item ->
            assertThat(item.metadata()).containsKeys("originToolCallId", "toolName"));
    assertThat(evidence).noneMatch(item ->
            "call-failed".equals(item.metadata().get("originToolCallId")));
}
```

测试数据必须使用真实 payload 字段：RAG 的 `chunks`、Tavily 的 `evidence`、数据库的
`queryCode/fields/rows`。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=ToolEvidenceBatchMapperTest test
```

Expected: 编译失败，执行结果记录和 Mapper 尚不存在。

- [ ] **Step 3: 实现精确 payload 适配**

```java
public record ExecutedToolCall(OpenAiToolCall call, ToolCallResult result) {
    public ExecutedToolCall {
        call = Objects.requireNonNull(call, "call");
        result = Objects.requireNonNull(result, "result");
    }
}
```

`ToolEvidenceBatchMapper.map(List<ExecutedToolCall>)` 只处理状态为 `SUCCESS` 的以下工具：

```java
switch (executed.call().functionName()) {
    case "query_rag_knowledge" -> mapRag(executed);
    case "search_component_evidence" -> mapTavily(executed);
    case "query_database" -> mapDatabase(executed);
    default -> List.of();
}
```

映射规则：

- RAG：每个 `chunks` 元素一条证据，`sourceRef=source`，正文为 `content`。
- Tavily：每个 `evidence` 元素一条证据，`sourceRef=url`，标题为 `title`，正文为 `content`，
  `metadata.authorityType=OFFICIAL_DOC|STACK_OVERFLOW`。
- 数据库：每个 `rows` 元素一条证据，`sourceRef=queryCode + "#" + rowNumber`，正文使用
  ObjectMapper 对该白名单行进行 JSON 序列化，metadata 保存 queryCode、fields 和 rowNumber。
- 每条 metadata 保存字符串 `originToolCallId` 和 `toolName`。
- 只有有限且位于 `[0,1]` 的 score 才写入 `retrievalScore`，否则为 null。
- payload 字段类型不符合工具契约时跳过该条并记录 WARN，不抛出原始 payload。

- [ ] **Step 4: 运行 Mapper 测试**

Run: `.\mvnw.cmd -B -Dtest=ToolEvidenceBatchMapperTest test`

Expected: 正常、部分非法、空结果、失败状态和未知工具测试全部通过。

- [ ] **Step 5: 提交工具证据映射**

```powershell
git add -- src/main/java/com/example/demoscope/biz/tool/ExecutedToolCall.java src/main/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapper.java src/test/java/com/example/demoscope/biz/tool/ToolEvidenceBatchMapperTest.java
git commit -m "feat: map tool results to evidence batches"
```

### Task 2: 为每个 tool_call 组装分析后响应

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssembler.java`
- Test: `src/test/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssemblerTest.java`

- [ ] **Step 1: 写协议数量、摘要单份和证据归属测试**

```java
@Test
void returnsOneResultPerCallAndWritesBatchSummaryOnlyOnce() {
    ExecutedToolCall rag = executed("call-rag", "query_rag_knowledge", ragResult());
    ExecutedToolCall db = executed("call-db", "query_database", databaseResult());
    EvidenceAnalysisResult analysis = analysisSelectingEvidenceFromBothCalls();

    List<ToolCallResult> results = new ToolEvidenceResultAssembler()
            .assemble(List.of(rag, db), analysis);

    assertThat(results).hasSize(2);
    assertThat(results.get(0).payload())
            .containsEntry("analysisBatchId", analysis.batchId().toString())
            .containsKeys("analysis", "selectedEvidence");
    assertThat(results.get(1).payload())
            .doesNotContainKey("analysis")
            .containsKey("selectedEvidence");
    assertThat(results.get(0).payload().toString()).contains("call-rag");
    assertThat(results.get(1).payload().toString()).contains("call-db");
}

@Test
void preservesFailedAndClarificationResultsWithoutInventingEvidence() {
    ToolCallResult failed = ToolCallResult.failed("query_database", "unavailable");
    ToolCallResult result = new ToolEvidenceResultAssembler()
            .assemble(List.of(executed("call-1", "query_database", failed)), emptyAnalysis())
            .get(0);
    assertThat(result).isEqualTo(failed);
}
```

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=ToolEvidenceResultAssemblerTest test`

Expected: 编译失败，Assembler 尚不存在。

- [ ] **Step 3: 实现分析包络**

每个成功工具结果的新 payload 至少包含：

```json
{
  "analysisBatchId": "...",
  "analysisStatus": "SUCCESS",
  "selectedEvidence": [
    {
      "evidenceId": "...",
      "sourceType": "RAG",
      "sourceRef": "guide.md",
      "sourceTitle": "guide.md",
      "content": "入选原始片段",
      "metadata": {}
    }
  ]
}
```

本轮第一个成功工具结果额外包含一次：

```json
{
  "analysis": {
    "summary": "...",
    "keyFacts": [],
    "conflicts": [],
    "gaps": [],
    "failureCode": null
  }
}
```

根据 `EvidenceItem.metadata.originToolCallId` 分配入选证据。`evidenceCount` 使用该工具的入选
数量。失败和 `NEED_CLARIFICATION` 结果原样返回。未入选正文和完整原始成功 payload 不得进入
分析后结果。

- [ ] **Step 4: 运行 Assembler 测试**

Run: `.\mvnw.cmd -B -Dtest=ToolEvidenceResultAssemblerTest test`

Expected: SUCCESS、DEGRADED、EMPTY、失败工具、摘要只出现一次和来源分配测试全部通过。

- [ ] **Step 5: 提交结果组装器**

```powershell
git add -- src/main/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssembler.java src/test/java/com/example/demoscope/biz/tool/ToolEvidenceResultAssemblerTest.java
git commit -m "feat: assemble analyzed tool responses"
```

### Task 3: 重构 Agent Loop 为每轮一次分析

**Files:**

- Modify: `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
- Modify: `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`

- [ ] **Step 1: 写同轮多工具只分析一次的失败测试**

```java
@Test
void analyzesAllToolResultsOncePerRoundBeforeNextModelCall() {
    FakeModel model = modelWithTwoToolCallsThenAnswer();
    EvidenceAnalysisPipeline pipeline = mock(EvidenceAnalysisPipeline.class);
    when(pipeline.analyze(any())).thenReturn(successfulBatchForTwoCalls());
    ToolCallingModelService service = service(model, pipeline);

    String answer = service.generate(
            "system", "prompt context", "actual user question",
            ToolCallContext.unknown());

    assertThat(answer).isEqualTo("final answer");
    ArgumentCaptor<EvidenceAnalysisCommand> command =
            ArgumentCaptor.forClass(EvidenceAnalysisCommand.class);
    verify(pipeline, times(1)).analyze(command.capture());
    assertThat(command.getValue().agentRound()).isEqualTo(1);
    assertThat(command.getValue().queryText()).isEqualTo("actual user question");
    assertThat(command.getValue().rawEvidence()).hasSize(2);
    assertThat(model.completeCalls.get(1))
            .extracting(OpenAiChatMessage::role)
            .containsExactly("system", "user", "assistant", "tool", "tool");
}
```

再写流式等价测试，确认分析期间不向最终 `onDelta` 输出模型草稿。

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=ToolCallingModelServiceTest test`

Expected: 新重载或单次分析断言失败。

- [ ] **Step 3: 增加明确的分析查询重载**

新增方法，原方法保持兼容并把 `userPrompt` 同时作为 analysisQuery：

```java
public String generate(
        String systemPrompt,
        String userPrompt,
        String analysisQuery,
        ToolCallContext context)

public String generateStream(
        String systemPrompt,
        String userPrompt,
        String analysisQuery,
        ToolCallContext context,
        Consumer<String> onDelta)
```

构造器增加：

```java
EvidenceAnalysisPipeline evidenceAnalysisPipeline,
ToolEvidenceBatchMapper toolEvidenceBatchMapper,
ToolEvidenceResultAssembler toolEvidenceResultAssembler
```

- [ ] **Step 4: 拆分执行、分析和消息追加**

每轮工具调用使用以下顺序：

```java
messages.add(OpenAiChatMessage.assistant(completion.content(), completion.toolCalls()));
List<ExecutedToolCall> executed = executeAll(completion.toolCalls(), safeContext);
List<RawEvidence> rawEvidence = toolEvidenceBatchMapper.map(executed);
EvidenceAnalysisResult analysis = evidenceAnalysisPipeline.analyze(
        new EvidenceAnalysisCommand(
                safeContext.userId(), safeContext.conversationId(),
                safeContext.businessType(), safeContext.businessId(),
                round + 1, analysisQuery, rawEvidence,
                EvidenceAnalysisEventSink.noop()));
List<ToolCallResult> modelResults =
        toolEvidenceResultAssembler.assemble(executed, analysis);
appendOneToolMessagePerCall(messages, executed, modelResults);
```

`executeAll` 继续调用现有日志、ToolCallRecorder 和事件逻辑，记录的是原始工具结果。
`satisfies(requirement, ...)` 必须接收 `executed.stream().map(ExecutedToolCall::result)` 的原始结果，
不能接收分析包络。

即使所有工具都失败，仍调用一次流水线生成并持久化 `EMPTY` 批次；失败工具消息保持原状态。

- [ ] **Step 5: 运行 Agent Loop 测试**

Run: `.\mvnw.cmd -B -Dtest=ToolCallingModelServiceTest test`

Expected: 原有工具日志、审计、证据强制、流式缓冲测试不回归；新增多工具批处理和降级测试通过。

- [ ] **Step 6: 提交 Agent Loop 改造**

```powershell
git add -- src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java
git commit -m "feat: analyze tool evidence once per agent round"
```

### Task 4: 完成 Spring 装配和调用方查询参数

**Files:**

- Modify: `src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java`
- Modify: `src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java`
- Modify: `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- Modify: `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- Modify: `src/main/java/com/example/demoscope/common/llm/InterviewAiJsonClient.java`
- Modify: 对应现有测试。

- [ ] **Step 1: 写配置 Bean 和真实 analysisQuery 传递测试**

在配置测试中断言存在一个 Mapper、一个 Assembler，且 `ToolCallingModelService` 使用注入的
`EvidenceAnalysisPipeline`。在聊天测试中捕获调用：

```java
verify(modelService).generate(
        eq(systemPrompt), contains("Evidence analysis"),
        eq("actual user question"), any(ToolCallContext.class));
```

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=ToolCallingConfigTest,OpenAiAgentChatServiceMemoryTest,StreamingAgentChatServiceTest,InterviewAiJsonClientTest' test
```

Expected: Bean 或新重载调用断言失败。

- [ ] **Step 3: 装配并传递原始问题**

在 `ToolCallingConfig` 增加 Mapper 和 Assembler Bean，并把它们与
`EvidenceAnalysisPipeline` 注入 `ToolCallingModelService`。

同步聊天使用：

```java
modelService.generate(systemPrompt, modelPrompt, message, toolCallContext)
```

流式聊天使用：

```java
modelService.generateStream(
        systemPrompt, modelPrompt, message, toolCallContext, onDelta)
```

`InterviewAiJsonClient` 使用其原始 `userPrompt` 同时作为 analysisQuery。保留旧重载供单元测试
和无额外上下文的调用使用。

- [ ] **Step 4: 运行工具和调用方测试集**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=ToolEvidenceBatchMapperTest,ToolEvidenceResultAssemblerTest,ToolCallingModelServiceTest,ToolCallingConfigTest,OpenAiAgentChatServiceMemoryTest,StreamingAgentChatServiceTest,InterviewAiJsonClientTest' test
```

Expected: `Failures: 0, Errors: 0`。

- [ ] **Step 5: 提交装配**

```powershell
git add -- src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java src/main/java/com/example/demoscope/common/llm/InterviewAiJsonClient.java src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java src/test/java/com/example/demoscope/service/chat src/test/java/com/example/demoscope/common/llm/InterviewAiJsonClientTest.java
git commit -m "feat: wire evidence analysis into tool calling"
```

## 模块验收

- [ ] RAG、Tavily 和数据库 payload 均可标准化。
- [ ] 同一轮多个工具只调用一次 Ollama 分析。
- [ ] 每个 tool_call_id 仍恰好对应一个 tool 消息。
- [ ] 原始工具审计保留，最终模型不接收未筛选成功 payload。
- [ ] 官方证据 requirement 继续使用原始工具结果判断。
- [ ] 失败或澄清工具不会被伪造成证据。
- [ ] 流式回答只输出最终模型正文。
- [ ] 工具循环聚焦测试全部通过。
