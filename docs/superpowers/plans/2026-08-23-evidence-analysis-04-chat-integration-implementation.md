# 聊天召回证据分析接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在同步聊天和流式聊天调用最终模型前，对长期记忆与 RAG 知识进行一次第 0 轮统一分析。

**Architecture:** `MemoryOrchestrator` 继续只负责读取短期记忆、长期记忆和知识库；`ChatEvidenceMapper` 把后两者映射为统一证据；`ChatEvidenceAnalyzer` 调用核心流水线；`PromptContextBuilder` 只拼接短期历史和分析后证据。

**Tech Stack:** Java 17、现有 MemoryOrchestrator、EvidenceAnalysisPipeline、JUnit、Mockito。

---

## 依赖与边界

**Depends on:** 模块 01、02、03。

本模块只修改聊天和记忆装配，不修改 Function Calling 的每轮工具结果，也不修改面试 Agent。

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/biz/chat/ChatEvidenceMapper.java`
- `src/main/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzer.java`
- `src/test/java/com/example/demoscope/biz/chat/ChatEvidenceMapperTest.java`
- `src/test/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzerTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/biz/chat/PromptContextBuilder.java`
- `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- `src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java`
- `src/test/java/com/example/demoscope/biz/chat/PromptContextBuilderTest.java`
- `src/test/java/com/example/demoscope/service/chat/OpenAiAgentChatServiceMemoryTest.java`
- `src/test/java/com/example/demoscope/service/chat/OpenAiAgentChatServiceToolCallingTest.java`
- `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceToolCallingTest.java`

### Task 1: 映射长期记忆和知识块

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/chat/ChatEvidenceMapper.java`
- Test: `src/test/java/com/example/demoscope/biz/chat/ChatEvidenceMapperTest.java`

- [ ] **Step 1: 写失败测试，锁定来源和元数据**

```java
@Test
void mapsLongTermMemoryAndKnowledgeWithoutInventingScores() {
    Instant now = Instant.parse("2026-08-23T10:00:00Z");
    MemoryContext context = new MemoryContext(
            List.of(new MemoryTurn("old question", "old answer", now)),
            List.of(new LongTermMemory(
                    "memory-1", "user-1", LongTermMemoryCategory.PREFERENCE,
                    "用户偏好简洁回答", "conversation-old", 0.9, now, now)),
            List.of(new KnowledgeChunk("guide.md", "Spring 官方知识")));

    List<RawEvidence> evidence = new ChatEvidenceMapper().map(context);

    assertThat(evidence).hasSize(2);
    assertThat(evidence.get(0).sourceType()).isEqualTo(EvidenceSourceType.MEMORY);
    assertThat(evidence.get(0).sourceRef()).isEqualTo("memory-1");
    assertThat(evidence.get(0).metadata())
            .containsEntry("category", "PREFERENCE")
            .containsEntry("sourceConversationId", "conversation-old");
    assertThat(evidence.get(1).sourceType()).isEqualTo(EvidenceSourceType.RAG);
    assertThat(evidence.get(1).sourceRef()).isEqualTo("guide.md");
    assertThat(evidence).allMatch(item -> item.retrievalScore() == null);
}
```

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=ChatEvidenceMapperTest test
```

Expected: 编译失败，Mapper 尚不存在。

- [ ] **Step 3: 实现确定性映射**

公开方法固定为：

```java
public List<RawEvidence> map(MemoryContext context)
```

长期记忆映射：

```java
new RawEvidence(
        EvidenceSourceType.MEMORY,
        memory.id(),
        memory.category().name(),
        memory.text(),
        Map.of(
                "category", memory.category().name(),
                "sourceConversationId", memory.sourceConversationId(),
                "confidence", memory.confidence(),
                "createdAt", memory.createdAt().toString(),
                "updatedAt", memory.updatedAt().toString()),
        rank,
        null)
```

知识块映射：

```java
new RawEvidence(
        EvidenceSourceType.RAG,
        chunk.source(),
        chunk.source(),
        chunk.content(),
        Map.of("source", chunk.source()),
        rank,
        null)
```

短期记忆不映射。保留长期记忆和知识块各自的原始顺序，rank 从 1 开始且分别计数。

- [ ] **Step 4: 运行映射测试**

Run: `.\mvnw.cmd -B -Dtest=ChatEvidenceMapperTest test`

Expected: 空上下文、仅记忆、仅知识和完整上下文测试全部通过。

- [ ] **Step 5: 提交 Mapper**

```powershell
git add -- src/main/java/com/example/demoscope/biz/chat/ChatEvidenceMapper.java src/test/java/com/example/demoscope/biz/chat/ChatEvidenceMapperTest.java
git commit -m "feat: map chat recall to evidence"
```

### Task 2: 建立聊天专用分析业务组件

**Files:**

- Create: `src/main/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzer.java`
- Test: `src/test/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzerTest.java`
- Modify: `src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java`

- [ ] **Step 1: 写第 0 轮和业务上下文失败测试**

```java
@Test
void sendsMemoryAndKnowledgeAsOneRoundZeroBatch() {
    EvidenceAnalysisPipeline pipeline = mock(EvidenceAnalysisPipeline.class);
    EvidenceAnalysisResult expected = emptyResult();
    when(pipeline.analyze(any())).thenReturn(expected);
    ChatEvidenceAnalyzer analyzer = new ChatEvidenceAnalyzer(
            new ChatEvidenceMapper(), pipeline);

    EvidenceAnalysisResult actual = analyzer.analyze(
            "user-1", "conversation-1", "question", memoryContext(),
            EvidenceAnalysisEventSink.noop());

    ArgumentCaptor<EvidenceAnalysisCommand> command =
            ArgumentCaptor.forClass(EvidenceAnalysisCommand.class);
    verify(pipeline).analyze(command.capture());
    assertThat(command.getValue().businessType()).isEqualTo("CHAT");
    assertThat(command.getValue().businessId()).isNull();
    assertThat(command.getValue().agentRound()).isZero();
    assertThat(command.getValue().rawEvidence()).hasSize(2);
    assertThat(actual).isSameAs(expected);
}
```

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=ChatEvidenceAnalyzerTest test`

Expected: 编译失败，Analyzer 尚不存在。

- [ ] **Step 3: 实现 Analyzer 和 Bean**

```java
public EvidenceAnalysisResult analyze(
        String userId,
        String conversationId,
        String query,
        MemoryContext context,
        EvidenceAnalysisEventSink eventSink) {
    return pipeline.analyze(new EvidenceAnalysisCommand(
            userId, conversationId, "CHAT", null, 0, query,
            mapper.map(context),
            eventSink == null ? EvidenceAnalysisEventSink.noop() : eventSink));
}
```

在 `AgentMemoryConfig` 增加 `ChatEvidenceMapper` 和 `ChatEvidenceAnalyzer` Bean。不要让
`MemoryOrchestrator` 依赖分析流水线，保持召回与分析职责分离。

- [ ] **Step 4: 运行 Analyzer 测试**

Run: `.\mvnw.cmd -B -Dtest=ChatEvidenceAnalyzerTest test`

Expected: 命令字段、一次调用和 null event sink 降为 no-op 的测试全部通过。

- [ ] **Step 5: 提交聊天分析组件**

```powershell
git add -- src/main/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzer.java src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java src/test/java/com/example/demoscope/biz/chat/ChatEvidenceAnalyzerTest.java
git commit -m "feat: analyze chat recall before prompting"
```

### Task 3: 让 Prompt 只接收分析后证据

**Files:**

- Modify: `src/main/java/com/example/demoscope/biz/chat/PromptContextBuilder.java`
- Modify: `src/test/java/com/example/demoscope/biz/chat/PromptContextBuilderTest.java`

- [ ] **Step 1: 改写失败测试，禁止原始未入选证据进入 Prompt**

```java
@Test
void rendersShortTermMemoryAndAnalyzedEvidenceOnly() {
    MemoryContext raw = new MemoryContext(
            List.of(new MemoryTurn("previous", "answer", Instant.EPOCH)),
            List.of(memory("raw-memory-must-not-leak")),
            List.of(new KnowledgeChunk("raw.md", "raw-rag-must-not-leak")));
    EvidenceAnalysisResult analyzed = resultSelecting("selected evidence");

    String prompt = builder.build("system", raw, analyzed, "question");

    assertThat(prompt).contains("Short-term memory", "Evidence analysis", "selected evidence");
    assertThat(prompt).doesNotContain("raw-memory-must-not-leak", "raw-rag-must-not-leak");
    assertThat(prompt).endsWith("User question:\nquestion");
}
```

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=PromptContextBuilderTest test`

Expected: 方法签名或泄漏断言失败。

- [ ] **Step 3: 修改 Builder 签名和实现**

新签名：

```java
public String build(
        String systemInstructions,
        MemoryContext context,
        EvidenceAnalysisResult evidenceAnalysis,
        String userMessage)
```

保留短期记忆段；删除直接遍历 `longTermMemories()` 和 `knowledgeChunks()` 的代码；使用注入的
`EvidencePromptRenderer` 生成 `Evidence analysis` 段。`EMPTY` 也要展示状态，但不产生
`Selected raw evidence` 正文。

构造器改为：

```java
public PromptContextBuilder(EvidencePromptRenderer evidencePromptRenderer)
```

同步修改 `AgentMemoryConfig.promptContextBuilder` Bean。

- [ ] **Step 4: 运行 Prompt 测试**

Run: `.\mvnw.cmd -B -Dtest=PromptContextBuilderTest test`

Expected: 短期历史保留、原始长期/RAG 不泄漏、入选证据存在。

- [ ] **Step 5: 提交 Prompt 改造**

```powershell
git add -- src/main/java/com/example/demoscope/biz/chat/PromptContextBuilder.java src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java src/test/java/com/example/demoscope/biz/chat/PromptContextBuilderTest.java
git commit -m "refactor: prompt chat with analyzed evidence"
```

### Task 4: 接入同步和流式聊天服务

**Files:**

- Modify: `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- Modify: `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- Modify: `src/test/java/com/example/demoscope/service/chat/OpenAiAgentChatServiceMemoryTest.java`
- Modify: `src/test/java/com/example/demoscope/service/chat/OpenAiAgentChatServiceToolCallingTest.java`
- Modify: `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- Modify: `src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceToolCallingTest.java`

- [ ] **Step 1: 写顺序测试，要求分析先于最终模型**

```java
InOrder order = inOrder(memoryOrchestrator, chatEvidenceAnalyzer, modelService);

String answer = service.chat("user-1", "conversation-1", "question");

order.verify(memoryOrchestrator).prepare("user-1", "conversation-1", "question");
order.verify(chatEvidenceAnalyzer).analyze(
        eq("user-1"), eq("conversation-1"), eq("question"),
        same(memoryContext), any(EvidenceAnalysisEventSink.class));
order.verify(modelService).generate(eq(systemPrompt), contains("selected evidence"), any());
assertThat(answer).isEqualTo("answer");
```

流式测试同时断言 Evidence Analysis 完成前没有调用 `generateStream`。

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=OpenAiAgentChatServiceMemoryTest,OpenAiAgentChatServiceToolCallingTest,StreamingAgentChatServiceTest,StreamingAgentChatServiceToolCallingTest' test
```

Expected: 构造器或顺序断言失败。

- [ ] **Step 3: 修改两个服务**

两个服务构造器都增加：

```java
ChatEvidenceAnalyzer chatEvidenceAnalyzer
```

`MemoryOrchestrator.prepare` 后立即执行：

```java
EvidenceAnalysisResult evidence = chatEvidenceAnalyzer.analyze(
        userId, conversationId, message, memoryContext,
        EvidenceAnalysisEventSink.noop());
String modelPrompt = promptContextBuilder.build(
        systemPrompt, memoryContext, evidence, message);
```

本模块暂时传 no-op sink；模块 07 再把现有 WebSocket event sink 传入。模型失败时仍不得记录
不完整 turn；分析审计已经生成时必须保留。

- [ ] **Step 4: 更新所有构造器测试并运行聊天测试集**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=ChatEvidenceMapperTest,ChatEvidenceAnalyzerTest,PromptContextBuilderTest,OpenAiAgentChatServiceMemoryTest,OpenAiAgentChatServiceToolCallingTest,StreamingAgentChatServiceTest,StreamingAgentChatServiceToolCallingTest' test
```

Expected: 所有测试通过，`ModelCallPurpose.CHAT_RESPONSE` 和 Token 上下文原断言保持不变。

- [ ] **Step 5: 提交聊天接入**

```powershell
git add -- src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java src/test/java/com/example/demoscope/service/chat
git commit -m "feat: gate chat context through evidence analysis"
```

## 模块验收

- [ ] 短期历史不进入证据分析。
- [ ] 长期记忆和 RAG 在同一个第 0 轮批次中分析。
- [ ] 同步和流式聊天都在最终模型前完成分析。
- [ ] 未入选长期记忆和知识正文不进入最终 Prompt。
- [ ] 模型回答失败不记录不完整 turn，已生成审计保留。
- [ ] 聊天聚焦测试全部通过。
