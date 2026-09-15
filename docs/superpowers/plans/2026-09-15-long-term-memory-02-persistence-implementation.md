# 长期记忆更新模块 02：PostgreSQL 存储与 Outbox 实施计划

> **执行要求：** 逐 任务 使用 `superpowers:subagent-driven-development` 或 `superpowers:executing-plans`；每步先写失败测试，再实现、复测并提交。

**目标：** 建立五张新表和事务性 JDBC 端口，实现加密入队、任务领取/恢复、当前值与永久版本/审计的原子更新、敏感候选确认存储及隔离查询。

**架构：** Outbox 领取是短事务；外部模型不在事务中。任务处理末端通过 `TransactionOperations`、排序 advisory lock 与唯一约束一次提交全部候选和任务终态。普通记忆以 pgvector 查询，敏感记忆不参加自动召回。

**技术栈：** Spring JDBC、现有 `JdbcOperations/TransactionOperations`、PostgreSQL 及 pgvector、JUnit 5、Mockito、独立 PostgreSQL 测试库。

---

## 模块文件图

| 文件 | 职责 |
| --- | --- |
| 新建 `src/main/resources/memory-schema.sql` | 创建五张新表、约束和索引；不包含旧表 `DROP`。 |
| 新建 `src/main/java/com/example/demoscope/config/memory/MemoryDatabaseConfig.java` | 仅在新长期记忆开关开启时执行新表创建脚本并装配 JDBC 端口。 |
| 修改 `src/main/java/com/example/demoscope/config/database/AgentDatabaseConfig.java` | 数据库 Bean 条件加入新长期记忆开关，不影响用户和证据数据库。 |
| 新建 `src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryOutboxRepository.java` | 幂等插入、领取、租约恢复、重试/死信与终态清除载荷。 |
| 新建 `src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryCurrentRepository.java` | 当前值的锁后查询、UPSERT 和只读普通记忆召回。 |
| 新建 `src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryAuditRepository.java` | 初始/确认审计与版本只追加。 |
| 新建 `src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryConfirmationRepository.java` | 加密待确认候选和状态竞争。 |
| 新建 `src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryTransactionWriter.java` | 锁、再次读取、裁决和五表原子写入。 |
| 新建 `src/main/java/com/example/demoscope/domain/memory/MemoryJobDecisionInput.java`、`MemoryPreparedCandidate.java`、`MemoryRejectedCandidate.java`、`MemoryUpdateJob.java` | JDBC 与 Worker 共用的有效/拒绝候选输入、索引和任务元数据。 |
| 测试 | 同包 `MemorySchemaTest`、`JdbcMemoryOutboxRepositoryTest`、`JdbcMemoryTransactionWriterTest`、`JdbcMemoryConfirmationRepositoryTest`、`JdbcMemoryQueryTest`、`MemoryPostgresIntegrationTest`。 |

## 任务 1：新建五表与装配校验

**文件：** 新建 `memory-schema.sql`、`MemoryDatabaseConfig.java`、`MemorySchemaTest.java`，修改 `AgentDatabaseConfig.java`。

- [ ] **步骤 1：写失败测试。** 读取 SQL 文件，断言五张表存在、`agent_memory_current` 有四列唯一键、版本和审计有独立唯一键，脚本无 `drop table`，配置关闭时不执行 SQL，启用且 embedding 维度非 1024 时启动拒绝。

```java
String sql = java.nio.file.Files.readString(
        java.nio.file.Path.of("src/main/resources/memory-schema.sql"));
assertTrue(sql.contains("create table if not exists agent_memory_current"));
assertTrue(sql.contains("create table if not exists agent_memory_version"));
assertTrue(sql.contains("create table if not exists agent_memory_update_outbox"));
assertTrue(sql.contains("create table if not exists agent_memory_update_audit"));
assertTrue(sql.contains("create table if not exists agent_memory_pending_confirmation"));
assertFalse(sql.toLowerCase(java.util.Locale.ROOT).contains("drop table"));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemorySchemaTest" test`，预期文件不存在或断言失败。
- [ ] **步骤 3：写完整新表脚本。** 使用下列键、类型与约束；所有时间为 `timestamptz`。版本、审计不设计自动清理字段。`embedding` 只供普通记忆使用，允许敏感项为 `NULL`：

```sql
create extension if not exists vector;
create table if not exists agent_memory_current (
    id uuid primary key, user_id text not null, scope_type text not null,
    scope_id text not null, memory_key text not null, category text not null,
    value_text text, value_ciphertext text, normalized_value text,
    normalized_hash text not null, status text not null,
    risk_level text not null, source_level text not null,
    confidence double precision not null check (confidence between 0 and 1),
    version_no bigint not null check (version_no > 0),
    observation_count bigint not null default 1,
    last_observed_at timestamptz not null,
    source_request_id text not null, source_request_at timestamptz not null,
    source_conversation_id text not null, source_business_type text not null,
    source_business_id text not null, embedding vector(1024),
    created_at timestamptz not null, updated_at timestamptz not null,
    unique (user_id, scope_type, scope_id, memory_key),
    check ((risk_level = 'NORMAL' and value_text is not null
            and normalized_value is not null and embedding is not null)
        or (risk_level = 'HIGH_RISK' and value_ciphertext is not null
            and value_text is null and normalized_value is null
            and embedding is null))
);
create table if not exists agent_memory_version (
    id uuid primary key, memory_id uuid not null references agent_memory_current(id),
    version_no bigint not null, action text not null, before_text text,
    after_text text, before_ciphertext text, after_ciphertext text,
    before_status text, after_status text not null,
    source_level text not null, source_request_id text not null,
    source_request_at timestamptz not null, decision_reason text not null,
    created_at timestamptz not null, unique (memory_id, version_no)
);
create table if not exists agent_memory_update_outbox (
    id uuid primary key, user_id text not null, business_type text not null,
    business_id text not null, request_id text not null,
    event_type text not null, request_at timestamptz not null,
    payload_ciphertext text, payload_hash text not null,
    status text not null, attempts integer not null default 0,
    lease_until timestamptz, next_retry_at timestamptz,
    last_error_code text, result_code text,
    created_at timestamptz not null, updated_at timestamptz not null,
    unique (user_id, business_type, business_id, request_id, event_type)
);
create table if not exists agent_memory_update_audit (
    id uuid primary key, job_id uuid not null references agent_memory_update_outbox(id),
    candidate_index integer not null, decision_phase text not null,
    user_id text not null, scope_type text, scope_id text, memory_key text,
    source_level text, risk_level text, action text not null,
    result text not null, reason text not null, request_id text not null,
    old_version_no bigint, new_version_no bigint,
    before_text text, after_text text, masked_preview text,
    forbidden_hmac text, created_at timestamptz not null,
    unique (job_id, candidate_index, decision_phase)
);
create table if not exists agent_memory_pending_confirmation (
    id uuid primary key, job_id uuid not null references agent_memory_update_outbox(id),
    candidate_index integer not null, user_id text not null,
    scope_type text not null, scope_id text not null, memory_key text not null,
    category text not null, source_level text not null,
    confidence double precision not null check (confidence between 0 and 1),
    source_request_id text not null, source_request_at timestamptz not null,
    source_conversation_id text not null, source_business_type text not null,
    source_business_id text not null,
    value_hmac text not null, value_ciphertext text,
    masked_preview text not null, status text not null,
    expires_at timestamptz not null, created_at timestamptz not null,
    updated_at timestamptz not null,
    unique (job_id, candidate_index)
);
create index if not exists agent_memory_outbox_due_idx
    on agent_memory_update_outbox (status, next_retry_at, lease_until);
create index if not exists agent_memory_current_user_idx
    on agent_memory_current (user_id, scope_type, scope_id, status, risk_level);
create index if not exists agent_memory_confirmation_user_idx
    on agent_memory_pending_confirmation (user_id, status, expires_at);
```

敏感记录的 `normalized_hash` 为 HMAC，`normalized_value` 必须为 `NULL`；普通记录保留规范化值供 `NO_CHANGE` 比较。确认事务须比较 HMAC，不能为了比较解密后把敏感值写入明文字段。脚本由现有 `ScriptUtils.executeSqlScript` 加载，仅用于新表。`MemoryDatabaseConfig` 在启用时校验加密密钥和 embedding 维度 `1024`，并注入 `JdbcOperations/TransactionOperations`；关闭时没有新 Repository/Worker Bean。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: create memory update schema`。

## 任务 2：幂等入队、租约与重试状态

**文件：** 新建 `JdbcMemoryOutboxRepository.java`、`MemoryUpdateJob.java`、`JdbcMemoryOutboxRepositoryTest.java`。

- [ ] **步骤 1：写失败测试。** 同一 `(user,business,businessId,requestId,eventType)` 提交两次只得到同一任务 ID；不同用户不能共享任务；领取只返回到期 `PENDING/RETRY` 或租约已过期 `PROCESSING`；终态清空密文；重试在 5 次后进入 `DEAD`。

```java
java.util.UUID first = outbox.enqueue(request, cipher.seal("payload"),
        cipher.fingerprint("payload"));
java.util.UUID second = outbox.enqueue(request, cipher.seal("payload"),
        cipher.fingerprint("payload"));
assertEquals(first, second);
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=JdbcMemoryOutboxRepositoryTest" test`，预期编译失败。
- [ ] **步骤 3：实现 SQL 领取。** 幂等插入使用唯一键 `ON CONFLICT DO NOTHING` 后按完整幂等键查询 ID；不能覆盖已有任务载荷。领取一次返回最多 `batchSize` 个任务，并在同一 SQL 中设置 `PROCESSING/attempts+1/lease_until`：

```sql
with due as (
    select id from agent_memory_update_outbox
    where (status in ('PENDING','RETRY') and
           (next_retry_at is null or next_retry_at <= ?))
       or (status = 'PROCESSING' and lease_until <= ?)
    order by created_at, id
    for update skip locked
    limit ?
)
update agent_memory_update_outbox job
set status = 'PROCESSING', attempts = attempts + 1,
    lease_until = ?, updated_at = ?
from due where job.id = due.id
returning job.*;
```

`retry(jobId,claimedAttempts,nextRetryAt,errorCode)` 清除租约、设 `RETRY`；`dead(jobId,claimedAttempts,errorCode)` 清除租约和密文；`complete(jobId,claimedAttempts,resultCode)` 清除租约和密文并设 `COMPLETED`。三种转换必须带 `where id=? and status='PROCESSING' and attempts=?`，受影响行数必须为 1；`MemoryUpdateJob` 保存领取后的 `attempts`，旧 Worker 不得回写新租约。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: persist memory outbox jobs`。

## 任务 3：当前值、版本、审计和多候选事务

**文件：** 新建 `src/main/java/com/example/demoscope/domain/memory/MemoryJobDecisionInput.java`、`MemoryPreparedCandidate.java`、`MemoryRejectedCandidate.java`，`src/main/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryCurrentRepository.java`、`JdbcMemoryAuditRepository.java`、`JdbcMemoryTransactionWriter.java` 和 `src/test/java/com/example/demoscope/common/jdbc/memory/JdbcMemoryTransactionWriterTest.java`。

- [ ] **步骤 1：写失败测试。** 两候选中第二条审计写入失败时当前值、版本和首条审计全部回滚，Outbox 不变为 `COMPLETED`；同值仅观察次数增长；用户明确遗忘生成 `INACTIVE` 新版本；多候选按身份排序获取锁；低级来源拒绝只写审计不改当前值；单项非法候选只写索引、错误码和安全摘要审计，其他合法候选照常提交。

```java
assertThrows(RuntimeException.class, () -> writer.completeJob(job, java.util.List.of(
        prepared("project.java_version", "21"),
        prepared("preference.answer_style", "简洁"))));
assertEquals("PROCESSING", outbox.status(job.id()));
assertEquals(0, current.countForUser(job.userId()));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=JdbcMemoryTransactionWriterTest" test`，预期编译失败。
- [ ] **步骤 3：实现事务写入。** `MemoryJobDecisionInput` 是 sealed 接口；合法的 `MemoryPreparedCandidate` 包含 `candidateIndex/identity/candidate/sourceLevel/riskLevel/normalizedValue/valueHmac/embedding/maskedPreview`，非法单项为 `MemoryRejectedCandidate(candidateIndex,reasonCode,safeFingerprint)`，不携带原文。`completeJob(MemoryUpdateJob job, List<MemoryJobDecisionInput> inputs)` 在一个 `TransactionOperations.execute` 中执行以下固定序列：

```text
select Outbox for update，核对 status=PROCESSING 和 attempts=job.attempts，否则回滚
按 (userId,scopeType,scopeId,memoryKey) 排序并去重锁集合
对每个 identity 调用 select pg_advisory_xact_lock(hashtextextended(?, 0))
按候选索引处理：合法项重新读取当前值并调用 MemoryConflictResolverBiz；非法项只写 INITIAL/REJECTED 审计
CREATE/REPLACE/DEACTIVATE/REACTIVATE -> 写当前值和一条新版本
NO_CHANGE -> 只增加 observation_count/last_observed_at
REJECT/FORBIDDEN -> 不改当前值
每候选写 INITIAL 审计；HIGH_RISK 写加密确认项
最后调用 outbox.complete(job.id(), job.attempts(), resultCode)，检查影响 1 行
```

锁参数用完整身份序列化值，绝不拼入 SQL。`CREATE` 依赖身份唯一键，`REPLACE` 依赖版本唯一键；事务失败全部回滚。确认项的初始审计结果为 `HIGH_RISK_PENDING`，用户后续处理时另写 `CONFIRMATION` 审计。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: atomically version memory updates`。

## 任务 4：高风险确认存储与普通记忆查询

**文件：** 新建 `JdbcMemoryConfirmationRepository.java`、`JdbcMemoryConfirmationRepositoryTest.java`、`JdbcMemoryQueryTest.java`，修改 `JdbcMemoryCurrentRepository.java`。

- [ ] **步骤 1：写失败测试。** 待确认列表只返回当前 `userId` 的未过期项和脱敏预览，不返回密文；确认/拒绝必须匹配用户和 `PENDING` 状态；过期清除密文；普通记忆向量查询必须包含用户、允许作用域、`ACTIVE`、`NORMAL` 和 `embedding is not null`，确认后的敏感值不召回。

```java
assertEquals(java.util.List.of(), confirmations.pendingForUser("other-user", now));
assertFalse(current.findRelevant("u1", scopes, semanticQuery).stream()
        .anyMatch(memory -> memory.text().contains("身份证")));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=JdbcMemoryConfirmationRepositoryTest,JdbcMemoryQueryTest" test`，预期编译或断言失败。
- [ ] **步骤 3：实现查询与状态竞争。** 查询使用参数化 SQL，不在 Java 中先检索全用户再过滤：

```sql
select id, user_id, category, value_text, source_conversation_id,
       confidence, created_at, updated_at,
       1 - (embedding <=> ?::vector) as similarity
from agent_memory_current
where user_id = ? and status = 'ACTIVE' and risk_level = 'NORMAL'
  and embedding is not null and
  ((scope_type = 'USER' and scope_id = '_') or
   (scope_type = 'BUSINESS' and scope_id = ?) or
   (scope_type = 'PROFILE' and scope_id = ?) or
   (scope_type = 'PROJECT' and scope_id = ?))
order by embedding <=> ?::vector
limit ?;
```

`claimConfirmation(id,userId,now,decision)` 用 `where id=? and user_id=? and status='PENDING' and expires_at>?` 的单条更新竞争状态，返回受影响行数；失败映射为不存在、已处理或已过期。终态清除 `value_ciphertext`，写 `CONFIRMATION` 审计，绝不把待确认原值发给 Controller。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: isolate memory query and confirmations`。

## 任务 5：真实 PostgreSQL 事务和并发验证

**文件：** 新建 `MemoryPostgresIntegrationTest.java`，修改上述 JDBC 实现中被测试暴露的问题。

- [ ] **步骤 1：写集成测试。** 仅使用专用测试库 `AGENTSCOPE_TEST_DATABASE_URL`，按测试运行 ID 创建独立 schema；检查 `CREATE -> REPLACE -> DEACTIVATE` 版本号 `1/2/3`、同键并发只保留一个当前值、Outbox 租约过期重领、旧 Worker 的 `attempts` 不能提交或死信新租约、第二候选失败时全事务回滚、同用户两个作用域互不覆盖，以及任务载荷清除后待确认项仍有完整来源字段。测试末只清理本测试 schema，不触碰旧业务表。
- [ ] **步骤 2：运行集成测试。** 设置 `AGENTSCOPE_TEST_DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/agentscope_test` 和测试账号后运行 `.\mvnw.cmd -B "-Dtest=MemoryPostgresIntegrationTest" test`；预期首次失败在具体 SQL/事务断言，不允许跳过并声称已验证真实并发。
- [ ] **步骤 3：使实现满足测试。** 真实库测试发现的 SQL 类型、锁和事务问题只改 JDBC 模块；不得在业务层添加内存锁代替 PostgreSQL 锁。
- [ ] **步骤 4：复测并提交。** 同一命令预期 `BUILD SUCCESS` 且所有数据库断言通过；提交 `test: verify memory transactions on postgres`。

## 模块验收

- [ ] 运行 `.\mvnw.cmd -B "-Dtest=MemorySchemaTest,JdbcMemoryOutboxRepositoryTest,JdbcMemoryTransactionWriterTest,JdbcMemoryConfirmationRepositoryTest,JdbcMemoryQueryTest,MemoryPostgresIntegrationTest" test`，预期 `BUILD SUCCESS`。
- [ ] 逐表确认 `value_ciphertext`、审计脱敏、终态清除载荷和 `NORMAL` 召回过滤；检查 `memory-schema.sql` 无旧表 `DROP`。
- [ ] 检查 `git diff --check` 和 staged diff，只提交本模块文件；交接给 [模块 03](2026-09-15-long-term-memory-03-workflow-implementation.md)。
