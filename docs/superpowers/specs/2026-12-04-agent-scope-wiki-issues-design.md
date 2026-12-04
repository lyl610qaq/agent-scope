# agent-scope 渐进披露 Wiki 与 Issue 监听设计

日期：2026-12-04。状态：设计稿；对应功能尚未按本方案部署。本文以现有 Lylflow 插件为基础，定义 agent-scope 的接入方式和需要补齐的能力。

## 阅读入口

| 文档 | 解决的问题 |
| --- | --- |
| 本总览 | 基准项目、插件分工、推荐方案与实施顺序。 |
| [Wiki 分层与更新](agent-scope-wiki-issues/wiki.md) | 如何从项目概览逐步深入模块、源码和测试，如何防止知识过期。 |
| [Issue 监听与恢复](agent-scope-wiki-issues/issues.md) | 如何打标签、触发任务、补扫遗漏及处理失败。 |
| [多维评测](agent-scope-wiki-issues/evaluation.md) | 如何评价知识内容、检索、执行轨迹、工具使用和最终结果。 |
| [实施总览](../plans/2026-12-04-agent-scope-wiki-issues.md) | 分阶段交付、具体文件、验证与上线条件。 |

## 基准项目

| 项目 | 已核对的信息 |
| --- | --- |
| 本地仓库 | `C:/Users/13211/Desktop/myproject/agent-scope` |
| GitHub | [lyl610qaq/agent-scope](https://github.com/lyl610qaq/agent-scope)；repository ID 为 `1241265782`。 |
| 分支与快照 | `main`；文档编写时本地 HEAD 与远端 main 均为 `e23ffd3c1ff8ca901098f2674f9bb72f55ae6ac2`。部署时重新取得远端提交并记录，不能把本值作为永久最新版本。 |
| 技术栈 | Java 17 源码目标、Spring Boot 4.0.6、AgentScope 1.0.12、Maven wrapper 3.9.15；本机既有验收使用 JDK 21。 |
| 业务 | 聊天与流式输出、面试编排与问题审核、证据分析、工具调用、短长期记忆、用户认证。 |
| 文档现状 | 有分主题设计、实施和运行记录；根目录没有 `README.md`。历史设计只能说明当时意图，当前行为以固定提交的源码及测试为准。 |

工作区存在未提交的配置和 SQL 修改，以及未跟踪的配置、SQL 文件。首次 Wiki 只读取远端固定提交中允许的文件，不将这些本地修改当作 main 的事实；不修改用户工作区以获得“干净”状态。

## 现有插件与缺口

Lylflow 位于 `C:/Users/13211/Desktop/myproject/dsh-plugin/lylflow`。核对版本为 `dsh-lylflow@0.2.1`、提交 `d18612d497d2309bdb8a10595cd23bc836732810`；运行前仍需检查工作区和 DSH 依赖兼容性。

| 能力 | 当前事实 | 本方案工作 |
| --- | --- | --- |
| Wiki 存储与显示 | Lylflow Host 拥有文件、SQLite、写入队列及向量索引；复用 `@weibaohui/dsh-kb` 客户端。 | 保留唯一写入者，不在 Java 服务内再建 Wiki 后端。 |
| Wiki 初始化 | 按 `repositories[].documents` 读取固定提交中的 Markdown，默认 `README.md`。 | 显式指定现存种子文档；增加源码清单、模块摘要和稳定导航。 |
| 上下文 | 目前向量召回整页；仓库自动遍历主要识别 TS/JS/JSON/YAML/Markdown。 | 增加 Java/XML/SQL/HTML 的有界读取及真正按层读取 Wiki；仅增加目录不算完成渐进披露。 |
| Issue 入口 | 已支持签名校验的 `issues.labeled`，标签默认 `dsh:implement`，且 Issue 必须 open。 | 保留标签门槛，补齐本地轮询、分页、持久进度、启动补扫及重复投递处理。 |
| 实现与验证 | 已有来源注册、任务去重、独立检出、编译/单测、PR 和合并后 Wiki 更新。 | 配置 Java 检查；同一 Issue 仍进入同一任务，不另造交付引擎。 |
| 评测 | 当前业务流程不等于已具备知识沉淀评测器。 | 增加离线样例、行为轨迹评分和配对实验；通过后再考虑在线指标。 |

上述现状的代码入口分别是 Lylflow 的 `src/config.ts`、`src/stages.ts`、`src/repository-context.ts`、`src/index.ts`、`src/intake.ts`、`src/wiki/provider.ts` 和 `src/github/issue-source.ts`。

## 方案选择

| 方案 | 收益与代价 | 选择 |
| --- | --- | --- |
| 仅用现有 Markdown 初始化和 webhook | 新增代码最少；需要可达的接收端，无法完整覆盖 Java 源码或掉线补扫。 | 可作为连通性验证，不能作为最终交付。 |
| 在 Lylflow 增加分层 Wiki 与 Issue 轮询，复用交付流水线 | 适配本地 Windows，不要求公网入口；需要实现分页、进度和按层读取。 | 当前推荐。 |
| 在 agent-scope Java 服务新增监听和 Wiki 系统 | 可以独立部署；重复拥有状态、鉴权、索引及任务恢复。 | 不采用。 |

本地部署以持久轮询为主，后续有可靠 HTTPS 接收端时可启用 webhook 加速，并降低补扫频率。标签过滤暂定为推荐默认值，尚未将用户询问标签用法视为最终确认。所有监听模式都使用相同仓库身份、标签条件和任务入口。

## 数据流与责任

```mermaid
flowchart LR
    Git[远端 main 固定提交] --> Snapshot[允许文件与来源清单]
    Snapshot --> Wiki[概览 → 模块 → 源码与测试]
    Issue[开放且带标签的 Issue] --> Listen[轮询 / 签名 webhook]
    Listen --> Intake[Lylflow 持久接入与去重]
    Wiki --> Plan[按需读取与规划]
    Intake --> Plan
    Plan --> Verify[独立工作树实现与验证]
    Verify --> PR[PR 等待合并]
    PR --> Evidence[核验实际合并提交]
    Evidence --> Wiki
```

agent-scope 负责版本化的模块清单、知识来源说明、Java 验收命令和评测题集；Lylflow 负责加载、监听、任务和知识发布；DSH 提供 Session、工具、凭据、子任务和生命周期。GitHub 凭据保存在 DSH 凭据服务，文档和示例只引用凭据名。

默认不自动合并 PR。只有已核验的合并事实才能更新正式知识；模型建议和 Issue 原文以需求材料保存，不能直接升级为项目当前事实。相同任务的失败恢复沿用现有 `blocked` / `resumeAt` 行为。

## 交付范围

第一阶段交付可引用来源的三级 Wiki、项目内导航、按需读取、可恢复的标签监听、Java 检查配置和离线评测报告。文件删除、人工编辑冲突、外部合并造成的过期均必须可见。

第一阶段不增加侧边栏仓库映射编辑、不改 agent-scope 的面试业务、不把 Wiki 灌入应用用户的聊天记忆、不开展跨仓库检索。Wiki 读取结果属于 DSH 工程任务上下文，必须能从 Session 日志重建。

完成标准与测试记录统一放在[验收实施文档](../plans/agent-scope-wiki-issues/acceptance.md)。本文件和实施文档的生成不代表 Wiki 已发布或监听已经运行。
