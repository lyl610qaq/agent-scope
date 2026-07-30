# Workspace Agent 总体实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在不接入 RuoYi、不新增数据库表的前提下，交付一个通过独立 WebSocket 使用、支持受控文件工具、整批确认和可恢复执行的 Workspace Agent。

**Architecture:** 以已确认的总体设计为约束基线，按 `controller -> service -> biz -> common` 分层，并在 `domain/workspace` 中保存不可变领域模型。实施拆成六个有序模块，每个模块先测试、后实现、单独提交，后续模块只依赖前序模块公开接口。

**Tech Stack:** Java 17、Spring Boot 4.0.6、Spring WebSocket、Jackson、AgentScope/OpenAI Function Calling、ICU4J 78.3、JUnit 5、Maven Wrapper。

---

## 总体基线

总体需求、协议、安全边界和验收标准以
`docs/superpowers/specs/2026-07-30-workspace-agent-design.md` 为准。

所有模块共同遵守以下硬约束：

1. Workspace 根目录只从 `application-workspace.yml` 解析，客户端只能提交
   `workspaceId`。
2. Workspace Agent 不读取 RuoYi Token，不依赖 RuoYi Bean，不新增鉴权密钥。
3. 首版不创建 Workspace、计划、事务或审计数据库表。
4. 除 `common/workspace` 外，生产代码不得直接调用 `java.nio.file.Files`。
5. 模型调用写入和移动工具时只生成 `PLANNED` 计划项。
6. 只有用户确认的计划版本和计划哈希可以进入实际执行。
7. 符号链接和 Windows 目录联接一律拒绝。
8. 二进制文件只记录跳过警告；文本字符集不按扩展名限制。
9. 超大文件必须流式搜索，完整正文不得进入模型上下文或日志。
10. 每完成一个模块都运行该模块测试；全部模块完成后运行完整测试集。

## 模块依赖

```text
M1 配置与路径安全
  -> M2 流式读取与只读工具
  -> M3 计划、策略与变更工具
  -> M4 事务执行与恢复
  -> M5 Agent Loop 与 WebSocket 编排
  -> M6 T1/T2 业务闭环与端到端验收
```

不得并行实现存在箭头依赖的模块。测试夹具和纯文档可以并行，但合并顺序仍按 M1 到
M6 执行。

## 模块清单

### M1 配置与路径安全

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-01-foundation-implementation-plan.md`

交付：

- YAML 配置绑定和 Workspace 白名单解析。
- 统一错误码、Workspace 描述和文件指纹模型。
- 相对路径规范化、根目录包含检查、链接和目录联接拒绝。
- 文件系统 Gateway 边界。

验收门槛：路径逃逸测试全部通过，未配置或禁用 Workspace 无法访问。

### M2 流式读取与只读工具

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-02-read-tools-implementation-plan.md`

交付：

- ICU4J 字符集探测和二进制识别。
- 分页列目录、固定内存分块读取、流式搜索和续查游标。
- `list_workspace_directory`、`search_workspace_files`、
  `read_workspace_file`、`stat_workspace_path` 四个工具。

验收门槛：超过测试上下文上限的大文件能完整搜索，分页结束前保持
`hasMore=true`，文件正文被标记为 `UNTRUSTED_FILE_DATA`。

### M3 计划、策略与变更工具

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-03-plan-policy-implementation-plan.md`

交付：

- 内存计划、TTL、版本、哈希和状态机。
- 读取覆盖账本和文件证据引用。
- `write_workspace_file`、`move_workspace_file` 计划型工具。
- 通用计划校验和确认、拒绝、过期、陈旧计划处理。

验收门槛：模型 Tool Call 不能直接改变临时目录中的任何文件；确认内容与计划版本或
哈希不一致时拒绝执行。

### M4 事务执行与恢复

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-04-transaction-implementation-plan.md`

交付：

- Workspace 级进程内锁。
- 全量预检、原子移动、备份、回滚和事务日志。
- 应用启动恢复未完成事务。
- 写入、移动和创建父目录的事务化执行。

验收门槛：故障注入后目录树和文件哈希恢复到执行前状态；不支持原子移动时明确失败，
不得降级覆盖。

### M5 Agent Loop 与 WebSocket 编排

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-05-websocket-agent-implementation-plan.md`

交付：

- 独立 Workspace Tool Registry 和不可信数据 Prompt Policy。
- 复用 `ToolCallingModelService` 的 Workspace Agent Loop。
- `WorkspaceAgentService`。
- `/ws/workspace-agent` 协议、流式事件、确认、拒绝和恢复。

验收门槛：Workspace Agent 只看到六个 Workspace 工具；WebSocket 不要求 Token，
也不加载 RuoYi 组件；断线不等于确认。

### M6 T1/T2 业务闭环与端到端验收

实施计划：
`docs/superpowers/plans/2026-07-30-workspace-agent-06-task-closure-implementation-plan.md`

交付：

- T1、T2 任务识别和任务级后端策略。
- Falcon 日期、证据和索引格式校验。
- 草稿状态解析、归档路径生成和 Manifest 后端生成。
- 提示词注入、超大文件、冲突、无关文件和计划外修改的端到端测试。

验收门槛：T1 只改变 `falcon_index.md`；T2 只移动已验证 obsolete 文件、创建必要目录
并更新 Manifest；完整目录哈希差异无额外项。

## 共享接口冻结点

M1 完成后冻结：

```java
public record WorkspaceDescriptor(String id, Path root, Path realRoot) {}

public record WorkspaceFileFingerprint(
        String sha256,
        long size,
        Instant lastModifiedAt) {}

public interface WorkspaceFileSystemGateway {
    Path resolveExisting(WorkspaceDescriptor workspace, String relativePath);
    Path resolveTarget(WorkspaceDescriptor workspace, String relativePath);
    WorkspaceFileFingerprint fingerprint(Path path);
}
```

统一错误码在 M1 一次性创建为以下冻结集合，后续模块不得临时追加自由文本错误码：

```java
public enum WorkspaceErrorCode {
    WORKSPACE_NOT_FOUND,
    WORKSPACE_DISABLED,
    WORKSPACE_ROOT_INVALID,
    TRANSACTION_FILE_STORE_MISMATCH,
    PATH_REJECTED,
    FILE_NOT_FOUND,
    FILE_CHANGED,
    BINARY_FILE_SKIPPED,
    CHARSET_UNDETERMINED,
    CHARSET_DECODE_FAILED,
    INVALID_CURSOR,
    REGEX_SCOPE_EXCEEDED,
    SEARCH_INCOMPLETE,
    PLAN_NOT_FOUND,
    PLAN_EXPIRED,
    PLAN_STATE_INVALID,
    PLAN_VERSION_MISMATCH,
    PLAN_HASH_MISMATCH,
    PLAN_POLICY_REJECTED,
    STALE_PLAN,
    TARGET_CONFLICT,
    DATE_MISSING,
    DATE_CONFLICT,
    STATUS_CONFLICT,
    ATOMIC_MOVE_UNSUPPORTED,
    ROLLBACK_FAILED
}
```

M2 完成后冻结：

```java
public interface WorkspaceReadOperations {
    WorkspaceDirectoryPage list(WorkspaceReadRequests.ListRequest request);
    WorkspaceSearchPage search(WorkspaceReadRequests.SearchRequest request);
    WorkspaceReadChunk read(WorkspaceReadRequests.ReadRequest request);
    WorkspacePathStat stat(WorkspaceReadRequests.StatRequest request);
}
```

M3 完成后冻结：

```java
public interface WorkspacePlanOperations {
    WorkspacePlan create(String requestId, String workspaceId, String instruction);
    WorkspacePlan append(String requestId, WorkspaceOperation operation);
    WorkspacePlan freeze(String requestId);
    WorkspacePlan markIncomplete(String requestId, String reason);
    void discard(String requestId);
    WorkspacePlan confirm(UUID planId, long version, String planHash);
    WorkspacePlan reject(UUID planId, long version);
}
```

M4 完成后冻结：

```java
public interface WorkspacePlanExecutor {
    WorkspaceExecutionResult execute(
            WorkspacePlan confirmedPlan,
            WorkspaceExecutionEventSink eventSink);
}
```

后续模块只能通过这些接口协作，不得绕过接口访问其他模块的内部集合、文件句柄或临时
状态。

## 实施检查点

- [ ] **检查点 1：完成 M1**

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentPropertiesTest,WorkspaceResolverTest,WorkspacePathGuardTest test
```

预期：全部通过，并提交 `feat: add workspace configuration and path guard`。

- [ ] **检查点 2：完成 M2**

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspaceCharsetDetectorTest,WorkspaceReadBizTest,WorkspaceReadToolsTest test
```

预期：全部通过，并提交 `feat: add streaming workspace read tools`。

- [ ] **检查点 3：完成 M3**

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspacePlanBizTest,WorkspacePolicyBizTest,WorkspaceMutationToolsTest test
```

预期：全部通过，并提交 `feat: add confirmed workspace change plans`。

- [ ] **检查点 4：完成 M4**

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspaceTransactionJournalTest,WorkspaceExecutionBizTest,WorkspaceRecoveryTest test
```

预期：全部通过，并提交 `feat: add recoverable workspace transactions`。

- [ ] **检查点 5：完成 M5**

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentLoopBizTest,WorkspaceAgentServiceTest,WorkspaceWebSocketHandlerTest,WorkspaceWebSocketConfigTest test
```

预期：全部通过，并提交 `feat: add workspace agent websocket`。

- [ ] **检查点 6：完成 M6**

运行：

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest,ObsoleteDraftPolicyTest,WorkspaceAgentEndToEndTest test
```

预期：全部通过，并提交 `feat: close workspace agent task workflows`。

- [ ] **检查点 7：完整回归**

运行：

```powershell
.\mvnw.cmd test
```

预期：Workspace Agent 新测试和现有 chat、interview、memory、tool calling 测试全部通过。

## 完成标准

- 六个模块按顺序完成并各自有独立提交。
- 总体设计中的每个目标和错误码都有对应实现任务或测试。
- 没有 Workspace 相关 SQL、Repository 或 RuoYi 依赖。
- `git diff` 中不存在计划外重构和用户已有文件回退。
- 完整 Maven 测试通过后，才进入分支完成和集成流程。
