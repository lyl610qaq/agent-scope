# 面试证据分析接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将面试 RAG 召回数据先交给统一证据分析流水线，再把分析结论与选中原文交给目标面试 Agent，同时保持路由、规划、记忆写入和评分复核行为不变。

**Architecture:** `InterviewAgentOrchestrator` 继续负责路由和 RAG 规划；新增 `InterviewEvidenceMapper` 把 `KnowledgeChunk` 映射为标准证据，统一流水线按面试任务分析一次。`AgentPromptContext` 不再携带原始 `ragEvidence`，目标 Agent 统一通过 `InterviewTargetPromptBuilder` 读取 `EvidenceAnalysisResult`，避免四个目标 Agent 各自拼接原始召回数据。

**Tech Stack:** Java 17、现有 Interview Agent 编排、EvidenceAnalysisPipeline、JUnit 5、AssertJ、Mockito。

---

## 依赖与边界

**Depends on:** 模块 01、02、03。模块 05 完成后，面试内部由 `InterviewAiJsonClient` 触发的 Function Calling 也会逐轮分析工具结果；本模块只处理 `InterviewEvidenceProvider` 的面试前置 RAG 召回。

本模块不修改：

- `ScoreReviewBiz` 的复核次数和通过条件。
- 路由 Agent 与 RAG 规划 Agent 的决策输入顺序。
- 短期记忆、长期记忆读取和面试记忆写入策略。
- 面试输出 JSON 契约、题目数量、追问数量和分数范围。

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/biz/interview/InterviewEvidenceMapper.java`
- `src/main/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilder.java`
- `src/test/java/com/example/demoscope/biz/interview/InterviewEvidenceMapperTest.java`
- `src/test/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilderTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/biz/interview/AgentPromptContext.java`
- `src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java`
- `src/main/java/com/example/demoscope/biz/interview/ModelInterviewRouterAgent.java`
- `src/main/java/com/example/demoscope/biz/interview/ModelJavaSkillAgent.java`
- `src/main/java/com/example/demoscope/biz/interview/ModelInterviewerAgent.java`
- `src/main/java/com/example/demoscope/biz/interview/ModelProjectAgent.java`
- `src/main/java/com/example/demoscope/biz/interview/ModelScoreAgent.java`
- `src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`
- `src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java`
- `src/test/java/com/example/demoscope/biz/interview/ModelInterviewAgentTest.java`
- `src/test/java/com/example/demoscope/config/interview/InterviewConfigTest.java`

### Task 1: 将面试知识块映射为标准证据

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/interview/InterviewEvidenceMapper.java`
- Test: `src/test/java/com/example/demoscope/biz/interview/InterviewEvidenceMapperTest.java`

- [ ] **Step 1: 先写映射测试**

```java
@Test
void mapsKnowledgeChunksToRankedRagEvidence() {
    List<RawEvidence> result = new InterviewEvidenceMapper().map(List.of(
            new KnowledgeChunk("spring-reference", "Spring transaction evidence"),
            new KnowledgeChunk("jvm-guide", "JVM evidence")));

    assertThat(result).hasSize(2);
    assertThat(result).extracting(RawEvidence::sourceType)
            .containsOnly(EvidenceSourceType.RAG);
    assertThat(result).extracting(RawEvidence::sourceRef)
            .containsExactly("spring-reference", "jvm-guide");
    assertThat(result).extracting(RawEvidence::retrievalRank)
            .containsExactly(1, 2);
}
```

补充空列表测试，并断言 Mapper 不修改输入列表。

- [ ] **Step 2: 运行测试并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewEvidenceMapperTest test
```

Expected: 编译失败，提示 `InterviewEvidenceMapper` 尚不存在。

- [ ] **Step 3: 实现纯映射器**

实现规则：

- `sourceType=RAG`。
- `sourceRef=KnowledgeChunk.source()`。
- `sourceTitle=KnowledgeChunk.source()`。
- `rawContent=KnowledgeChunk.content()`。
- `metadata` 固定包含 `origin=interview_pre_retrieval`。
- `retrievalRank` 从 1 开始，`retrievalScore=null`。
- 空输入返回不可变空列表。

- [ ] **Step 4: 运行测试并确认通过**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewEvidenceMapperTest test
```

Expected: `BUILD SUCCESS`。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/demoscope/biz/interview/InterviewEvidenceMapper.java src/test/java/com/example/demoscope/biz/interview/InterviewEvidenceMapperTest.java
git commit -m "feat: map interview rag evidence"
```

### Task 2: 让目标 Agent 上下文只携带分析结果

**Files:**

- Modify: `src/main/java/com/example/demoscope/biz/interview/AgentPromptContext.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/ModelInterviewRouterAgent.java`
- Modify: `src/test/java/com/example/demoscope/biz/interview/ModelInterviewAgentTest.java`

- [ ] **Step 1: 写上下文行为测试**

在 `ModelInterviewAgentTest` 新增测试，覆盖：

```java
@Test
void routerPromptDoesNotContainTargetEvidenceAnalysis() {
    AgentPromptContext context = baseContext()
            .withEvidenceAnalysis(successfulAnalysis());

    routerAgent.route(context);

    assertThat(aiClient.lastUserPrompt())
            .doesNotContain("Evidence analysis:")
            .doesNotContain("selected raw evidence");
}
```

同时把测试辅助构造器改为传入 `null` 分析结果，不再构造 `List<KnowledgeChunk>`。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=ModelInterviewAgentTest test
```

Expected: 编译失败，因为 `withEvidenceAnalysis` 不存在，旧上下文仍暴露 `ragEvidence`。

- [ ] **Step 3: 收紧 `AgentPromptContext`**

将最后两个字段调整为：

```java
EvidenceAnalysisResult evidenceAnalysis,
RouterDecision routerDecision
```

删除 `withRagEvidence`，新增：

```java
public AgentPromptContext withEvidenceAnalysis(
        EvidenceAnalysisResult analysis) {
    return new AgentPromptContext(
            snapshot, task, currentQuestion, candidateAnswer,
            shortTermMemory, longTermMemory,
            Objects.requireNonNull(analysis, "analysis"), routerDecision);
}
```

`evidenceAnalysis` 允许在路由和规划阶段为 `null`；只有目标 Agent 执行前必须非空。`withRouterDecision` 必须原样保留分析字段。

- [ ] **Step 4: 移除路由提示词中的证据字段**

`ModelInterviewRouterAgent` 删除 `Evidence: %s` 及 `context.ragEvidence()` 参数。路由仍使用任务、方向、难度、当前问题、候选人答案存在性、短期记忆、长期记忆和面试记录。

- [ ] **Step 5: 运行测试并确认通过**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=ModelInterviewAgentTest test
```

Expected: `BUILD SUCCESS`，且代码搜索不到 `ragEvidence()`。

Run:

```powershell
rg -n "ragEvidence\(\)|withRagEvidence" src/main/java src/test/java
```

Expected: 无输出。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/biz/interview/AgentPromptContext.java src/main/java/com/example/demoscope/biz/interview/ModelInterviewRouterAgent.java src/test/java/com/example/demoscope/biz/interview/ModelInterviewAgentTest.java
git commit -m "refactor: isolate interview target evidence context"
```

### Task 3: 集中构建目标 Agent 提示词

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilder.java`
- Create: `src/test/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilderTest.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/ModelJavaSkillAgent.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/ModelInterviewerAgent.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/ModelProjectAgent.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/ModelScoreAgent.java`
- Modify: `src/test/java/com/example/demoscope/biz/interview/ModelInterviewAgentTest.java`

- [ ] **Step 1: 写提示词边界测试**

```java
@Test
void targetPromptContainsAnalysisAndOnlySelectedRawEvidence() {
    String prompt = builder.targetPrompt(
            contextWithAnalysis(
                    selected("selected evidence"),
                    rejected("rejected evidence")));

    assertThat(prompt)
            .contains("Evidence analysis:")
            .contains("selected evidence")
            .doesNotContain("rejected evidence")
            .contains("Transcript:");
}

@Test
void scorePromptPreservesReviewFeedbackAndUsesAnalyzedEvidence() {
    String prompt = builder.scorePrompt(
            reportContext("review feedback"));

    assertThat(prompt)
            .contains("Score review feedback:")
            .contains("review feedback")
            .contains("Evidence analysis:");
}
```

补充退化结果测试：必须显示 `analysisDegraded=true` 和失败原因，但仍包含规则选中的原文。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewTargetPromptBuilderTest test
```

Expected: 编译失败，提示 Builder 尚不存在。

- [ ] **Step 3: 实现 `InterviewTargetPromptBuilder`**

构造函数：

```java
public InterviewTargetPromptBuilder(
        EvidencePromptRenderer evidencePromptRenderer)
```

公开两个方法：

```java
public String targetPrompt(AgentPromptContext context)
public String scorePrompt(AgentPromptContext context)
```

两种提示词都先校验 `context.evidenceAnalysis()` 非空，并调用 `EvidencePromptRenderer.render(...)`。`targetPrompt` 保留任务、方向、难度、主问题编号、当前问题、候选人答案、路由关注点和 Transcript；`scorePrompt` 保留方向、难度、路由关注点、复核反馈和 Transcript。

- [ ] **Step 4: 四个目标 Agent 改用 Builder**

构造函数统一增加 `InterviewTargetPromptBuilder`：

```java
public ModelJavaSkillAgent(
        InterviewAiJsonClient aiClient,
        InterviewTargetPromptBuilder promptBuilder)
```

`ModelInterviewerAgent`、`ModelProjectAgent` 使用 `targetPrompt`；`ModelScoreAgent` 使用 `scorePrompt`。删除 `ModelJavaSkillAgent.targetPrompt` 静态方法和 `ModelScoreAgent` 内部的原始证据拼接。

- [ ] **Step 5: 运行目标 Agent 测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewTargetPromptBuilderTest,ModelInterviewAgentTest test
```

Expected: `BUILD SUCCESS`；目标 Agent 提示词中不存在 `List<KnowledgeChunk>` 的默认 `toString()` 输出。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilder.java src/main/java/com/example/demoscope/biz/interview/ModelJavaSkillAgent.java src/main/java/com/example/demoscope/biz/interview/ModelInterviewerAgent.java src/main/java/com/example/demoscope/biz/interview/ModelProjectAgent.java src/main/java/com/example/demoscope/biz/interview/ModelScoreAgent.java src/test/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilderTest.java src/test/java/com/example/demoscope/biz/interview/ModelInterviewAgentTest.java
git commit -m "feat: render analyzed evidence for interview agents"
```

### Task 4: 在 Orchestrator 中完成一次面试证据分析

**Files:**

- Modify: `src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java`
- Modify: `src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java`

- [ ] **Step 1: 先写编排闭环测试**

用 Fake Pipeline 或真实 Pipeline + Fake Model 覆盖：

```java
@Test
void analyzesRetrievedEvidenceBeforeInvokingTargetAgent() {
    orchestrator.generateQuestion(snapshot(), 1);

    assertThat(analysisModel.requests).hasSize(1);
    assertThat(analysisModel.requests.getFirst().evidence())
            .extracting(EvidenceItem::sourceRef)
            .containsExactly("doc-1");
    assertThat(targets.get(InterviewAgentName.JAVA_SKILL)
            .lastContext.evidenceAnalysis().status())
            .isEqualTo(EvidenceAnalysisStatus.SUCCESS);
}

@Test
void usesInterviewBusinessMetadataAndRoundZero() {
    orchestrator.evaluateAnswer(snapshot(), currentQuestion(), "answer");

    EvidenceAnalysisCommand command = recorder.records.getFirst().command();
    assertThat(command.userId()).isEqualTo("user-42");
    assertThat(command.businessType()).isEqualTo("INTERVIEW");
    assertThat(command.businessId()).isEqualTo(snapshot().session().id().toString());
    assertThat(command.agentRound()).isZero();
    assertThat(command.queryText()).contains("Explain HashMap", "answer");
}
```

再覆盖三个失败边界：召回为空时仍产生 `EMPTY` 审计、分析模型失败时目标 Agent 收到 `DEGRADED`、目标 Agent 失败时不写记忆。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewAgentOrchestratorTest test
```

Expected: 编译失败，因为 Orchestrator 尚未依赖证据流水线。

- [ ] **Step 3: 修改 Orchestrator 构造函数**

新增依赖：

```java
EvidenceAnalysisPipeline evidenceAnalysisPipeline,
InterviewEvidenceMapper evidenceMapper
```

`run` 顺序固定为：

1. 建立未分析的基础上下文。
2. Router 选择目标 Agent。
3. RAG Planner 和 Provider 返回原始 `KnowledgeChunk`。
4. Mapper 转换为 `RawEvidence`。
5. Pipeline 以 `businessType=INTERVIEW`、`businessId=interviewId`、`agentRound=0` 分析一次。
6. 通过 `withEvidenceAnalysis` 建立目标上下文。
7. 目标 Agent 执行。
8. Memory Manager 决策并写入记忆。

本模块调用 `EvidenceAnalysisEventSink.noop()`；模块 07 再接入当前 WebSocket 事件 sink。

- [ ] **Step 4: 实现稳定的分析查询文本**

新增私有方法 `analysisQuery(InterviewSnapshot, InterviewAgentTask)`：

- `GENERATE_MAIN_QUESTION`：方向、难度、主问题编号。
- `EVALUATE_ANSWER`：当前问题全文 + 候选人答案全文。
- `GENERATE_REPORT`：固定评分目标 + `InterviewTranscriptRenderer.transcript(snapshot)`。

不要把 RAG 内容拼入 query，避免重复和请求哈希不稳定。

- [ ] **Step 5: 运行编排测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewAgentOrchestratorTest test
```

Expected: `BUILD SUCCESS`，现有路由回退、规划回退、目标失败和记忆失败测试继续通过。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java
git commit -m "feat: analyze evidence before interview target agents"
```

### Task 5: 完成 Spring 装配和模块回归

**Files:**

- Modify: `src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`
- Modify: `src/test/java/com/example/demoscope/config/interview/InterviewConfigTest.java`

- [ ] **Step 1: 写配置测试**

测试上下文必须确认：

- `InterviewEvidenceMapper` 和 `InterviewTargetPromptBuilder` 可注入。
- 四个目标 Agent 共享同一个 Builder Bean。
- `InterviewAgentOrchestrator` 注入统一 `EvidenceAnalysisPipeline`。
- `agentscope.interview.enabled=false` 时仍不创建面试 Bean。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewConfigTest test
```

Expected: 上下文装配失败，缺少新 Bean 或构造函数参数。

- [ ] **Step 3: 修改 `InterviewConfig`**

新增 Bean：

```java
@Bean
InterviewEvidenceMapper interviewEvidenceMapper() {
    return new InterviewEvidenceMapper();
}

@Bean
InterviewTargetPromptBuilder interviewTargetPromptBuilder(
        EvidencePromptRenderer renderer) {
    return new InterviewTargetPromptBuilder(renderer);
}
```

四个目标 Agent 注入 Builder；Orchestrator 注入 Pipeline 与 Mapper。不要在配置类中读取 Ollama 或 JDBC 细节。

- [ ] **Step 4: 运行面试模块测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=InterviewEvidenceMapperTest,InterviewTargetPromptBuilderTest,InterviewAgentOrchestratorTest,ModelInterviewAgentTest,InterviewConfigTest,ScoreReviewBizTest test
```

Expected: `BUILD SUCCESS`；评分复核测试证明原有自检循环未被破坏。

- [ ] **Step 5: 检查目标提示词不存在原始召回直通**

Run:

```powershell
rg -n "context\.ragEvidence|Evidence:\\n.*context\." src/main/java/com/example/demoscope/biz/interview
```

Expected: 无输出。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/demoscope/config/interview/InterviewConfig.java src/test/java/com/example/demoscope/config/interview/InterviewConfigTest.java
git commit -m "config: wire interview evidence analysis"
```

## 模块完成标准

- 面试 RAG 每个任务只调用一次统一分析流水线。
- Router 和 Planner 不读取分析结果；目标 Agent 必须读取分析结果。
- 目标提示词包含分析摘要、关键事实、冲突、缺口和选中原文，不包含被拒绝原文。
- 空召回、Ollama 退化、路由回退、RAG 回退和记忆写入失败均有确定行为。
- `ScoreReviewBizTest` 继续通过，评分复核闭环不变。
- 模块 07 接入 WebSocket 事件前，所有调用显式使用 no-op sink。
