# 长期记忆更新总体实施计划

> **执行要求：** 实施者逐 任务 使用 `superpowers:subagent-driven-development`（推荐）或 `superpowers:executing-plans`；每步使用 `- [ ]` 跟踪。未完成模块验收不得进入下一模块。

**目标：** 用 PostgreSQL Outbox 和稳定记忆键替换聊天、面试现有长期记忆直接写入路径，实现普通记忆无感更新、高风险确认、版本和永久审计。

**架构：** `service.memory` 提交任务和编排 Worker，`biz.memory` 作确定性校验与裁决，`common` 适配模型、加密和 JDBC，`domain.memory` 固定跨层契约。当前状态、版本、审计、待确认和 Outbox 在 PostgreSQL 中分离；Redis 的短期记忆不变。

**技术栈：** Java 21、Spring Boot 4、Spring WebSocket、Spring JDBC、PostgreSQL/pgvector、Jackson、JDK AES-GCM/HMAC、JUnit 5、Mockito。沿用项目现有 `TransactionOperations` 和 `JdbcOperations`；第一版不引入新的队列、ORM 或数据库迁移框架。

---

## 1. 设计依据与范围

- 规格：[长期记忆更新机制设计](../specs/2026-09-15-long-term-memory-update-design.md)。实施前先读全文，特别是第 4 节作用域、第 6 节事务边界和第 7 节敏感记忆隔离。
- 旧代码不迁移、不兼容。删除旧长期记忆 Repository、旧 Bean 装配和旧 DDL 引用；保留短期记忆、知识库、证据分析与 `LongTermMemory` 只读 DTO。
- 不在启动时自动 `DROP TABLE`。旧表清理 SQL 与新表创建脚本分开，并由人工审核执行。
- 当前 `agentscope.pgvector.enabled` 仍是知识库开关；长期记忆改用独立的 `agentscope.memory.long-term.enabled`，不能删除知识库功能。
- 已确认敏感记忆只以密文保存；聊天/面试的自动召回与永久证据分析审计只能看到普通记忆。

## 2. 文件与职责总图

| 模块 | 新建或主要修改文件 | 独立产出 |
| --- | --- | --- |
| 01 领域/配置/加密 | `src/main/java/com/example/demoscope/domain/memory/MemoryIdentity.java`、`MemoryUpdateRequest.java`、`MemoryCandidate.java`、`MemoryDecision.java`；`biz/memory/MemoryKeyRegistryBiz.java`、`MemoryConflictResolverBiz.java`、`MemoryRiskClassifierBiz.java`；`common/crypto/MemoryPayloadCipher.java`；`config/memory/LongTermMemoryProperties.java`；`src/main/resources/application.yml` | 无数据库依赖的规则测试、白名单装配测试和加密测试。 |
| 02 PostgreSQL 存储 | `src/main/resources/memory-schema.sql`；`common/jdbc/memory/JdbcMemoryOutboxRepository.java`、`JdbcMemoryCurrentRepository.java`、`JdbcMemoryAuditRepository.java`、`JdbcMemoryConfirmationRepository.java`、`JdbcMemoryTransactionWriter.java`；`config/memory/MemoryDatabaseConfig.java`；`config/database/AgentDatabaseConfig.java` | 真正可事务性入队、领取、更新、确认和按作用域查询。 |
| 03 异步流水线与业务接入 | `common/llm/memory/ModelMemoryCandidateExtractor.java`；`service/memory/LongTermMemoryUpdateService.java`、`LongTermMemoryWorkerService.java`、`LongTermMemoryQueryService.java`；`service/memory/MemoryOrchestrator.java`；`service/chat/*AgentChatService.java`；`biz/memory/InterviewMemoryContextProvider.java`；`biz/interview/InterviewAgentOrchestrator.java`；`config/memory/AgentMemoryConfig.java`、`config/interview/InterviewConfig.java` | 聊天和面试共用更新流水线，主回答不等待提取，旧长期记忆代码移除。 |
| 04 确认与闭环 | `service/memory/MemoryConfirmationService.java`；`controller/memory/MemoryConfirmationController.java`、`MemoryNotificationWebSocketHandler.java`；`config/chat/WebSocketConfig.java`；`src/main/resources/static/index.html`；`config/memory/MemoryRuntimeConfig.java`；`src/main/resources/old-memory-cleanup.sql` | 用户确认/拒绝、持久通知恢复、结构化可观测性、整体验收与人工旧表清理脚本。 |

`MemoryIdentity` 的构造参数、`MemoryUpdateRequest.eventType`、`MemoryCandidate` 的来源字段、五表列名、合法/非法候选共用输入及审计阶段在 01 和 02 中一次定稿，后续模块不得重复定义类型或另造更新策略。当前只读 `LongTermMemory` DTO 与现有证据映射器的字段契约保持一致；查询 Repository 必须过滤风险等级 `NORMAL`。

## 3. 模块顺序与边界

| 顺序 | 模块计划 | 前置条件 | 完成判据 |
| --- | --- | --- | --- |
| 1 | [01 领域、策略、配置与加密](2026-09-15-long-term-memory-01-core-implementation.md) | 已批准规格 | 纯业务规则、YAML 白名单、AES-GCM/HMAC 与风险测试通过。 |
| 2 | [02 PostgreSQL 存储与 Outbox](2026-09-15-long-term-memory-02-persistence-implementation.md) | 01 类型稳定 | 五表、事务锁、版本/审计、领取与租约、敏感查询隔离经真实 PostgreSQL 验证。 |
| 3 | [03 Worker 与聊天/面试接入](2026-09-15-long-term-memory-03-workflow-implementation.md) | 02 数据端口通过 | 两条业务成功后只入队；Worker 裁决落库；旧直接写入与提取 Bean 删除。 |
| 4 | [04 确认、通知与整体闭环](2026-09-15-long-term-memory-04-confirmation-closure-implementation.md) | 03 异步链路通过 | 高风险确认/拒绝/过期可恢复，普通更新不影响 `done`，整体测试和安全审计通过。 |

02 和 03 会改动 `AgentMemoryConfig`；先合并 02，再让 03 在最新代码上接入。03 和 04 会改动 WebSocket 与内置页面；不要同时改同一文件。各模块每个 任务 的测试、实现和提交独立完成，模块末尾运行指定专项测试并做代码复核。

## 4. 跨模块约定

### 4.1 身份和作用域

```text
identity = (userId, scopeType, scopeId, memoryKey)
USER.scopeId = "_"
BUSINESS.scopeId = "CHAT" 或 "INTERVIEW"
PROFILE.scopeId = 规范化的面试方向
PROJECT.scopeId = 业务层明确提供的项目 ID
```

模型不能决定 `userId/scopeType/scopeId`。没有项目 ID 的 `PROJECT` 候选被拒绝并审计。鉴权关闭时普通任务可按现有匿名用户处理，但敏感确认必须拒绝，不能让共享匿名身份确认高风险数据。

### 4.2 更新状态机

```text
不存在当前值 + 普通 UPSERT        -> CREATE
ACTIVE + 相同规范化值             -> NO_CHANGE，仅增 observation_count
ACTIVE + 新来源更高/同级且更晚    -> REPLACE
ACTIVE + 新来源更低/同级同时间    -> REJECT
ACTIVE + 用户明确 FORGET          -> DEACTIVATE
INACTIVE + 用户再次明确陈述       -> REACTIVATE
INACTIVE + MODEL_INFERENCE        -> REJECT
HIGH_RISK UPSERT                  -> PENDING_CONFIRMATION
FORBIDDEN UPSERT                  -> REJECT，无原文留存
```

确认阶段另写终结审计，不覆盖初始审计。一次任务多个候选时先完成外部模型调用，再按记忆身份排序获取 PostgreSQL 事务级锁，所有当前值、版本、审计、确认项和任务终态一次提交；不能在每个候选提交后提前把任务标为 `COMPLETED`。

### 4.3 数据保密

Outbox 入队前对确定的机密片段脱敏，剩余本轮文本只在加密载荷中暂存；模型提取调用的 HTTP 请求日志按用途只记元数据，不打印正文。终态清除载荷。普通记忆可在业务版本/审计保存值；敏感记忆的当前值和版本只存密文，审计只存脱敏预览；禁止候选只存 HMAC 摘要。证据分析的 `raw_content` 不得出现敏感记忆原文。

## 5. 基础执行命令

在本机 PowerShell 会话先设置 Java 21：

```powershell
$env:JAVA_HOME = 'C:\computerSoftware\jdk21'
.\mvnw.cmd -B test
```

专项测试使用 `-Dtest=类名1,类名2`。若 Maven 的依赖尚未缓存，按正常审批流程允许联网；不能把依赖解析失败报告为测试失败。真实 PostgreSQL 测试要求单独的测试数据库和 pgvector 扩展，不对生产数据库运行清理脚本。

## 6. 总体验收清单

- [ ] 已启用长期记忆时，`project.java_version` 从 `17` 更新为 `21`，同一用户/项目查询只返回 `21`，版本和初始/更新审计可追溯。
- [ ] 用户遗忘后旧值不召回；模型推断不能自动重新激活；用户再次明确陈述可以激活新版本。
- [ ] 用户隔离、`USER/BUSINESS/PROFILE/PROJECT` 作用域隔离和 YAML 白名单在入队与查询两侧均生效。
- [ ] 密码、Token、私钥等从不进入当前值、版本原文、审计原文、模型日志或证据审计；身份证/银行卡等只在确认后以密文保存，不自动召回。
- [ ] Outbox 幂等、租约恢复、指数退避、`DEAD`、多候选事务回滚及并发同键更新由真实 PostgreSQL 测试验证。
- [ ] 聊天同步/流式与面试均仅在业务成功后入队；普通记忆不延迟 WebSocket `done`，关闭开关时不产生长期记忆提取 Token 消耗。
- [ ] 确认事件可在独立 WebSocket 中接收，断线和页面刷新后可通过列表接口恢复；越权、匿名确认、过期与重复请求均被拒绝或幂等处理。
- [ ] 新建五表脚本可以在空测试库执行；旧表清理 SQL 不在启动路径上；旧长期记忆实现、Bean 和 DDL 引用从运行代码中删除，知识库 pgvector 不受影响。
- [ ] 模块专项测试和全量 `mvn test` 均成功，工作区其他用户改动未回退。

## 7. 实施交接

执行者按 01→02→03→04 顺序逐 任务 推进；每个 任务 先写失败测试，再实现最小行为，运行专项测试并提交。模块边界复核以文件和职责为准，不能将 HTTP、JDBC、风险裁决混成一个类。实施前由用户选择 Subagent-Driven 或当前会话 Inline Execution；这份计划本身不授权直接执行旧表 `DROP TABLE`。
