# Workspace Agent M4 事务执行与恢复实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将已确认计划以可回滚、可启动恢复的方式写入文件系统，并在执行前再次拒绝陈旧或冲突计划。

**Architecture:** `WorkspaceExecutionBiz` 只编排事务，具体 NIO 操作由 `WorkspaceAtomicFileOperator` 完成。每次改变磁盘前先刷新 JSON 事务日志；故障时按已完成步骤逆序回滚，应用启动时由 Recovery Biz 处理残留日志。

**Tech Stack:** Java NIO `ATOMIC_MOVE`、Jackson、Spring `ApplicationRunner`、JUnit 5 故障注入。

---

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceExecutionResult.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceTransactionRecord.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceExecutionEventSink.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanExecutor.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceLockManager.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceRecoveryBiz.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceAtomicFileOperator.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceTransactionJournal.java`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceRecoveryRunner.java`
- `src/test/java/com/example/demoscope/common/workspace/WorkspaceTransactionJournalTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBizTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/WorkspaceRecoveryTest.java`

**Modify:**

- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanOperations.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceFoundationConfig.java`

### Task 1：定义事务日志格式

- [ ] **Step 1：编写失败测试**

`WorkspaceTransactionJournalTest` 验证日志往返和原子替换：

```java
@Test
void persistsAndReloadsTransactionRecord() {
    WorkspaceTransactionRecord record = samplePreparedRecord();
    journal.save(record);

    assertThat(journal.load(record.transactionId())).isEqualTo(record);
    assertThat(journal.findIncomplete())
            .extracting(WorkspaceTransactionRecord::transactionId)
            .containsExactly(record.transactionId());
}
```

增加测试：

- 临时 JSON 不完整时不覆盖最后一个有效日志。
- `COMPLETED` 日志不出现在 `findIncomplete`。
- 日志中的物理根路径与当前 YAML 根路径不一致时恢复拒绝执行。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceTransactionJournalTest test
```

预期：FAIL。

- [ ] **Step 3：实现事务模型和 Journal**

```java
public record WorkspaceTransactionRecord(
        UUID transactionId,
        UUID planId,
        String workspaceId,
        String expectedRealRoot,
        TransactionStatus status,
        List<TransactionStep> steps,
        Instant updatedAt) {

    public enum TransactionStatus {
        PREPARING, APPLYING, ROLLING_BACK, COMPLETED, ROLLED_BACK, RECOVERY_FAILED
    }
}
```

每个 `TransactionStep` 保存操作类型、源相对路径、目标相对路径、stage/backup 相对事务
路径和 `PENDING/APPLIED/ROLLED_BACK` 状态。

`WorkspaceTransactionJournal.save` 执行：

1. 序列化到 `<transactionId>.json.tmp`。
2. 强制刷新文件内容。
3. 使用 `ATOMIC_MOVE + REPLACE_EXISTING` 替换正式 JSON。
4. 强制刷新事务目录。

Journal 只接受 `transactionDir` 下的内部路径，不接受模型或客户端路径。

- [ ] **Step 4：运行 Journal 测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceTransactionJournalTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/WorkspaceTransactionRecord.java src/main/java/com/example/demoscope/common/workspace/WorkspaceTransactionJournal.java src/test/java/com/example/demoscope/common/workspace/WorkspaceTransactionJournalTest.java
git commit -m "feat: persist workspace transaction journals"
```

### Task 2：实现原子文件操作适配器

- [ ] **Step 1：编写失败测试**

在 `WorkspaceExecutionBizTest` 的 common fixture 中验证：

```java
@Test
void atomicMoveNeverFallsBackToPlainMove() {
    operator.setMoveStrategyForTest((source, target, options) -> {
        throw new AtomicMoveNotSupportedException(
                source.toString(), target.toString(), "test");
    });

    assertThatThrownBy(() -> operator.atomicMove(source, target))
            .isInstanceOfSatisfying(
                    WorkspaceException.class,
                    ex -> assertThat(ex.code())
                            .isEqualTo(WorkspaceErrorCode.ATOMIC_MOVE_UNSUPPORTED));
    assertThat(source).exists();
    assertThat(target).doesNotExist();
}
```

不要在生产类公开 `setMoveStrategyForTest`。实际实现通过包可见构造器注入
`AtomicMoveStrategy`，生产 Bean 使用 `Files::move`。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest#atomicMoveNeverFallsBackToPlainMove test
```

预期：FAIL。

- [ ] **Step 3：实现 Operator**

`WorkspaceAtomicFileOperator` 提供：

```java
public final class WorkspaceAtomicFileOperator {
    public void createDirectoriesTracked(Path directory, List<Path> created);
    public void writeStage(Path stage, byte[] content);
    public void atomicMove(Path source, Path target);
    public void deleteIfExists(Path path);
    public void deleteDirectoryIfEmpty(Path path);
    public void forceFile(Path path);
    public void forceDirectory(Path path);
}
```

`createDirectoriesTracked` 不能直接对完整路径调用一次 `Files.createDirectories`；它必须
逐段创建，并在每段创建前后通过 PathGuard 复检，防止执行期间父目录被替换成链接或
Junction。

`atomicMove` 只调用：

```java
moveStrategy.move(source, target, StandardCopyOption.ATOMIC_MOVE);
```

捕获 `AtomicMoveNotSupportedException` 后转换错误码，不能再次调用普通 `Files.move`。
目标已存在时转换为 `TARGET_CONFLICT`，不得覆盖。事务日志自身的原子更新使用独立的
内部 `replaceJournalAtomically` 方法，不能复用用户文件的 `atomicMove`。

- [ ] **Step 4：运行适配器测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest#atomicMoveNeverFallsBackToPlainMove test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/common/workspace/WorkspaceAtomicFileOperator.java src/test/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBizTest.java
git commit -m "feat: add strict atomic workspace file operations"
```

### Task 3：实现执行预检、锁和提交

- [ ] **Step 1：编写失败测试**

`WorkspaceExecutionBizTest` 覆盖：

```java
@Test
void executesConfirmedWriteAndMoveAsOneTransaction() {
    WorkspaceExecutionResult result =
            executor.execute(confirmedPlan, WorkspaceExecutionEventSink.noop());

    assertThat(result.status()).isEqualTo(WorkspacePlanStatus.COMPLETED);
    assertThat(root.resolve("falcon_index.md"))
            .hasContent("当前正式名称：Falcon");
    assertThat(root.resolve("drafts/old.md")).doesNotExist();
    assertThat(root.resolve("archive/old.md")).exists();
}
```

增加：

- 非 `CONFIRMED` 计划拒绝。
- 确认后源指纹变化返回 `STALE_PLAN`，零文件变化。
- 目标突然出现返回 `TARGET_CONFLICT`，零文件变化。
- 同一 Workspace 两次执行串行化。
- 不同 Workspace 可以并发执行。
- 超过 `executionTimeout` 后回滚。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest test
```

预期：FAIL。

- [ ] **Step 3：实现执行接口和算法**

```java
public interface WorkspacePlanExecutor {
    WorkspaceExecutionResult execute(
            WorkspacePlan confirmedPlan,
            WorkspaceExecutionEventSink eventSink);
}
```

`WorkspaceLockManager` 使用
`ConcurrentHashMap<String, ReentrantLock>`，在 `finally` 解锁并移除无人等待的锁。

`WorkspaceExecutionBiz.execute` 顺序固定：

1. 检查计划状态、版本和哈希。
2. 获取 Workspace 锁。
3. 重新解析 Workspace 和所有路径。
4. 复检全部指纹、目标存在状态和事务目录 `FileStore`。
5. 创建 `PREPARING` 日志。
6. 为所有 Write 操作生成 stage 文件；为允许覆盖的目标生成 backup 步骤。
7. 预创建父目录并记录实际新建目录。
8. 将日志切换到 `APPLYING`。
9. 每个步骤立即执行 PathGuard 和目标存在状态复检，再保存 `PENDING` 日志、原子移动、
   保存 `APPLIED`。
10. 全部成功后标记计划和事务 `COMPLETED`，清理 stage、backup 和日志。

Write stage 必须使用 `WorkspaceWriteOperation.charset()` 编码，并使用
`CodingErrorAction.REPORT`；内容无法由目标字符集表示时在任何实际变更前失败。

`WorkspacePlanOperations` 增加包级执行状态方法：

```java
WorkspacePlan beginExecution(UUID planId, long version, String planHash);
WorkspacePlan completeExecution(UUID planId);
WorkspacePlan failExecution(UUID planId, WorkspacePlanStatus terminalStatus);
```

- [ ] **Step 4：运行执行测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest test
```

预期：正常执行、陈旧计划、冲突、超时和锁用例 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/WorkspaceExecutionResult.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceExecutionEventSink.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanExecutor.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceLockManager.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBiz.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanOperations.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java src/test/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBizTest.java
git commit -m "feat: execute confirmed workspace plans"
```

### Task 4：实现逆序回滚

- [ ] **Step 1：增加故障注入测试**

在第二个变更步骤抛出异常：

```java
@Test
void rollsBackEveryAppliedStepWhenLaterStepFails() {
    Map<String, String> before = treeHashes(root);
    failingOperator.failOnAtomicMoveNumber(2);

    WorkspaceExecutionResult result =
            executor.execute(confirmedPlan, WorkspaceExecutionEventSink.noop());

    assertThat(result.status()).isEqualTo(WorkspacePlanStatus.ROLLED_BACK);
    assertThat(treeHashes(root)).isEqualTo(before);
}
```

增加覆盖目标备份恢复、已创建空目录清理、回滚自身失败产生 `ROLLBACK_FAILED` 日志。
使用测试日志 Appender 验证 `WORKSPACE_EXECUTION_*` 事件区分成功和回滚，并且不包含
写入正文或物理根路径。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest#rollsBackEveryAppliedStepWhenLaterStepFails test
```

预期：FAIL。

- [ ] **Step 3：实现回滚**

发生异常后：

1. 日志状态切换为 `ROLLING_BACK`。
2. 按 `APPLIED` 步骤逆序恢复。
3. 新写目标移回 stage 或删除。
4. backup 原子移回原目标。
5. 已移动目标原子移回源路径。
6. 逆序删除本事务创建且仍为空的目录。
7. 每个成功恢复步骤标记 `ROLLED_BACK`。
8. 全部恢复后标记事务和计划 `ROLLED_BACK`。
9. 任一步失败标记 `RECOVERY_FAILED`，保留所有日志和备份。

执行层输出结构化日志 `WORKSPACE_EXECUTION_STARTED`、
`WORKSPACE_EXECUTION_FINISHED` 和 `WORKSPACE_ROLLBACK_FINISHED`，仅记录请求 ID、
计划 ID、Workspace ID、操作数量、耗时和状态，不记录写入正文或物理根路径。

- [ ] **Step 4：运行回滚测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceExecutionBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBiz.java src/main/java/com/example/demoscope/common/workspace/WorkspaceTransactionJournal.java src/test/java/com/example/demoscope/biz/workspace/WorkspaceExecutionBizTest.java
git commit -m "feat: rollback failed workspace transactions"
```

### Task 5：实现应用启动恢复

- [ ] **Step 1：编写失败测试**

`WorkspaceRecoveryTest` 人工构造“源已移动到目标、日志仍为 APPLYING”的现场：

```java
@Test
void startupRecoveryRestoresInterruptedMove() {
    prepareInterruptedMoveAndJournal();
    recovery.recoverIncompleteTransactions();

    assertThat(root.resolve("drafts/old.md")).exists();
    assertThat(root.resolve("archive/old.md")).doesNotExist();
    assertThat(journal.findIncomplete()).isEmpty();
}
```

增加 YAML 根目录改变、Workspace 禁用、恢复目标被外部修改三种用例；这些情况必须保留
日志并返回 `RECOVERY_FAILED`，不能猜测恢复。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceRecoveryTest test
```

预期：FAIL。

- [ ] **Step 3：实现 Recovery Biz 和 Runner**

```java
public final class WorkspaceRecoveryBiz {
    public List<WorkspaceExecutionResult> recoverIncompleteTransactions() {
        return journal.findIncomplete().stream()
                .map(this::recoverOne)
                .toList();
    }
}
```

`WorkspaceRecoveryRunner` 实现 `ApplicationRunner`，仅在
`demo-scope.workspace-agent.enabled=true` 时注册。启动恢复不需要内存计划存在，以事务
日志为准；但必须验证当前 `workspaceId` 和 `expectedRealRoot` 完全匹配。

- [ ] **Step 4：运行 M4 测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceTransactionJournalTest,WorkspaceExecutionBizTest,WorkspaceRecoveryTest test
```

预期：PASS。

- [ ] **Step 5：提交模块**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/common/workspace src/main/java/com/example/demoscope/biz/workspace src/main/java/com/example/demoscope/config/workspace src/main/java/com/example/demoscope/constant/workspace src/test/java/com/example/demoscope/common/workspace src/test/java/com/example/demoscope/biz/workspace
git commit -m "feat: add recoverable workspace transactions"
```
