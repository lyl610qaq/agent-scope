# 验收、评测与启用计划

> **执行要求：** 使用 superpowers:executing-plans 按任务执行；只勾选有本次证据的步骤。

**目标：** 验证三级 Wiki、Issue 监听与 Java 交付的完整流程，并判断渐进披露是否改善结果和成本。

**架构：** 先做隔离的确定性验收，再做授权仓库的真实接入，最后用固定题集对照评测。

**技术栈：** Vitest、Maven/JUnit、GitHub、DSH Session fixture、JSONL 评测材料。

---

[返回实施总览](../2026-12-04-agent-scope-wiki-issues.md) · [评测定义](../../specs/agent-scope-wiki-issues/evaluation.md)

本页命令是后续实现的验收步骤，本文编写阶段未执行这些构建、测试或线上操作。历史验收结果不计为本功能通过。

## 任务 1：宿主与目标项目基线

- [ ] 记录 agent-scope、Lylflow、DSH 提交及版本；核对 Node、pnpm、Java、Git、网络、凭据、embedding 可用性。插件的 DSH peer 版本与当前宿主不同则先完成兼容验证，不能强行忽略 peer 要求。
- [ ] 在独立检出运行下列 Java 命令，确认未读取用户工作区未提交配置；测试所需配置缺失时使用显式测试配置或已有 mock，记录真实集成测试的跳过原因。
- [ ] 从 Host 的 CommandPort 运行同样的配置 argv，确认 Windows `.cmd`、JAVA_HOME、退出码、超时、输出上限与进程树清理；不能只凭交互式终端成功判定 Host 成功。

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=QuestionRuleValidatorTest,QuestionSimilarityTest,InterviewReviewedPublicationTest,EvidenceAnalysisPipelineTest,ToolCallingModelServiceTest,MemoryOrchestratorTest,UserAuthServiceTest' test
.\mvnw.cmd -B test
.\mvnw.cmd -B -DskipTests package
git diff --check
```

JUnit 测试、真实模型验收、Redis/PostgreSQL 集成检查分别记账；缺少服务而跳过不等于通过。以上全量 Maven test 是 agent-scope 交付检查配置，不是要求运行 DSH 全仓测试。

## 任务 2：确定性闭环

| 场景 | 必须观察到的结果 |
| --- | --- |
| 没有根 README | 显式 documents 成功，缺失配置文档明确失败。 |
| Java 文件与本地改动 | Java 可发现；未提交配置与 SQL 不进入固定快照。 |
| L0→L1→L2 | 来源可定位；每次模型可见内容可回放；跨项目页被拒绝。 |
| 生成过程中退出 | 恢复后只暴露完整快照；旧任务仍可读取固定旧版本。 |
| 外部合并/删文件/改页 | main 变化被发现；旧事实过期；人工修改冲突可见。 |
| 首次启动有 150 个合格 Issue | 跨两页持久接入，无 PR 混入、无重复任务。 |
| 分页失败或网络中断 | watermark 不前移；恢复不丢失、不多建任务。 |
| webhook 与轮询重复 | 同 source/project/Issue 对应一个 task。 |
| 标签和状态 | 无标签、关闭、非目标仓库不接入；已有任务移除标签不被隐式取消。 |
| 主机检查失败 | 不发布 PR，不把“模型测试通过”当作 Host 验证证据。 |
| PR 关闭未合并 | 任务按已有规则取消，Wiki 不写入实现事实。 |
| PR 合并 | 核对实际合并证据后更新 Wiki；新来源指向实际提交。 |
| 停机 | 等待在途操作结束再关闭数据库，无残留 watcher。 |

- [ ] 在 Lylflow 新增 `tests/agent-scope-flow.spec.ts`，使用临时 Java fixture 与本地可控 HTTP 响应覆盖上述组合路径，不依赖真实账号。
- [ ] 更新既有 Session fixture，验证从需求、Wiki 读取、实现、检查到合并知识写入的可观察记录。
- [ ] 在 Lylflow 执行 `pnpm exec vitest run tests/agent-scope-flow.spec.ts tests/requirement-wiki-loop.spec.ts tests/pre-pr-checks.spec.ts tests/verification-checkout.spec.ts`，然后 `pnpm run typecheck`、`pnpm run build`。
- [ ] 将 Windows 实际 Host 检查和确定性 fixture 的结果分开记录；失败案例修复后只重跑受影响检查。

## 任务 3：真实接入与持续运行

| 顺序 | 操作 | 成功证据 |
| --- | --- | --- |
| 1 | 将知识来源清单合并进 agent-scope main，确认宿主读取新的固定提交。 | 清单、源码、Wiki 来源 commit 一致。 |
| 2 | 配置凭据、仓库、documents、Java checks 和 Wiki 目录；通过已有 DSH profile 启动插件。 | 启动无配置错误，Wiki 管理权限正确，日志不含密钥。 |
| 3 | 初始化 Wiki 并检查全部八模块与固定来源。 | L0 导航、模块页和证据页可读，过期与冲突状态清楚。 |
| 4 | 按[标签说明](../../specs/agent-scope-wiki-issues/issues.md#在-github-上打标签)创建 `dsh:implement`，核对已有带标签的开放 Issue 清单。 | 清单仅含计划交给流水线的需求；首次扫描会接入这些已有 Issue。 |
| 5 | 将 `github.issueWatch.enabled` 设为 true，通过 profile 重启。 | watch-status 显示首次成功扫描时间和下一轮时间。 |
| 6 | 在授权测试 Issue 上加标签，观察一次真实任务。 | Issue 编号对应唯一 task；使用 Java 检查；产出待审 PR。 |
| 7 | 按仓库正常审核流程合并验证 PR，再观察 Wiki。 | 固定合并证据、更新后的来源与可查询知识。 |
| 8 | 重启宿主并验证补扫。 | 扫描恢复且已处理 Issue 不产生第二任务。 |

宿主只在运行期间监听；Windows 关机/休眠期间由重启后的补扫恢复，不承诺机器离线时实时处理。需要持续运行时由部署方配置现有宿主进程的自动启动，不把短期检查工具当常驻服务。停止新任务可关闭 watcher；正在执行的任务使用显式取消入口。没有创建公开 webhook 的必要。

## 任务 4：五维离线评测

agent-scope 新增 `docs/knowledge/evaluation/cases.jsonl` 和 `docs/knowledge/evaluation/README.md`，保存脱敏题目、分组、参考来源和评分规则；隐藏断言单独存放，不进入 knowledge manifest。Lylflow 新增 `scripts/evaluate-wiki.ts`、`tests/wiki-evaluation.spec.ts`，读取导出的可观察 Session 与 Host 检查结果；评测脚本不启动第二个产品应用。

每条实验记录至少包含 `caseId`、`split`、`variant`（none/flat/progressive）、`repoCommit`、`wikiSnapshotId`、`model`、`runId`、`sourceChecks`、`retrievalRanking`、`milestones`、`toolCalls`、`assertions`、`inputTokens`、`durationMs`、`cost`。缺失值为 null 并说明原因；密钥、用户个人信息和隐含思考内容不导出。

- [ ] 准备六类共 24 个试运行样例，至少两人复核其中一部分来源和分类，先冻结评分规则再运行。
- [ ] 为 Recall/nDCG、里程碑前置检查、工具 F1、缺失维度和硬阻断编写独立预期值测试；先观察失败再实现评分。
- [ ] 按三种 variant、每题至少三次运行；使用相同模型/工具/代码/预算，随机交错顺序，记录全部失败和超时。
- [ ] 对同任务重复运行做聚类的配对 bootstrap，报告成功率和成本差值区间；结果不确定时扩充样例。
- [ ] 新增 `docs/operations/wiki-issue-acceptance.md`，保存提交、命令、通过/失败/跳过、来源有效率、五维分数、token/延迟/成本、失败案例和未完成项。

参考算例用于 `tests/wiki-evaluation.spec.ts`：相关页 `{a,b}`，前两名 `[a,x]` 时 Recall@2=0.5；必需里程碑“读取证据→候选提交→Host 验证→发布”若发布早于验证则轨迹违规且阻断；有效调用 3/4、必需动作完成 2/3 时工具 F1 约为 0.706；缺少结果断言时总分为空。算例是固定算法输入，不是模型评测结果。

完成此阶段后才能把状态从“文档方案”改为“已部署并验收”；总分、样例数量和已有历史测试通过不能替代真实接入证据。
