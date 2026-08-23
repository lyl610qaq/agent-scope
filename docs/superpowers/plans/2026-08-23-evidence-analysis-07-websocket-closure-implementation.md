# WebSocket 事件与证据分析闭环 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将证据分析状态接入聊天与面试 WebSocket，完成前端可观测、日志持久化、流式正文不回退和全量测试闭环。

**Architecture:** `ToolCallEventSink` 扩展核心 `EvidenceAnalysisEventSink`，使同一个请求级事件 sink 同时承载工具调用和证据分析事件；`WebSocketStreamEventSink` 统一完成事件到 `StreamMessage` 的适配。聊天前置召回、Function Calling 每轮和面试前置召回都从现有请求上下文取得该 sink，前端只更新运行状态，不把分析过程混入回答正文。

**Tech Stack:** Spring WebSocket、Java 17、Jackson、原生 HTML/JavaScript、JUnit 5、Mockito、Maven。

---

## 依赖与边界

**Depends on:** 模块 01 至 06 全部完成。

本模块是最终汇合模块，允许修改前序模块预留的 `EvidenceAnalysisEventSink.noop()` 调用点，但不改变证据选择规则、Ollama 请求协议、数据库表结构和业务输出 JSON。

WebSocket 只发送以下公开状态，不发送模型推理过程：

- `evidence_analysis_started`
- `evidence_analysis_completed`
- `evidence_analysis_degraded`

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/controller/stream/WebSocketStreamEventSink.java`
- `src/test/java/com/example/demoscope/controller/stream/WebSocketStreamEventSinkTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/common/tool/ToolCallEventSink.java`
- `src/main/java/com/example/demoscope/controller/stream/StreamMessage.java`
- `src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java`
- `src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java`
- `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
- `src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java`
- `src/main/resources/static/index.html`
- `src/test/java/com/example/demoscope/controller/stream/StreamMessageTest.java`
- `src/test/java/com/example/demoscope/controller/stream/StreamMessageToolCallTest.java`
- `src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java`
- `src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerToolCallTest.java`
- `src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`
- `src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java`
- `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
- `src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java`

### Task 1: 定义稳定的 WebSocket 证据分析事件

**Files:**

- Modify: `src/main/java/com/example/demoscope/controller/stream/StreamMessage.java`
- Modify: `src/test/java/com/example/demoscope/controller/stream/StreamMessageTest.java`

- [ ] **Step 1: 先写序列化契约测试**

```java
@Test
void serializesEvidenceAnalysisMessages() throws Exception {
    UUID batchId = UUID.fromString(
            "00000000-0000-0000-0000-000000000701");

    JsonNode started = json(StreamMessage.evidenceAnalysisStarted(
            batchId, 2, 3, 7));
    assertThat(started.get("type").asText())
            .isEqualTo("evidence_analysis_started");
    assertThat(started.get("batchId").asText())
            .isEqualTo(batchId.toString());
    assertThat(started.get("round").asInt()).isEqualTo(2);
    assertThat(started.get("sourceCount").asInt()).isEqualTo(3);
    assertThat(started.get("itemCount").asInt()).isEqualTo(7);

    JsonNode completed = json(StreamMessage.evidenceAnalysisCompleted(
            batchId, 2, 4, 1, 35));
    assertThat(completed.get("selectedCount").asInt()).isEqualTo(4);
    assertThat(completed.get("conflictCount").asInt()).isEqualTo(1);

    JsonNode degraded = json(StreamMessage.evidenceAnalysisDegraded(
            batchId, 2, "OLLAMA_TIMEOUT", 4, 15000));
    assertThat(degraded.get("reason").asText())
            .isEqualTo("OLLAMA_TIMEOUT");
}
```

同时断言三类消息不包含 `content`、`data`、`rawContent` 和模型响应字段；原有 start/delta/done/error/tool_call 序列化测试必须保持通过。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=StreamMessageTest,StreamMessageToolCallTest test
```

Expected: 编译失败，缺少三个证据分析工厂方法。

- [ ] **Step 3: 扩展 `StreamMessage`**

在现有字段后增加：

```java
String batchId,
Integer round,
Integer sourceCount,
Integer itemCount,
Integer selectedCount,
Integer conflictCount,
String reason,
Long durationMs
```

增加三个静态工厂：

```java
evidenceAnalysisStarted(UUID batchId, int round, int sourceCount, int itemCount)
evidenceAnalysisCompleted(UUID batchId, int round,
        int selectedCount, int conflictCount, long durationMs)
evidenceAnalysisDegraded(UUID batchId, int round,
        String reason, int selectedCount, long durationMs)
```

所有计数和耗时必须非负，`round` 必须非负，`reason` 必须非空。同步更新原有静态工厂的 record 构造参数。

- [ ] **Step 4: 运行消息契约测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=StreamMessageTest,StreamMessageToolCallTest test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/demoscope/controller/stream/StreamMessage.java src/test/java/com/example/demoscope/controller/stream/StreamMessageTest.java src/test/java/com/example/demoscope/controller/stream/StreamMessageToolCallTest.java
git commit -m "feat: define evidence analysis stream events"
```

### Task 2: 统一工具与证据分析事件适配

**Files:**

- Modify: `src/main/java/com/example/demoscope/common/tool/ToolCallEventSink.java`
- Create: `src/main/java/com/example/demoscope/controller/stream/WebSocketStreamEventSink.java`
- Create: `src/test/java/com/example/demoscope/controller/stream/WebSocketStreamEventSinkTest.java`

- [ ] **Step 1: 写统一适配器测试**

```java
@Test
void adaptsToolAndEvidenceEventsAndCarriesRoundToFinishEvent() {
    List<StreamMessage> messages = new ArrayList<>();
    WebSocketStreamEventSink sink =
            new WebSocketStreamEventSink(messages::add);
    UUID batchId = UUID.fromString(
            "00000000-0000-0000-0000-000000000702");

    sink.started("query_database", "querying");
    sink.finished("query_database", ToolCallStatus.SUCCESS, 2);
    sink.started(batchId, 3, 2, 5);
    sink.completed(batchId, 3, 0, 41);

    assertThat(messages).extracting(StreamMessage::type)
            .containsExactly(
                    "tool_call_started",
                    "tool_call_finished",
                    "evidence_analysis_started",
                    "evidence_analysis_completed");
    assertThat(messages.getLast().round()).isEqualTo(3);
}
```

补充 degraded、带 `toolCallId` 和 completed 未先 started 的测试。最后一种情况 round 使用 0 并记录 debug 日志，不得抛异常中断回答。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=WebSocketStreamEventSinkTest test
```

Expected: 编译失败，统一适配器尚不存在。

- [ ] **Step 3: 扩展事件接口**

修改为：

```java
public interface ToolCallEventSink extends EvidenceAnalysisEventSink {
    // 保留现有方法和 noop 实现
}
```

`NOOP` 依靠 `EvidenceAnalysisEventSink` 默认方法吞掉分析事件；不要修改 `ToolCallContext` 字段，以避免新增平行上下文。

- [ ] **Step 4: 实现 `WebSocketStreamEventSink`**

构造函数接收 `Consumer<StreamMessage>`。使用 `ConcurrentHashMap<UUID, Integer>` 在 `started` 时记录 batch round，在 `completed/degraded` 时删除并读取 round。它必须同时实现现有四种工具事件方法和三种证据分析事件方法。

适配器不持有 `WebSocketSession`，因此可以被聊天和面试 Handler 复用并独立测试。

- [ ] **Step 5: 运行测试并确认通过**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=WebSocketStreamEventSinkTest,ToolCallContextHolderTest test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/common/tool/ToolCallEventSink.java src/main/java/com/example/demoscope/controller/stream/WebSocketStreamEventSink.java src/test/java/com/example/demoscope/controller/stream/WebSocketStreamEventSinkTest.java
git commit -m "refactor: unify websocket runtime event sink"
```

### Task 3: 聊天与面试 Handler 使用统一事件 sink

**Files:**

- Modify: `src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java`
- Modify: `src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java`
- Modify: `src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java`
- Modify: `src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerToolCallTest.java`
- Modify: `src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`
- Modify: `src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java`

- [ ] **Step 1: 写 Handler 事件顺序测试**

聊天测试模拟 Service 依次触发分析 started/completed 和两个 delta，断言：

```text
start
evidence_analysis_started
evidence_analysis_completed
delta
delta
done
```

面试测试模拟 Facade 触发 started/degraded，断言分析事件位于 start 和正文 delta 之间，并且后续仍有 snapshot 与 done。保留原有鉴权失败、非法 payload、工具事件测试。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=ChatWebSocketHandlerTest,ChatWebSocketHandlerToolCallTest,InterviewWebSocketHandlerTest,InterviewWebSocketHandlerToolCallTest' test
```

Expected: 新事件未输出或匿名 sink 代码无法复用。

- [ ] **Step 3: 替换两个匿名实现**

两个 Handler 的 `toolCallEventSink(session)` 都只返回：

```java
return new WebSocketStreamEventSink(
        streamMessage -> sendUnchecked(session, streamMessage));
```

删除重复的工具事件方法和不再使用的 import。

- [ ] **Step 4: 运行 Handler 测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=ChatWebSocketHandlerTest,ChatWebSocketHandlerToolCallTest,InterviewWebSocketHandlerTest,InterviewWebSocketHandlerToolCallTest' test
```

Expected: `BUILD SUCCESS`，聊天和面试都能发送工具与证据分析事件。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerToolCallTest.java src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java
git commit -m "feat: stream evidence analysis events"
```

### Task 4: 把请求级 sink 传入三条分析路径

**Files:**

- Modify: `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- Modify: `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java`
- Modify: `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- Modify: `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
- Modify: `src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java`

- [ ] **Step 1: 为三条路径写事件透传测试**

分别断言：

- 聊天前置召回调用 `ChatEvidenceAnalyzer.analyze(..., eventSink)`，不再传 no-op。
- Function Calling 每轮构造 `EvidenceAnalysisCommand` 时使用 `safeContext.eventSink()`。
- 面试前置召回使用 `ToolCallContextHolder.current().eventSink()`。

面试测试必须使用 `ToolCallContextHolder.runWithContext(...)` 包裹调用，断言 captured sink 收到事件；未设置上下文时仍使用 `ToolCallEventSink.noop()` 正常完成。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=StreamingAgentChatServiceTest,ToolCallingModelServiceTest,InterviewAgentOrchestratorTest test
```

Expected: captured sink 未收到事件，证明预留 no-op 尚未替换。

- [ ] **Step 3: 完成三处透传**

同步聊天服务继续使用 no-op；只有 WebSocket 流式服务使用传入 sink。Function Calling 和面试从现有 `ToolCallContext` 取 sink，不增加 ThreadLocal，不改变 Controller/Service 方法参数。

- [ ] **Step 4: 运行并确认通过**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=StreamingAgentChatServiceTest,ToolCallingModelServiceTest,InterviewAgentOrchestratorTest test
```

Expected: `BUILD SUCCESS`；一次前置分析或一轮工具分析各产生一组 started + completed/degraded。

- [ ] **Step 5: 检查 no-op 只保留在非流式与缺省路径**

Run:

```powershell
rg -n "EvidenceAnalysisEventSink\.noop\(\)" src/main/java
```

Expected: 只命中同步聊天、`ToolCallContext.unknown()` 或明确的非流式缺省路径，不命中 `StreamingAgentChatService` 的主调用和 `ToolCallingModelService` 每轮命令。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java
git commit -m "feat: propagate evidence analysis events"
```

### Task 5: 前端显示分析状态但不污染回答正文

**Files:**

- Modify: `src/main/resources/static/index.html`

- [ ] **Step 1: 写出浏览器验收行为**

固定状态文案：

- started：`正在分析召回证据...`
- completed：`证据分析完成，正在生成回答...`
- degraded：`证据分析已降级，正在生成回答...`
- delta 到达后：`流式输出中...`
- done：`已完成`

任何证据分析事件都不得修改 `answerBox.textContent`。

- [ ] **Step 2: 修改 `socket.onmessage`**

在 delta 分支之前增加三类事件分支，只更新 `statusText` 和可选的 `runtimeBox`。`runtimeBox` 仅显示 batchId、轮次、选中数量、冲突数量或降级原因，不显示证据原文。

- [ ] **Step 3: 使用本地浏览器验证**

启动应用后打开 `http://127.0.0.1:8081/`，发送一条会触发 RAG 或工具的聊天请求，确认：

1. 页面先显示证据分析状态。
2. 回答框随后逐块追加文字。
3. Ollama 分析模型不可用时仍逐块输出规则降级后的回答。
4. 浏览器控制台没有 JavaScript 错误。

- [ ] **Step 4: 提交**

```powershell
git add src/main/resources/static/index.html
git commit -m "feat: show evidence analysis runtime status"
```

### Task 6: 完成持久化、日志和端到端回归

**Files:**

- Test: `src/test/java/com/example/demoscope/DemoScopeApplicationTests.java`
- Test: 前述所有模块测试

- [ ] **Step 1: 运行聚焦闭环测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=EvidenceAnalysisPipelineTest,OllamaEvidenceAnalysisModelTest,JdbcEvidenceAnalysisRecorderTest,ChatEvidenceAnalyzerTest,StreamingAgentChatServiceTest,ToolCallingModelServiceTest,InterviewAgentOrchestratorTest,ChatWebSocketHandlerTest,InterviewWebSocketHandlerTest,WebSocketStreamEventSinkTest' test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 2: 校验敏感数据和永久持久化约束**

Run:

```powershell
rg -n "rawContent|raw_request_json|raw_response_json|delete from agent_evidence|truncate agent_evidence|retention|ttl" src/main/java src/main/resources
```

人工确认：

- 结构化运行日志不拼接 `rawContent`。
- Token 日志只保存哈希和证据 ID，不保存完整 Ollama 请求/响应。
- 证据审计表保存原始请求证据内容与分析结果。
- 不存在证据审计清理 SQL、TTL、定时删除或保留天数配置。

- [ ] **Step 3: 运行数据库 Schema 幂等测试和上下文测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=JdbcEvidenceAnalysisSchemaInitializerTest,DemoScopeApplicationTests test
```

Expected: 首次建表与重复初始化均成功，Spring 上下文能装配证据分析流水线。

- [ ] **Step 4: 运行全量测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B clean test
```

Expected: `BUILD SUCCESS`，Failures 和 Errors 均为 0；允许保留现有与外部环境有关的 skipped tests，但不得新增未解释的 skipped test。

- [ ] **Step 5: 检查变更质量**

Run:

```powershell
git diff --check
git status --short
```

Expected: `git diff --check` 无输出；状态中只包含本功能相关文件，不包含 `.codegraph/daemon.pid`。

- [ ] **Step 6: 归档闭环测试修正**

若本 Task 未产生修正，不创建空提交。若发现实现缺陷，回到缺陷所属的前序 Task，先补失败测试，
再使用该 Task 已列出的精确文件路径提交；本步骤不得批量暂存 `src/main` 或 `src/test`。

## 模块完成标准

- 聊天和面试 WebSocket 都能发送三类证据分析状态。
- Function Calling 每轮的分析事件与轮次对应，完成后仍保持合法 tool message 数量。
- WebSocket 状态事件不包含证据原文和模型推理过程。
- 页面正文继续逐块输出，状态事件不会写入回答框。
- 每个分析批次与条目都写入 PostgreSQL；持久化失败只降级审计，不中断回答。
- 日志包含四个稳定事件名和必要标识，不包含原始证据正文。
- 全量测试通过，且无自动删除、TTL 或保留期实现。
