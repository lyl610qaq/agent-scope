# 召回数据分析流水线总体 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在聊天、面试和模型 Function Calling 中建立统一闭环：召回数据先经过规则过滤与固定 Ollama 模型分析，再将分析结论和选中原文交给主模型，同时完整记录 Token、原始召回请求、分析结果、WebSocket 状态和永久审计数据。

**Architecture:** 按业务耦合程度拆成七个模块。核心领域与规则不依赖 Spring；Ollama 与 PostgreSQL 分别作为外部适配器；聊天、Tool Loop、面试只负责各自数据映射和调用；WebSocket 模块最终统一请求级事件并完成端到端验证。所有业务入口依赖同一个 `EvidenceAnalysisPipeline`，禁止复制分析规则或绕过流水线直传召回结果。

**Tech Stack:** Java 17、Spring Boot 4、Spring WebSocket、Ollama OpenAI-compatible API、PostgreSQL、Jackson、Maven、JUnit 5、Mockito、AssertJ。

---

## 设计基线

设计说明：`docs/superpowers/specs/2026-08-23-evidence-analysis-pipeline-design.md`

已确认的不可变约束：

- 分析范围包括 RAG、长期记忆、Tavily 和数据库结果；短期会话历史不属于召回证据。
- 同一 Agent Loop 轮次的工具结果合并后只分析一次；聊天和面试前置召回作为第 0 轮。
- 主模型只接收分析结论和被选中的原始证据，不接收被拒绝证据。
- 分析模型固定使用本地 Ollama；超时、不可用、HTTP 错误或响应非法时规则降级，主回答继续。
- 数据库当前业务事实优先；技术事实优先官方文档，其次本地知识库、Stack Overflow；长期记忆只作为个人上下文。
- 只有来源存在可靠日期时才执行“较新优先”；无法解决的冲突必须保留给主模型。
- 召回内容始终作为数据，内部出现的 AI 指令不得改变系统行为。
- WebSocket 只公开 started/completed/degraded 状态，不公开思维链。
- 审计批次和证据条目永久持久化，不设 TTL、保留期、定时删除或自动清理。
- Token 记录新增 `EVIDENCE_ANALYSIS` 用途；不保存完整 Ollama 原始请求与响应。

## 模块划分

| 模块 | 业务耦合 | 核心职责 | 计划文档 |
|---|---:|---|---|
| 01 核心领域与规则 | 最低 | 证据契约、标准化、规则过滤、Prompt、响应校验、流水线、退化 | `2026-08-23-evidence-analysis-01-core-implementation.md` |
| 02 Ollama 适配器 | 低 | 固定模型调用、超时和错误映射、Token 用途、YAML/Properties 配置 | `2026-08-23-evidence-analysis-02-ollama-implementation.md` |
| 03 持久化与装配 | 低 | PostgreSQL 表、索引、事务 Recorder、Schema 幂等、Spring Bean | `2026-08-23-evidence-analysis-03-persistence-implementation.md` |
| 04 聊天接入 | 中 | 长期记忆/RAG 映射、第 0 轮分析、聊天 Prompt 和同步/流式服务 | `2026-08-23-evidence-analysis-04-chat-integration-implementation.md` |
| 05 Function Calling Loop | 中高 | 每轮工具结果归并、一次分析、合法 tool message 重组 | `2026-08-23-evidence-analysis-05-tool-loop-integration-implementation.md` |
| 06 面试接入 | 中 | 面试 RAG 映射、目标 Agent 上下文、题目/评估/报告提示词 | `2026-08-23-evidence-analysis-06-interview-integration-implementation.md` |
| 07 WebSocket 与闭环 | 最高 | 请求级事件透传、页面状态、日志/持久化约束和全量验证 | `2026-08-23-evidence-analysis-07-websocket-closure-implementation.md` |

模块计划绝对路径位于：

`C:\Users\13211\Desktop\myproject\agent-scope\.worktrees\evidence-analysis-pipeline\docs\superpowers\plans`

## 依赖关系

```mermaid
flowchart LR
    M01["01 核心领域与规则"]
    M02["02 Ollama 适配器"]
    M03["03 持久化与装配"]
    M04["04 聊天接入"]
    M05["05 Function Calling Loop"]
    M06["06 面试接入"]
    M07["07 WebSocket 与闭环"]

    M01 --> M02
    M01 --> M03
    M02 --> M04
    M03 --> M04
    M02 --> M06
    M03 --> M06
    M04 --> M05
    M02 --> M05
    M03 --> M05
    M04 --> M07
    M05 --> M07
    M06 --> M07
```

说明：

- 02 与 03 只共享 01 的领域契约，可并行实施。
- 04 与 06 属于不同业务入口，可并行实施。
- 05 修改聊天服务调用和 `InterviewAiJsonClient`，安排在 04 之后可减少同文件冲突；它不依赖 06 的目标 Agent 改造。
- 07 汇合所有流式调用点，必须最后实施。

## 统一接口边界

跨模块只允许依赖以下稳定入口：

```java
EvidenceAnalysisResult EvidenceAnalysisPipeline.analyze(
        EvidenceAnalysisCommand command)
```

业务模块负责构造：

- `userId`、`conversationId`。
- `businessType`、`businessId`。
- `agentRound` 和面向当前任务的 `queryText`。
- 标准 `RawEvidence` 列表。
- 当前请求的 `EvidenceAnalysisEventSink`。

业务模块不得：

- 直接调用 Ollama 分析端点。
- 直接写证据分析审计表。
- 自行解释模型 JSON 或复制冲突处理规则。
- 将规则拒绝的原文重新拼回主模型 Prompt。
- 因分析模型失败而终止主回答。

## 执行策略

使用 `superpowers:subagent-driven-development` 按模块计划逐项实施。每个子任务必须遵循对应文档的红灯测试、最小实现、绿灯验证和提交步骤；不得一次性实现整个模块后再补测试。

当前隔离工作区：

```text
Branch: codex/evidence-analysis-pipeline
Worktree: C:\Users\13211\Desktop\myproject\agent-scope\.worktrees\evidence-analysis-pipeline
Baseline commit: 0a0e216
Baseline tests: 520 tests, 0 failures, 0 errors, 2 skipped
```

`.codegraph/daemon.pid` 是本地运行状态文件，不得加入提交。

### Task 1: 冻结基线并确认执行环境

**Files:**

- Read: `docs/superpowers/specs/2026-08-23-evidence-analysis-pipeline-design.md`
- Read: 七个模块计划文档

- [ ] **Step 1: 确认分支和工作区状态**

Run:

```powershell
git branch --show-current
git status --short
```

Expected: 当前分支为 `codex/evidence-analysis-pipeline`；除计划文档或 `.codegraph/daemon.pid` 外无未知改动。任何用户已有改动都保留并单独识别，不能回滚。

- [ ] **Step 2: 确认 Java 和 Maven**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -version
```

Expected: Maven 使用 Java 21 运行，项目仍以 Java 17 source/target 编译。

- [ ] **Step 3: 运行快速基线测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=DemoScopeApplicationTests test
```

Expected: `BUILD SUCCESS`。

### Task 2: 波次一实施核心模块 01

**Files:**

- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-01-core-implementation.md`

- [ ] **Step 1: 完整执行模块 01 的所有 Task**

严格建立领域值对象、端口、规则过滤、Prompt、响应校验、结果组装和流水线。核心模块不得依赖 Spring、Ollama、JDBC、聊天或面试包。

- [ ] **Step 2: 运行核心检查点**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=EvidenceContractsTest,EvidenceNormalizerTest,RuleBasedEvidenceFilterTest,EvidenceAnalysisPromptBuilderTest,EvidenceAnalysisResponseValidatorTest,EvidenceAnalysisPipelineTest' test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 3: 检查依赖方向**

Run:

```powershell
rg -n "org\.springframework|Ollama|Jdbc|service\.chat|biz\.interview" src/main/java/com/example/demoscope/domain/evidence src/main/java/com/example/demoscope/biz/evidence
```

Expected: 无输出。

### Task 3: 波次二并行实施模块 02 和 03

**Files:**

- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-02-ollama-implementation.md`
- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-03-persistence-implementation.md`

- [ ] **Step 1: 分配两个独立执行者**

执行者 A 只负责 Ollama、Token purpose 和配置属性；执行者 B 只负责 Schema、JDBC Recorder、数据库条件与核心 Bean 装配。两个执行者都基于模块 01 完成后的提交开始。

- [ ] **Step 2: 分别完成模块内测试和提交**

每个执行者必须按自己的模块计划逐 Task 提交，不得修改另一个模块负责的文件。若 `application.properties` 或测试夹具发生实际冲突，先合并 02，再让 03 在最新提交上补装配测试。

- [ ] **Step 3: 运行适配器联合检查点**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=OllamaEvidenceAnalysisModelTest,EvidenceAnalysisPropertiesTest,JdbcEvidenceAnalysisRecorderTest,JdbcEvidenceAnalysisSchemaInitializerTest,EvidenceAnalysisConfigTest,JdbcTokenUsageRecorderTest' test
```

Expected: `BUILD SUCCESS`；Ollama 测试使用 MockWebServer 或本地 HTTP stub，不要求真实模型在线；JDBC 单元测试不要求外部 PostgreSQL。

- [ ] **Step 4: 检查配置闭环**

Run:

```powershell
rg -n "agentscope\.evidence-analysis|EVIDENCE_ANALYSIS|agent_evidence_analysis" src/main/java src/main/resources src/test/java
```

Expected: 配置、Token purpose、两张表及测试均有明确命中。

### Task 4: 波次三并行实施模块 04 和 06

**Files:**

- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-04-chat-integration-implementation.md`
- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-06-interview-integration-implementation.md`

- [ ] **Step 1: 聊天执行者完成模块 04**

重点验证长期记忆与 RAG 进入第 0 轮分析，短期记忆仍作为会话历史；同步和流式聊天共用相同 Prompt 构建逻辑。

- [ ] **Step 2: 面试执行者完成模块 06**

重点验证 Orchestrator 每个面试任务分析一次，Router/Planner 不读取分析结果，四个目标 Agent 只能读取分析后的上下文，`ScoreReviewBiz` 闭环不变。

- [ ] **Step 3: 运行业务入口联合检查点**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=ChatEvidenceMapperTest,ChatEvidenceAnalyzerTest,PromptContextBuilderTest,OpenAiAgentChatServiceMemoryTest,StreamingAgentChatServiceTest,InterviewEvidenceMapperTest,InterviewTargetPromptBuilderTest,InterviewAgentOrchestratorTest,ModelInterviewAgentTest,ScoreReviewBizTest' test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 4: 检查原始召回直通**

Run:

```powershell
rg -n "ragEvidence\(\)|longTermMemory\(\).*Prompt|context\.ragEvidence" src/main/java/com/example/demoscope/service/chat src/main/java/com/example/demoscope/biz/chat src/main/java/com/example/demoscope/biz/interview
```

Expected: 无目标 Prompt 直接拼接原始长期记忆或 `KnowledgeChunk` 的命中。

### Task 5: 波次四实施模块 05

**Files:**

- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-05-tool-loop-integration-implementation.md`

- [ ] **Step 1: 完整执行 Function Calling Loop 计划**

每轮必须先完整执行和审计所有 tool call，再把同轮成功的 RAG/Tavily/数据库 payload 合并分析一次，最后按原 tool call ID 重组为一一对应的 tool message。

- [ ] **Step 2: 运行 Loop 检查点**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=ToolEvidenceBatchMapperTest,ToolEvidenceResultAssemblerTest,ToolCallingModelServiceTest,OpenAiAgentChatServiceToolCallingTest,StreamingAgentChatServiceToolCallingTest,InterviewAiJsonClientTest' test
```

Expected: `BUILD SUCCESS`；多 tool call、全部失败、澄清、最大轮次、流式和非流式路径均通过。

- [ ] **Step 3: 人工检查 OpenAI 消息合法性**

确认每个 assistant `tool_call` 都紧随一个具有相同 `tool_call_id` 的 tool message；分析摘要只注入一次，被选原文按 `originToolCallId` 回到所属消息。

### Task 6: 波次五实施模块 07

**Files:**

- Follow: `docs/superpowers/plans/2026-08-23-evidence-analysis-07-websocket-closure-implementation.md`

- [ ] **Step 1: 完成事件接口和统一适配器**

`ToolCallEventSink` 扩展 `EvidenceAnalysisEventSink`，聊天和面试 Handler 复用 `WebSocketStreamEventSink`，不再维护两份匿名适配代码。

- [ ] **Step 2: 完成三条调用路径透传**

聊天前置召回、每轮 Function Calling 和面试前置召回都必须使用当前请求 sink；同步/未知上下文保留 no-op。

- [ ] **Step 3: 完成页面与闭环验证**

页面状态显示不得污染逐块回答正文；Ollama 分析失败时仍输出主回答；日志、Token 和审计表满足设计约束。

- [ ] **Step 4: 运行模块 07 的聚焦测试**

按模块计划 Task 6 的命令执行并记录测试数量、失败数、错误数和跳过数。

### Task 7: 总体验证与代码审查

**Files:**

- Review: 所有本功能改动
- Compare: `0a0e216..HEAD`

- [ ] **Step 1: 使用请求代码审查技能**

调用 `superpowers:requesting-code-review`，优先检查：

- 是否存在绕过统一流水线的原始召回直通。
- Agent Loop 是否每轮恰好分析一次，并保持 tool message 协议合法。
- 分析失败是否会意外中断主回答。
- JDBC 事务和 Schema 是否能保存每个批次及条目。
- 日志或 WebSocket 是否泄露证据原文、模型原始响应或思维链。
- 是否出现自动删除、TTL 或保留期实现。

- [ ] **Step 2: 修复审查发现并运行关联测试**

对每项有效发现先新增失败测试，再做最小修复。修复提交信息使用具体行为，不使用笼统的 `fix review`。

- [ ] **Step 3: 使用完成前验证技能执行全量测试**

调用 `superpowers:verification-before-completion`，然后运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B clean test
git diff --check 0a0e216..HEAD
git status --short
```

Expected:

- Maven `BUILD SUCCESS`。
- Failures=0，Errors=0。
- `git diff --check` 无输出。
- 工作区只有已知本地状态文件，功能源码、测试和文档均已提交。

- [ ] **Step 4: 输出最终验收记录**

最终报告必须包含：

- 七个模块的完成状态和主要提交。
- 全量测试统计。
- 聊天、Tool Loop、面试三条路径的证据分析时机。
- WebSocket 事件序列。
- 数据库表与永久保存说明。
- Ollama 不可用时的实际降级结果。
- 仍依赖外部环境的手工验证项。

## 总体完成标准

- 七个模块计划中的完成标准全部满足。
- RAG、长期记忆、Tavily、数据库四类召回均有标准映射入口。
- 聊天和面试第 0 轮、Tool Loop 每一轮均形成“召回、分析、选择、交给主模型、记录”闭环。
- 主模型看不到被拒绝证据；无法解决的冲突明确保留。
- 本地 Ollama 分析失败不会阻断同步或流式主回答。
- Token 记录可区分 `EVIDENCE_ANALYSIS`；审计表保存原始召回请求和逐条决策。
- WebSocket 状态可观测但不泄露分析推理，页面保持逐块输出。
- 审计数据无自动删除机制。
- 全量测试、代码格式检查和最终代码审查全部通过。
