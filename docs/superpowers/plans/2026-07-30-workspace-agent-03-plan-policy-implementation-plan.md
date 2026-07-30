# Workspace Agent M3 计划、策略与变更工具实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将模型提出的写入和移动操作收集成有 TTL、版本和哈希的内存计划，并保证 Tool Call 阶段绝不修改磁盘。

**Architecture:** `WorkspacePlanBiz` 管理状态机，`WorkspaceEvidenceLedger` 记录只读工具的扫描覆盖和证据，`WorkspacePolicyBiz` 在冻结前执行通用校验。两个变更工具只调用 `WorkspacePlanOperations.append` 并返回 `PLANNED`。

**Tech Stack:** Java 17 records/sealed interfaces、Jackson、现有 Function Tool API、JUnit 5、`Clock`。

---

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/domain/workspace/WorkspacePlanStatus.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceOperation.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceWriteOperation.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceMoveOperation.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceEvidenceRef.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceEvidenceSnapshot.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspacePlan.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanStore.java`
- `src/main/java/com/example/demoscope/biz/workspace/InMemoryWorkspacePlanStore.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceEvidenceLedger.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanHasher.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanOperations.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePolicyBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/WriteWorkspaceFileTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/MoveWorkspaceFileTool.java`
- `src/test/java/com/example/demoscope/biz/workspace/WorkspacePlanBizTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/WorkspacePolicyBizTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/tool/WorkspaceMutationToolsTest.java`
- `src/test/java/com/example/demoscope/testsupport/workspace/WorkspaceTestFixtures.java`

**Modify:**

- `src/main/java/com/example/demoscope/biz/workspace/tool/ListWorkspaceDirectoryTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/SearchWorkspaceFilesTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/ReadWorkspaceFileTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/StatWorkspacePathTool.java`

### Task 1：定义计划和操作模型

- [ ] **Step 1：编写失败测试**

`WorkspacePlanBizTest` 先固定不可变模型：

```java
@Test
void operationCollectionsAreImmutable() {
    WorkspacePlan plan = samplePlan();
    assertThatThrownBy(() -> plan.operations().clear())
            .isInstanceOf(UnsupportedOperationException.class);
    assertThat(plan.status()).isEqualTo(WorkspacePlanStatus.COLLECTING);
}
```

增加构造器测试：空请求 ID、空 Workspace ID、空相对路径、负版本和空指纹均拒绝。
`samplePlan()` 和 `write()` 统一放入 `WorkspaceTestFixtures`，使用固定 Clock、
`workspaceId=demo`、递增版本和真实 SHA-256，后续模块不得各自复制一套不一致的计划
Builder。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest test
```

预期：FAIL，领域类型尚不存在。

- [ ] **Step 3：实现领域类型**

```java
public enum WorkspacePlanStatus {
    COLLECTING,
    INCOMPLETE,
    AWAITING_CONFIRMATION,
    CONFIRMED,
    EXECUTING,
    COMPLETED,
    REJECTED,
    EXPIRED,
    STALE,
    FAILED,
    ROLLED_BACK
}
```

```java
public sealed interface WorkspaceOperation
        permits WorkspaceWriteOperation, WorkspaceMoveOperation {
    String targetPath();
}
```

```java
public record WorkspaceWriteOperation(
        String targetPath,
        String content,
        String charset,
        WorkspaceFileFingerprint expectedTarget,
        boolean targetMustBeAbsent,
        List<WorkspaceEvidenceRef> evidence) implements WorkspaceOperation {
    public WorkspaceWriteOperation {
        content = Objects.requireNonNull(content, "content");
        charset = Objects.requireNonNull(charset, "charset");
        evidence = List.copyOf(evidence == null ? List.of() : evidence);
    }
}
```

```java
public record WorkspaceMoveOperation(
        String sourcePath,
        String targetPath,
        WorkspaceFileFingerprint expectedSource) implements WorkspaceOperation {}
```

`WorkspacePlan` 使用 record，构造器对 operations、fingerprints 和 warnings 执行防御复制；
`planHash` 在 `COLLECTING` 状态允许为空，冻结后必须非空。

- [ ] **Step 4：运行模型测试**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest test
```

预期：不可变性和构造器测试 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace src/test/java/com/example/demoscope/biz/workspace/WorkspacePlanBizTest.java src/test/java/com/example/demoscope/testsupport/workspace/WorkspaceTestFixtures.java
git commit -m "feat: define workspace change plans"
```

### Task 2：实现内存计划状态机和 TTL

- [ ] **Step 1：补充失败测试**

使用固定 `Clock` 测试：

```java
@Test
void freezesConfirmsAndRejectsOnlyExpectedVersion() {
    WorkspacePlan created = plans.create("request-1", "demo", "write index");
    plans.append("request-1", write("falcon_index.md", "content"));
    WorkspacePlan frozen = plans.freeze("request-1");

    assertThat(frozen.status())
            .isEqualTo(WorkspacePlanStatus.AWAITING_CONFIRMATION);
    assertThat(frozen.planHash()).hasSize(64);
    assertThatThrownBy(() ->
            plans.confirm(frozen.planId(), frozen.version() - 1, frozen.planHash()))
            .matches(this::isVersionMismatch);
    assertThat(plans.confirm(
            frozen.planId(), frozen.version(), frozen.planHash()).status())
            .isEqualTo(WorkspacePlanStatus.CONFIRMED);
}
```

增加：过期计划转为 `EXPIRED`、确认后不能 append、拒绝后不能确认、同一 request ID 不能
创建两个活动计划。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest test
```

预期：FAIL。

- [ ] **Step 3：实现 Store、Hasher 和 Biz**

```java
public interface WorkspacePlanOperations {
    WorkspacePlan create(String requestId, String workspaceId, String instruction);
    WorkspacePlan append(String requestId, WorkspaceOperation operation);
    WorkspacePlan freeze(String requestId);
    WorkspacePlan markIncomplete(String requestId, String reason);
    void discard(String requestId);
    WorkspacePlan confirm(UUID planId, long version, String planHash);
    WorkspacePlan reject(UUID planId, long version);
    WorkspacePlan require(UUID planId);
}
```

`InMemoryWorkspacePlanStore` 同时维护 `requestId -> planId` 和 `planId -> plan` 两个
`ConcurrentHashMap`。所有状态迁移通过 `compute` 原子完成。

`WorkspacePlanHasher` 对以下值进行规范 JSON 序列化并计算 SHA-256：

```text
planId, version, workspaceId, instruction, ordered operations,
ordered fingerprints, coverage-complete
```

不能把创建时间、过期时间和当前状态放入哈希，否则状态迁移会改变用户已确认内容。
`markIncomplete` 只能把 `COLLECTING` 转为 `INCOMPLETE`，保存明确原因，并禁止确认。
`discard` 只用于删除没有变更操作的 COLLECTING 计划及其 request ID 索引。

- [ ] **Step 4：运行状态机测试**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanStore.java src/main/java/com/example/demoscope/biz/workspace/InMemoryWorkspacePlanStore.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanHasher.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanOperations.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java src/test/java/com/example/demoscope/biz/workspace/WorkspacePlanBizTest.java
git commit -m "feat: manage workspace plan lifecycle"
```

### Task 3：记录读取覆盖和证据

- [ ] **Step 1：编写失败测试**

```java
@Test
void openSearchCursorPreventsCompleteCoverage() {
    ledger.start("request-1");
    ledger.recordSearchPage("request-1", "Project Falcon", "cursor-2", true, matches);
    assertThat(ledger.snapshot("request-1").complete()).isFalse();

    ledger.recordSearchPage("request-1", "Project Falcon", null, false, lastMatches);
    assertThat(ledger.snapshot("request-1").complete()).isTrue();
}
```

验证证据只保存路径、行号、有限片段、文件日期候选和指纹，不保存完整文件。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest#openSearchCursorPreventsCompleteCoverage test
```

预期：FAIL。

- [ ] **Step 3：实现 Ledger 并接入四个只读工具**

`WorkspaceEvidenceLedger` 以 `ToolCallContext.conversationId()` 作为 request ID：

```java
public interface WorkspaceEvidenceLedger {
    void start(String requestId);
    void recordList(String requestId, WorkspaceDirectoryPage page);
    void recordSearch(String requestId, String query, WorkspaceSearchPage page);
    void recordRead(String requestId, WorkspaceReadChunk chunk);
    void recordStat(String requestId, WorkspacePathStat stat);
    WorkspaceEvidenceSnapshot snapshot(String requestId);
    void remove(String requestId);
}
```

`WorkspaceEvidenceSnapshot` 是不可变 record，包含 `complete`、已完成搜索条件、
尚未完成的游标、有限 Evidence Ref 和跳过警告；不得包含全文或打开的 Reader。

修改四个只读工具，在返回成功结果前记录对应页。`ToolCallContext.unknown()` 或没有活动
request ID 时使用 No-op，不影响 chat/interview 的现有工具。

- [ ] **Step 4：运行读取和账本测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadToolsTest,WorkspacePlanBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/workspace/WorkspaceEvidenceLedger.java src/main/java/com/example/demoscope/biz/workspace/tool src/main/java/com/example/demoscope/domain/workspace/WorkspaceEvidenceRef.java src/test/java/com/example/demoscope/biz/workspace
git commit -m "feat: track workspace read evidence"
```

### Task 4：实现通用计划策略

- [ ] **Step 1：编写失败测试**

`WorkspacePolicyBizTest` 覆盖：

- 操作数超过配置上限。
- 两个操作写同一目标。
- 移动源位于 Workspace 外或目标越界。
- 写入目标已存在但没有匹配指纹。
- 移动源指纹与计划不一致。
- 搜索仍有 `hasMore=true` 时，要求完整扫描的计划不能冻结。

```java
@Test
void rejectsDuplicateTargetsAsWholePlan() {
    WorkspacePlan plan = planWith(
            write("same.txt", "one"),
            write("same.txt", "two"));
    assertThatThrownBy(() -> policy.validateForFreeze(plan))
            .isInstanceOfSatisfying(
                    WorkspaceException.class,
                    ex -> assertThat(ex.code())
                            .isEqualTo(WorkspaceErrorCode.PLAN_POLICY_REJECTED));
}
```

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePolicyBizTest test
```

预期：FAIL。

- [ ] **Step 3：实现策略**

`WorkspacePolicyBiz.validateForFreeze` 固定执行：

1. 解析 Workspace。
2. 检查操作数量、空操作和重复源/目标。
3. 使用 PathGuard 校验每个源和目标。
4. 后端重新采集指纹，不信任 Tool 参数提供的值。
5. 比较调用方提供的预期指纹；不匹配即拒绝。
6. 对要求完整扫描的计划检查 Evidence Ledger。
7. 将后端指纹和覆盖快照写入冻结计划。

策略返回新的不可变计划，不原地修改输入对象。

- [ ] **Step 4：运行策略测试**

```powershell
.\mvnw.cmd -Dtest=WorkspacePolicyBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/workspace/WorkspacePolicyBiz.java src/test/java/com/example/demoscope/biz/workspace/WorkspacePolicyBizTest.java
git commit -m "feat: validate workspace change plans"
```

### Task 5：实现 Write 和 Move 计划型工具

- [ ] **Step 1：编写失败测试**

`WorkspaceMutationToolsTest` 在 `@TempDir` 中保存执行前目录哈希：

```java
@Test
void writeToolPlansWithoutTouchingDisk() {
    Map<String, String> before = treeHashes(root);
    ToolCallResult result = writeTool.execute(
            arguments("""
                    {
                      "path":"falcon_index.md",
                      "content":"当前正式名称：Falcon",
                      "charset":"UTF-8",
                      "targetMustBeAbsent":true,
                      "evidence":[]
                    }
                    """),
            workspaceContext("request-1", "demo"));

    assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
    assertThat(result.payload()).containsEntry("operationStatus", "PLANNED");
    assertThat(treeHashes(root)).isEqualTo(before);
}
```

`moveToolPlansWithoutTouchingDisk` 对源文件和目标目录执行同样断言。
`WorkspaceTestFixtures.treeHashes(Path)` 使用 `Files.walk` 排序生成相对路径到 SHA-256
的不可变 Map，目录值固定为 `<DIRECTORY>`；`arguments(String)` 使用项目 ObjectMapper
创建 `ToolCallArguments`；`workspaceContext` 固定使用 `businessType=WORKSPACE`。

- [ ] **Step 2：运行工具测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceMutationToolsTest test
```

预期：FAIL。

- [ ] **Step 3：实现工具**

Write JSON Schema 只允许：

```json
{
  "path": "relative/path",
  "content": "complete target content",
  "targetMustBeAbsent": true,
  "expectedSha256": null,
  "evidence": [
    {"path": "source.md", "line": 12, "quote": "bounded quote"}
  ]
}
```

Move JSON Schema 只允许：

```json
{
  "source": "drafts/a.md",
  "target": "archive/a.md",
  "expectedSha256": "UPPERCASE_HEX"
}
```

工具只调用 `plans.append(context.conversationId(), operation)`；不注入 Gateway，也不持有
`Path` 或文件句柄。成功 payload 返回 `planId`、新版本、操作序号和
`operationStatus=PLANNED`。

`charset` 对新文件默认 UTF-8；覆盖已有文本时，未显式提交 charset 就由后端填入探测到
的原字符集。无法识别原字符集时拒绝计划。

- [ ] **Step 4：运行 M3 测试**

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest,WorkspacePolicyBizTest,WorkspaceMutationToolsTest,WorkspaceReadToolsTest test
```

预期：PASS，且临时目录哈希无变化。

- [ ] **Step 5：提交模块**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/biz/workspace src/main/java/com/example/demoscope/constant/workspace src/test/java/com/example/demoscope/biz/workspace src/test/java/com/example/demoscope/testsupport/workspace
git commit -m "feat: add confirmed workspace change plans"
```
