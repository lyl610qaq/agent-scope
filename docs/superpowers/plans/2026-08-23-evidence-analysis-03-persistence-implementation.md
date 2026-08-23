# 证据分析持久化与装配模块 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立永久保存的分析批次表和证据明细表，实现事务性 JDBC 审计，并把核心流水线、Ollama 端口和 PostgreSQL Recorder 装配为可注入 Bean。

**Architecture:** Schema Initializer 只负责幂等 DDL；Recorder 在一个 `TransactionOperations` 事务中写入批次和所有明细；核心流水线负责最佳努力调用 Recorder。证据分析启用时 PostgreSQL 是必需依赖，禁用时使用仅供回退和测试的空 Recorder。

**Tech Stack:** PostgreSQL、JSONB、Spring JDBC、TransactionOperations、Spring Boot 条件装配、JUnit、Mockito。

---

## 依赖与边界

**Depends on:**

- `2026-08-23-evidence-analysis-01-core-implementation.md`
- 模块 02 的 `EvidenceAnalysisProperties`；测试可注入假的 `EvidenceAnalysisModel`，因此 JDBC 主体可与模块 02 并行开发。

本模块负责持久化和 Spring 装配，不负责 Ollama HTTP 传输或业务入口改造。

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializer.java`
- `src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorder.java`
- `src/main/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfig.java`
- `src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializerTest.java`
- `src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorderTest.java`
- `src/test/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfigTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/config/database/AgentDatabaseConfig.java`
- `src/test/java/com/example/demoscope/config/database/AgentDatabaseConfigTest.java`
- `src/test/java/com/example/demoscope/controller/chat/AgentChatControllerTest.java`
- `src/test/java/com/example/demoscope/common/llm/OpenAiModelConfigTest.java`
- `src/test/java/com/example/demoscope/DemoScopeApplicationTests.java`

### Task 1: 创建永久审计表和索引

**Files:**

- Create: `src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializer.java`
- Test: `src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializerTest.java`

- [ ] **Step 1: 写失败测试，精确断言两张表和七个索引**

```java
@Test
void createsPermanentBatchAndItemTablesWithIndexes() {
    JdbcOperations jdbc = mock(JdbcOperations.class);
    JdbcEvidenceAnalysisSchemaInitializer initializer =
            new JdbcEvidenceAnalysisSchemaInitializer(jdbc);
    ArgumentCaptor<String> statements = ArgumentCaptor.forClass(String.class);

    initializer.initializeSchema();

    verify(jdbc, times(9)).execute(statements.capture());
    assertThat(statements.getAllValues())
            .anyMatch(sql -> normalized(sql).contains(
                    "create table if not exists agent_evidence_analysis_batch"))
            .anyMatch(sql -> normalized(sql).contains(
                    "create table if not exists agent_evidence_analysis_item"))
            .noneMatch(sql -> normalized(sql).matches(
                    ".*(delete from|drop table|retention|ttl).*"));
}
```

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B -Dtest=JdbcEvidenceAnalysisSchemaInitializerTest test
```

Expected: 编译失败，Schema Initializer 尚不存在。

- [ ] **Step 3: 实现完整幂等 DDL**

`initializeSchema` 必须依次执行以下两张表：

```sql
create table if not exists agent_evidence_analysis_batch (
    id uuid primary key,
    request_id text not null,
    user_id text,
    conversation_id text,
    business_type text not null,
    business_id text,
    agent_round integer not null check (agent_round >= 0),
    query_text text not null,
    status varchar(16) not null
        check (status in ('SUCCESS', 'DEGRADED', 'EMPTY')),
    summary text,
    key_facts_json jsonb not null default '[]'::jsonb,
    conflicts_json jsonb not null default '[]'::jsonb,
    gaps_json jsonb not null default '[]'::jsonb,
    total_count integer not null check (total_count >= 0),
    selected_count integer not null check (selected_count >= 0),
    model_name text,
    duration_ms bigint not null check (duration_ms >= 0),
    error_message text,
    created_at timestamptz not null,
    check (selected_count <= total_count)
)
```

```sql
create table if not exists agent_evidence_analysis_item (
    id uuid primary key,
    batch_id uuid not null references agent_evidence_analysis_batch(id),
    source_type varchar(32) not null
        check (source_type in ('RAG', 'MEMORY', 'TAVILY', 'DATABASE')),
    source_ref text,
    source_title text,
    raw_content text not null,
    metadata_json jsonb not null default '{}'::jsonb,
    content_hash char(64) not null,
    retrieval_rank integer,
    retrieval_score double precision,
    relevance_score double precision,
    selected boolean not null,
    decision_reason text not null,
    created_at timestamptz not null,
    check (retrieval_rank is null or retrieval_rank >= 1),
    check (retrieval_score is null or
           (retrieval_score >= 0.0 and retrieval_score <= 1.0)),
    check (relevance_score is null or
           (relevance_score >= 0.0 and relevance_score <= 1.0))
)
```

并执行设计文档中以下七个索引：

```sql
create index if not exists evidence_analysis_request_idx
    on agent_evidence_analysis_batch (request_id)
create index if not exists evidence_analysis_user_time_idx
    on agent_evidence_analysis_batch (user_id, created_at desc)
create index if not exists evidence_analysis_conversation_time_idx
    on agent_evidence_analysis_batch (conversation_id, created_at desc)
create index if not exists evidence_analysis_business_time_idx
    on agent_evidence_analysis_batch (business_type, created_at desc)
create index if not exists evidence_analysis_item_batch_idx
    on agent_evidence_analysis_item (batch_id)
create index if not exists evidence_analysis_item_source_idx
    on agent_evidence_analysis_item (source_type, source_ref)
create index if not exists evidence_analysis_item_hash_idx
    on agent_evidence_analysis_item (content_hash)
```

每个索引使用独立 `jdbc.execute`，不要拼成数据库厂商相关的多语句字符串。类中不得出现
DELETE、DROP、TTL、retention 或清理调度逻辑。

- [ ] **Step 4: 运行 Schema 测试**

Run: `.\mvnw.cmd -B -Dtest=JdbcEvidenceAnalysisSchemaInitializerTest test`

Expected: `Tests run: 2, Failures: 0, Errors: 0`，第二个测试验证 null JDBC 被拒绝。

- [ ] **Step 5: 提交表结构**

```powershell
git add -- src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializer.java src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisSchemaInitializerTest.java
git commit -m "feat: add permanent evidence audit schema"
```

### Task 2: 实现批次和明细的事务写入

**Files:**

- Create: `src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorder.java`
- Test: `src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorderTest.java`

- [ ] **Step 1: 写事务、JSONB 和完整明细测试**

```java
@Test
void writesBatchAndEveryDecisionInsideOneTransaction() {
    JdbcOperations jdbc = mock(JdbcOperations.class);
    TransactionOperations transactions = immediateTransactions();
    JdbcEvidenceAnalysisRecorder recorder = new JdbcEvidenceAnalysisRecorder(
            jdbc, transactions, new ObjectMapper());
    EvidenceAnalysisRecord record = successfulRecordWithTwoDecisions();

    recorder.record(record);

    verify(jdbc).update(
            contains("insert into agent_evidence_analysis_batch"),
            eq(record.result().batchId()), eq(record.requestId()),
            eq(record.command().userId()), eq(record.command().conversationId()),
            eq(record.command().businessType()), eq(record.command().businessId()),
            eq(record.command().agentRound()), eq(record.command().queryText()),
            eq("SUCCESS"), eq(record.result().summary()),
            anyString(), anyString(), anyString(), eq(2), eq(1),
            eq("qwen3:8b"), eq(record.result().durationMs()), eq(null),
            eq(record.createdAt()));
    verify(jdbc, times(2)).update(
            contains("insert into agent_evidence_analysis_item"),
            any(Object[].class));
}
```

再写一个测试，让第二条明细写入抛异常，断言 `record` 抛出异常并且
`TransactionOperations` 收到同一个事务回调；不要在 Recorder 中吞异常。

- [ ] **Step 2: 运行并确认失败**

Run: `.\mvnw.cmd -B -Dtest=JdbcEvidenceAnalysisRecorderTest test`

Expected: 编译失败，Recorder 尚不存在。

- [ ] **Step 3: 实现单事务写入**

构造器固定为：

```java
public JdbcEvidenceAnalysisRecorder(
        JdbcOperations jdbc,
        TransactionOperations transactions,
        ObjectMapper objectMapper)
```

`record` 必须使用：

```java
transactions.executeWithoutResult(status -> {
    insertBatch(record);
    for (EvidenceDecision decision : record.result().decisions()) {
        insertItem(record, decision);
    }
});
```

批次 INSERT 的 JSONB 参数使用 `cast(? as jsonb)`：

```sql
insert into agent_evidence_analysis_batch (
    id, request_id, user_id, conversation_id, business_type, business_id,
    agent_round, query_text, status, summary, key_facts_json, conflicts_json,
    gaps_json, total_count, selected_count, model_name, duration_ms,
    error_message, created_at
) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb),
          cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, ?, ?)
```

`total_count` 使用 `decisions.size()`，`selected_count` 使用 selected 计数。错误字段使用：

```java
result.failureCode() == null
        ? result.errorMessage()
        : result.failureCode().name() + ": " + nullToEmpty(result.errorMessage())
```

明细 INSERT：

```sql
insert into agent_evidence_analysis_item (
    id, batch_id, source_type, source_ref, source_title, raw_content,
    metadata_json, content_hash, retrieval_rank, retrieval_score,
    relevance_score, selected, decision_reason, created_at
) values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?, ?)
```

完整 `rawContent` 写库；只对 PostgreSQL 不支持的 NUL 字符替换为 Unicode replacement
character，其他中文和 Unicode 内容原样保留。序列化失败必须回滚事务。

- [ ] **Step 4: 运行 Recorder 测试**

Run: `.\mvnw.cmd -B -Dtest=JdbcEvidenceAnalysisRecorderTest test`

Expected: 成功、DEGRADED/EMPTY 可空字段、Unicode、JSON 序列化失败和事务回滚测试全部通过。

- [ ] **Step 5: 提交 JDBC Recorder**

```powershell
git add -- src/main/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorder.java src/test/java/com/example/demoscope/common/jdbc/JdbcEvidenceAnalysisRecorderTest.java
git commit -m "feat: persist evidence analysis audit"
```

### Task 3: 装配流水线并使数据库条件覆盖证据分析

**Files:**

- Create: `src/main/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfig.java`
- Create: `src/test/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfigTest.java`
- Modify: `src/main/java/com/example/demoscope/config/database/AgentDatabaseConfig.java`
- Modify: `src/test/java/com/example/demoscope/config/database/AgentDatabaseConfigTest.java`
- Modify: `src/test/java/com/example/demoscope/controller/chat/AgentChatControllerTest.java`
- Modify: `src/test/java/com/example/demoscope/common/llm/OpenAiModelConfigTest.java`
- Modify: `src/test/java/com/example/demoscope/DemoScopeApplicationTests.java`

- [ ] **Step 1: 写启用必须 JDBC、禁用不建表和 Bean 完整性测试**

```java
@Test
void enabledAnalysisBuildsJdbcRecorderAndPipeline() {
    contextRunner
            .withPropertyValues("agentscope.evidence-analysis.enabled=true")
            .withBean(JdbcOperations.class, () -> mock(JdbcOperations.class))
            .withBean(TransactionOperations.class, this::immediateTransactions)
            .withBean(EvidenceAnalysisModel.class, () -> request -> validModelResponse())
            .run(context -> {
                assertThat(context).hasSingleBean(EvidenceAnalysisPipeline.class);
                assertThat(context).hasSingleBean(JdbcEvidenceAnalysisRecorder.class);
            });
}

@Test
void disabledAnalysisUsesNoopRecorderAndDoesNotRequireJdbc() {
    contextRunner
            .withPropertyValues("agentscope.evidence-analysis.enabled=false")
            .withBean(EvidenceAnalysisModel.class, () -> request -> validModelResponse())
            .run(context -> {
                assertThat(context).hasSingleBean(EvidenceAnalysisPipeline.class);
                assertThat(context).doesNotHaveBean(JdbcEvidenceAnalysisRecorder.class);
            });
}
```

- [ ] **Step 2: 运行并确认失败**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=EvidenceAnalysisConfigTest,AgentDatabaseConfigTest' test
```

Expected: 配置类或新的数据库条件尚不存在。

- [ ] **Step 3: 实现装配**

`EvidenceAnalysisConfig` 创建以下 Bean：

```java
EvidenceNormalizer evidenceNormalizer() { return new EvidenceNormalizer(UUID::randomUUID); }
RuleBasedEvidenceFilter ruleBasedEvidenceFilter() { return new RuleBasedEvidenceFilter(); }
EvidenceAnalysisPromptBuilder evidenceAnalysisPromptBuilder(
        ObjectMapper mapper, EvidenceAnalysisProperties p) {
    return new EvidenceAnalysisPromptBuilder(mapper, p.getMaxItemCharacters());
}
EvidenceAnalysisResponseValidator evidenceAnalysisResponseValidator(
        ObjectMapper mapper, EvidenceAnalysisProperties p) {
    return new EvidenceAnalysisResponseValidator(
            mapper, p.getMinRelevanceScore(), p.getMaxSelectedItems());
}
EvidenceResultAssembler evidenceResultAssembler(EvidenceAnalysisProperties p) {
    return new EvidenceResultAssembler(p.getMaxSelectedItems());
}
EvidencePromptRenderer evidencePromptRenderer() { return new EvidencePromptRenderer(); }
```

启用时创建 Schema Initializer、立即执行 `initializeSchema()`，再创建
`JdbcEvidenceAnalysisRecorder`。禁用时创建包私有的空 Recorder，仅让流水线产出
`DEGRADED/DISABLED`，不伪装为已持久化。

流水线 Bean 使用核心模块固定构造器：

```java
return new EvidenceAnalysisPipeline(
        model, recorder, normalizer, filter, promptBuilder, validator,
        assembler, properties.toSettings(), clock, UUID::randomUUID);
```

把 `AgentDatabaseConfig` 条件改为：

```java
@ConditionalOnExpression(
        "${agentscope.user.enabled:true} || "
        + "${agentscope.interview.enabled:false} || "
        + "${agentscope.pgvector.enabled:false} || "
        + "${agentscope.evidence-analysis.enabled:true}")
```

`AgentDatabaseConfigTest` 增加“只有 evidence-analysis=true 时仍创建 PostgreSQL Bean”的测试；
原“全部关闭”测试必须显式加入 `agentscope.evidence-analysis.enabled=false`。

不提供持久化开关、保留天数或自动清理 Bean。

- [ ] **Step 4: 隔离不需要数据库的 SpringBootTest**

在以下测试的 `@SpringBootTest(properties=...)` 增加：

```text
agentscope.evidence-analysis.enabled=false
```

- `AgentChatControllerTest`
- `OpenAiModelConfigTest`

`DemoScopeApplicationTests` 已提供 `@MockitoBean JdbcOperations`，保持分析启用并增加断言：

```java
@Autowired EvidenceAnalysisPipeline evidenceAnalysisPipeline;
assertNotNull(evidenceAnalysisPipeline);
```

- [ ] **Step 5: 运行配置和上下文测试**

Run:

```powershell
.\mvnw.cmd -B '-Dtest=EvidenceAnalysisConfigTest,AgentDatabaseConfigTest,DemoScopeApplicationTests,AgentChatControllerTest,OpenAiModelConfigTest' test
```

Expected: 所有上下文正常启动，启用证据分析时表初始化被调用，禁用时不要求 JDBC。

- [ ] **Step 6: 提交装配**

```powershell
git add -- src/main/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfig.java src/main/java/com/example/demoscope/config/database/AgentDatabaseConfig.java src/test/java/com/example/demoscope/config/evidence/EvidenceAnalysisConfigTest.java src/test/java/com/example/demoscope/config/database/AgentDatabaseConfigTest.java src/test/java/com/example/demoscope/controller/chat/AgentChatControllerTest.java src/test/java/com/example/demoscope/common/llm/OpenAiModelConfigTest.java src/test/java/com/example/demoscope/DemoScopeApplicationTests.java
git commit -m "feat: wire persistent evidence analysis"
```

## 模块验收

- [ ] 两张表和七个索引可重复初始化。
- [ ] 不存在自动删除、TTL、保留天数或清理任务。
- [ ] 批次和所有明细在一个事务中写入。
- [ ] 原始证据完整持久化，分析 Prompt 和模型响应不持久化。
- [ ] 启用证据分析时缺失 PostgreSQL 会在启动阶段明确失败。
- [ ] 运行时单次写入失败由核心流水线降级为日志，不中断回答。
- [ ] 禁用证据分析时不强制 JDBC，结果明确标记为规则降级。
- [ ] 本模块聚焦测试全部通过。
