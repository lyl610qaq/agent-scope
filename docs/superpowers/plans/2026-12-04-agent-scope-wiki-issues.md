# agent-scope Wiki 与 Issue 监听实施总览

> **执行要求：** 后续实现使用 superpowers:executing-plans 逐任务执行；用户选择并行代理执行时再使用 superpowers:subagent-driven-development。复选框只记录实际完成的实现工作。

**目标：** 让 agent-scope 拥有以固定 main 提交为依据的三级 Wiki，并将带指定标签的开放 Issue 可靠接入现有 Lylflow 交付流程。

**架构：** agent-scope 提供知识来源清单与验收材料，Lylflow 负责监听、分层阅读和持久发布，DSH 负责工具、Session、凭据与进程。保持 Java 业务代码职责不变。

**技术栈：** 现有 TypeScript/Cordis/SQLite/Lylflow、Markdown、GitHub REST/webhook；目标项目 Java 17、Spring Boot 4.0.6、Maven wrapper，Windows 验收使用现有 JDK 21。

---

设计依据：[设计总览](../specs/2026-12-04-agent-scope-wiki-issues-design.md)。状态：仅文档完成，以下实现均未执行；未创建 GitHub 标签、未启动监听、未发布 Wiki。

## 模块和依赖

| 阶段 | 计划 | 可验收的交付物 | 前置 |
| --- | --- | --- | --- |
| 01 | [Wiki 实施](agent-scope-wiki-issues/wiki.md) | 来源清单、Java 文件读取、三级 Wiki、固定快照和按需工具。 | 核对插件/DSH 兼容性；隔离用户工作区。 |
| 02 | [Issue 实施](agent-scope-wiki-issues/issues.md) | 轮询、启动补扫、去重、状态、取消和恢复。 | 可先独立实现；启用实现流程须已有 01 的知识读取和 Java 检查。 |
| 03 | [验收与启用](agent-scope-wiki-issues/acceptance.md) | 本地检查、故障验收、真实接入和三组离线评测。 | 01、02 完成；真实凭据和依赖可用。 |

## 工作目录与修改责任

| 仓库 | 本机路径 | 本次后续实现的范围 |
| --- | --- | --- |
| agent-scope | `C:/Users/13211/Desktop/myproject/agent-scope` | `docs/knowledge/`、`docs/operations/` 中的接入说明、来源清单、脱敏评测题集。 |
| Lylflow | `C:/Users/13211/Desktop/myproject/dsh-plugin/lylflow` | `src/wiki/`、`src/github/`、配置与装配、仓库上下文、相应 tests 和 README/升级说明。 |
| DeepSeek Harness | `C:/Users/13211/Desktop/myproject/dsh-multiagent/deepseek-harness` | 复用现有服务与 profile 启动；首期无核心运行循环改动。 |

首次实现前分别记录三个仓库 HEAD、工作区状态和运行版本。新建 `codex/agent-scope-wiki-issues` 隔离分支/工作树时只带所需提交；不暂存、还原或清理现存配置、SQL、README 等用户修改。配置清单合并进 agent-scope 后，初始化以包含该清单的新 main 提交为准。

## 建议配置归属

以下 JSON 是现有 `repositories[]` 的单条配置片段，需合入完整 Lylflow 配置；它不是可独立启动的 profile。`localPath` 为本机仓库，实际实现与校验由插件建立隔离工作树；网络传输默认采用现有 HTTPS 凭据路径。

```json
{
  "sourceId": "github-agent-scope",
  "projectId": "1241265782",
  "repoId": "1241265782",
  "repository": "lyl610qaq/agent-scope",
  "branch": "main",
  "localPath": "C:/Users/13211/Desktop/myproject/agent-scope",
  "documents": [
    "docs/user-management-api.md",
    "docs/operations/interview-question-review-acceptance.md"
  ],
  "checks": {
    "compile": ["C:/Windows/System32/cmd.exe", "/d", "/c", "mvnw.cmd -B -DskipTests package"],
    "unit": ["C:/Windows/System32/cmd.exe", "/d", "/c", "mvnw.cmd -B test"],
    "timeoutMs": 600000,
    "outputBytes": 1048576,
    "graceMs": 5000
  }
}
```

此 argv 的批处理命令是部署方固定文本，不能拼接 Issue、分支或模型返回内容。Windows 需显式通过 `cmd.exe` 启动 `.cmd`；Host 的 `JAVA_HOME`/PATH 选择已验证 JDK。检查前核实 wrapper 文件来自固定候选提交，检查进程继续遵循现有隔离、超时和进程树终止机制。首次真实执行后才可确认该配置可用于当前宿主。

新增配置仅在对应实现合并后可用：`repositories[].knowledgeManifest`、`wikiDisclosure`、`github.issueWatch`、`webhook.intakeTimeoutMs`。它们的字段分别由 Wiki 和 Issue 子计划定义，不能提前把未知字段写入现有插件并宣称已生效。`github.sourceIds` 包含 `github-agent-scope`；凭据、embedding、operator session 和 Web 访问配置沿用既有 schema。Wiki 位于宿主配置的 `wikiRoot/projects/repo-1241265782/`，不写入 Java `data/` 目录。

## 检查点

- [ ] 固定实现基线、记录已有修改、核对 DSH 与插件依赖版本。
- [ ] 01：来源清单与 Java 有界读取完成并通过负例验证。
- [ ] 01：分层发布、恢复、工具和 Session 回放验证通过。
- [ ] 02：Issue 分页、幂等、限流、恢复与卸载验证通过。
- [ ] 03：在隔离工作树验证 Maven 命令，并记录真实运行结果。
- [ ] 03：启动只读核对、创建/应用标签、启用接入，确认任务闭环。
- [ ] 03：完成离线对照评测，明确通过、失败与未执行项。

每个子任务以“失败测试 → 最小实现 → 聚焦回归 → 更新文档 → 独立提交”执行。实现代码不得借本文中的示例绕过源码仓库自身的 AGENTS、测试、持久格式和升级说明要求。
