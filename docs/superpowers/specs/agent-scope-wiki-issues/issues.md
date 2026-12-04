# Issue 标签、监听与恢复

[返回设计总览](../2026-12-04-agent-scope-wiki-issues-design.md) · [对应实施计划](../../plans/agent-scope-wiki-issues/issues.md)

## 在 GitHub 上打标签

`dsh:implement` 是仓库自定义标签，不是 GitHub 内置命令。编写本文时，agent-scope 尚无此标签。

1. 打开 [agent-scope 标签列表](https://github.com/lyl610qaq/agent-scope/labels)，点击 **New label**。
2. 名称填写 `dsh:implement`，描述填写“交由 DSH 实现”，选择颜色后点击 **Create label**。创建标签需要仓库写权限。
3. 打开要处理的 Issue，在右侧 **Labels** 中选择该标签；具有 triage 或更高权限的协作者可以应用标签。
4. 在接入后的 Lylflow 任务列表核对 Issue 编号、任务状态和链接。仅创建标签不会启动监听服务。

界面步骤依据 [GitHub 标签管理文档](https://docs.github.com/en/issues/using-labels-and-milestones-to-track-work/managing-labels)。无需为每个 Issue 创建新标签；关闭、删除标签与取消已运行任务的区别见下一节。

## 触发与任务语义

推荐规则为 repository ID 等于 `1241265782`、对象是 Issue、当前 state 为 `open`、当前 labels 含 `dsh:implement`。标签名使用现有 `webhook.label` 作为两个传输的共同配置，不再维护第二份标签字符串。

| 事件或观察 | 行为 |
| --- | --- |
| 首次启动发现已有开放且带标签的 Issue | 分页纳入同一接入队列；受每轮预算限制，不要求重新打标签。 |
| 新建时已有标签、后加标签、带标签重新打开 | 满足条件则提交；webhook 可唤醒补扫，轮询最终补齐。 |
| Issue 标题或正文修改 | 同一 Issue 不另建任务；已开始任务沿用接入时记录的 revision。需要改需求时按现有阻塞/重规划入口显式刷新。 |
| 去掉标签或关闭尚未被接入的 Issue | 不新建任务。 |
| 去掉标签或关闭已被接入的 Issue | 不隐式撤销已授权任务；在任务页面显式取消。标签不是运行中任务的急停开关。 |
| 已完成或已取消任务对应的 Issue 重新打标签 | 仍去重，不自动重跑；新的独立需求使用新 Issue。 |
| PR 出现在 Issues 列表中 | 通过 `pull_request` 字段排除，不能进入需求队列。 |

接入前对候选做一次 Issue GET 读取当前标签和状态，避免延迟投递直接采用旧 payload。此读取与任务接入不是 GitHub 事务；接受的语义是“最后一次成功读取满足条件”，随后去标签不回滚任务。来源注册、队列阻塞和持久化错误必须可见，不能当成无任务。

`sourceId=github-agent-scope`，`projectId=1241265782`。两种传输复用既有 source 句柄，不重复调用 `registerSource`。任务身份仍为 source/project/Issue 编号的稳定组合；delivery key 只用于投递幂等，不能变成任务身份。轮询 key 含仓库 ID、Issue 编号、updated_at 和已规范化输入摘要，避免同秒修改相互遮蔽。

## 本地轮询与 webhook

本机首期使用轮询，不要求把 DSH Web 端口暴露到公网。新增 `github.issueWatch` 配置：`enabled`、`intervalMs`、`overlapMs`、`rescanIntervalMs`、`maxPagesPerSweep`、`maxIssuesPerSweep`、`requestTimeoutMs`、`retryLimit`、`maxBackoffMs`。建议初值依次为 `false`、`60000`、`120000`、`3600000`、`20`、`2000`、`15000`、`5`、`900000`。启用为部署动作，文档生成不会启用。

查询使用 repository Issues API，`state=open`、`labels=dsh:implement`、`sort=updated`、`direction=asc`、`per_page=100`。首次扫描不设 since；后续 `since=watermark-overlapMs`。按响应 Link 分页，不从当前页长度推断完成。API 同时可能返回 PR，必须过滤。[接口依据](https://docs.github.com/en/rest/issues/issues#list-repository-issues)

每次扫描保存开始时间 `sweepStartedAt`，优先采用 GitHub 响应的服务器时间，避免本机时钟超前导致漏扫；服务器时间不可用时不推进 watermark 并报告错误。只有所有页面成功读取，且每条候选已持久 accepted/duplicate 或经当前 GET 确认为不再合格后，才推进 watermark 到该开始时间。分页失败、预算耗尽、取消或 intake 拒绝时不推进。对于超过单轮预算的扫描，持久保存当前查询和 next URL，下一轮继续；后续增量扫描保留重叠窗口。由于列表移动可能跳过比窗口更早的记录，另按 `rescanIntervalMs` 做全量开放带标签扫描。在 API 可用且扫描能持续取得进展的前提下，持续合格的 Issue 最终被发现。短暂打标又撤销、且从未被观察到的 Issue 不保证捕获。

GitHub 不提供此列表的快照隔离，因此保证是“至少一次观察、任务幂等接入、持续满足条件的 Issue 最终发现”，不承诺事件流严格恰好一次。所有候选先按稳定任务身份去重，不能因同一 Issue 多次变更制造无限任务。

扩展 GitHub API 包装器保留 `Link`、`ETag`、`Retry-After`、速率限制和服务器时间等响应元数据；当前 `request()` 仅返回 JSON，不能直接支持这些语义。ETag 只对应完全相同的 URL，304 时必须能恢复该 URL 已成功处理的分页元数据；无缓存元数据就重新无条件请求。分页与重定向仅接受配置 API origin 内的地址，禁止把 Authorization 发给任意 Link 目标。

可达的 HTTPS webhook 可缩短等待时间。现有签名、大小和并发校验保持；开放带目标标签的 `opened`、`labeled`、`reopened` 触发候选核实，`edited` 只唤醒状态扫描。新增 `webhook.intakeTimeoutMs=8000`，用于签名处理、当前资格 GET 与 intake 的总截止时间，并校验小于 GitHub 的 10 秒响应期限。只有持久接入成功才返回 202；不合格返回 204；超时或未能持久化返回失败并由轮询补扫，不在响应中等待代码实现。GitHub 不自动重投失败 webhook，因此仍保留低频补扫。[失败投递说明](https://docs.github.com/en/webhooks/using-webhooks/handling-failed-webhook-deliveries)

仅部署轮询时，现有 webhook 配置仍须满足当前 schema；首期不新增公开端口，也不删除该配置以绕过校验。将 webhook 整体做成可选能力属于后续独立改动。

## 失败、状态与生命周期

| 情况 | 处理和恢复保证 |
| --- | --- |
| 401、权限型 403、仓库 404、标签不存在 | 停止该仓库扫描，记录结构化错误和修复提示；修复配置后显式重启/重试。不能当作空列表。 |
| 429 或速率限制型 403 | 遵循 Retry-After/reset；无服务器提示时使用至少一分钟的有界退避。达到重试预算后保持 degraded，等待下一调度窗口，不紧密重试。 |
| 网络、超时、5xx | 有界重试；未提交的扫描进度不前移，保留可恢复 cursor。 |
| 单条超大、解析失败、unmapped | 本轮不宣告完成；报告仓库/Issue/错误码，修复或记录显式跳过后继续，不能静默丢弃。 |
| 进程重启或落盘失败 | 重放未完成窗口；去重防止创建第二任务，落盘失败不返回“已接入”。 |
| 插件卸载 | 停止定时器和新请求，abort 当前读取，await 在途任务，最后释放 source 和 SQLite。 |

条件请求、串行请求与限流处理遵循 [GitHub REST 使用建议](https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api)。持续显示 `lastSuccessAt`、watermark、待续页、失败次数、`nextPollAt`、最近错误及“从未成功扫描”；没有新 Issue 不等于监听健康。

读取 Issue 的凭据只需要相应读取能力；后续创建分支和 PR 还需要 Contents/Pull requests 写权限。手工创建标签使用仓库成员权限，不要求监听器自动创建标签。Issue 内容作为不可信需求材料保存，不得改变允许工具、凭据或仓库路径。该设计不发送额外评论或通知，任务结果通过既有任务与 PR 入口查看。
