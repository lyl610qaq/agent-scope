# Issue 监听实施计划

> **执行要求：** 使用 superpowers:executing-plans 按任务执行；复选框只记录实际实现。

**目标：** 让持续开放且带 `dsh:implement` 标签的 Issue 最终进入同一 Lylflow 任务，并在掉线、限流和重启后恢复。

**架构：** 扩展现有 GitHub API 和来源规范化，在 Host 内增加生命周期管理的扫描器，复用 intake 与 source 句柄。

**技术栈：** TypeScript、Zod、GitHub REST/webhook、SQLite、Vitest。

---

[返回实施总览](../2026-12-04-agent-scope-wiki-issues.md) · [设计依据](../../specs/agent-scope-wiki-issues/issues.md)

本页文件均相对于 Lylflow。扫描器是产品内能力，不创建 Codex 定时自动化；配置、错误和恢复状态由 Lylflow 拥有。

## 任务 1：分页 API 与候选校验

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 修改 | `src/github/api.ts` | 保留现有 JSON request 入口；新增有状态码/响应头的 GET 入口，处理 304、限流、取消与响应字节预算。 |
| 修改 | `src/github/issue-source.ts` | labels、pull_request 和当前 Issue 资格校验；统一 webhook 与扫描提交字段。 |
| 新增 | `src/github/issue-pages.ts` | 固定查询、Link、ETag 缓存与同 origin 校验。 |
| 新增测试 | `tests/github-issue-pages.spec.ts` | 分页、304 元数据、限流和错误响应。 |

新增响应类型采用可判别 union，不能把 304 当 JSON 解析失败或空列表：

```ts
type IssuePageResponse =
  | { kind: 'page'; items: unknown[]; next: string | null; serverDate: string; etag?: string }
  | { kind: 'not-modified'; etag: string; serverDate: string }
  | { kind: 'rate-limited'; retryAt: number }
```

`items` 在此 HTTP 入口仍为待校验 JSON，随后逐条用 Issue schema 转成规范化类型。其它 HTTP 错误抛出保留 cause 的 `LylflowError`；权限、404、响应过大、非法分页地址不可伪装为成功。

- [ ] 编写两页且含 PR 的响应 fixture，断言只提交 Issue；第二页即使较短，只按 Link 判断结束。
- [ ] 增加 304、有 ETag 无分页缓存、跨 origin Link、重定向和畸形 JSON 测试；执行 `pnpm exec vitest run tests/github-issue-pages.spec.ts` 确认新入口缺失而失败。
- [ ] 实现响应元数据读取、输入字节上限及串行页请求；当前 API 版本保持统一，不在此任务顺带升级所有 GitHub 请求版本。
- [ ] 对候选重新 GET 当前 Issue；开放且有共同标签时才创建规范化输入；同秒不同正文通过内容摘要区分 delivery key。
- [ ] 运行新增测试和既有 `tests/github-webhook.spec.ts`、`tests/github-delivery.spec.ts`，更新接口文档后提交。

## 任务 2：持久扫描器

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 新增 | `src/github/issue-watch.ts` | 一轮扫描、配额、恢复、延迟调度和停止。 |
| 新增 | `src/github/issue-watch-state.ts` | 持久记录 schema、进度推进与健康状态。 |
| 修改 | `src/config.ts` | 增加设计规定的 issueWatch 配置与交叉校验。 |
| 新增测试 | `tests/github-issue-watch.spec.ts` | 重启、双入口去重、分页失败、限流及总量边界。 |

记录保存在既有 SQLite `records` 的 `github-issue-watch` 集合，key 为 sourceId/projectId；schema version 为 1。SQLite 版本由 [Wiki 计划任务 2](wiki.md#任务-2分层编译与一致发布) 统一升级到 3；若独立先交付本任务，迁移所有权随之转移，同一版本不能在两个提交中各自定义不同 SQL。

```ts
type WatchState = {
  version: 1
  sourceId: string
  projectId: string
  watermark: string | null
  sweep: null | {
    phase: 'fetching' | 'complete'
    startedAt: string
    query: string
    next: string | null
    fullScan: boolean
  }
  lastSuccessAt: string | null
  lastFullScanAt: string | null
  nextPollAt: number
  failures: number
  lastError: null | { code: string; message: string }
}
```

状态必须区分“未开始”和“末页待提交完成”，不能只用 next=null 推断成功。每页条目按 intake 返回值接受：`accepted` 或 `duplicate` 才算接入完成；当前 GET 已确认不再合格也算已检查，`unmapped` 阻断。页内崩溃可重放整页，不需要持久保存每条正文副本。只有整页处理完成才保存下一页；页中耗尽预算则保存当前页重放，并校验每轮条目预算至少容纳一整页以保证进展。成功后推进服务器时间 startedAt，后续重叠增量和定期全量扫描补偿分页移动。

- [ ] 添加确定性 fixture：第一页提交后进程退出；重新启动读取同一 SQLite，任务总数不增加，第二页完成前 watermark 不变。
- [ ] 添加反例：第二页 500、intake 抛错、unmapped、响应超限；断言 lastSuccessAt 不更新且可见失败。执行 `pnpm exec vitest run tests/github-issue-watch.spec.ts` 观察失败。
- [ ] 实现完整扫描与增量扫描；使用注入时钟/调度器测试等待，不依赖真实 sleep；每个测试独立临时数据库和 GitHub fixture。
- [ ] 实现 ETag 按完整 URL 缓存，304 仅重用已完成处理的页面；保持同一页成功处理与进度写入的崩溃重放安全性。
- [ ] 添加同 updated_at、跨页移动、超过 20 页、超过单轮 Issue 数、页中耗尽、服务器/本地时钟偏差、重叠窗口及定期全量补扫测试；断言持续合格的 Issue 最终纳入。
- [ ] 添加 401/权限型 403/404 停止、429/reset 退避与取消测试；聚焦测试通过后提交。

扫描器对当前代码和未来部署都必须有边界：每页/每轮字节和条目限额、请求超时、持久记录限额；达到预算是“未完成待继续”，不能直接标记健康扫描完成。

## 任务 3：装配、状态与停机

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 修改 | `src/index.ts` | 将 built-in GitHub source 句柄传入 watcher；注册 effects；统一停止顺序。 |
| 修改 | `src/github/issue-source.ts`、`src/index.ts` | webhook 候选资格与 watcher 共用；opened/reopened 补齐；编辑只触发补扫。 |
| 修改 | `README.md`、`config.example.json` | 部署、标签、权限、状态查看和恢复示例；默认 enabled=false。 |
| 新增测试 | `tests/github-watch-lifecycle.spec.ts` | 卸载、重新装配、在途持久化和句柄释放。 |
| 修改测试 | `tests/lifecycle.spec.ts`、`tests/github-webhook.spec.ts`、`tests/intake.spec.ts` | 现有生命周期、签名拒绝、双入口与任务幂等回归。 |

watcher 状态通过新增 `/lylflow watch-status <projectId>` 命令查询，遵循现有 operator session 限制；返回仓库、enabled、lastSuccessAt、下一轮时间、续扫状态和脱敏错误。首期复用命令输出，不扩展侧边栏。配置变更后的重启会重新验证仓库和标签；不存在标签时提示创建步骤。

- [ ] 编写 watcher 与 webhook 同时接入同一 Issue 的测试：两个不同 delivery key 只创建一个 task，source 不重复注册。
- [ ] 编写卸载顺序测试：停止调度 → abort HTTP → await 扫描与持久提交 → 关闭 source → 关闭 SQLite；在提交挂起时不得提前释放数据库。运行 `pnpm exec vitest run tests/github-watch-lifecycle.spec.ts tests/lifecycle.spec.ts` 确认失败。
- [ ] 使用 `ctx.effect()` 管理 watcher，启动失败回滚已注册效果；暴露结构化状态命令和默认可见错误。
- [ ] 在 `src/config.ts` 增加 `webhook.intakeTimeoutMs` 并校验小于 10 秒；使签名处理、当前资格 GET 和持久接入共享截止时间。成功持久化返回 202，不合格返回 204，超时返回失败并保留可见错误，由轮询补扫；不得后台继续处理后仍报告同步成功。
- [ ] 验证重复启停没有双定时器、残留请求或二次关闭；用 mock HTTP 与临时 SQLite 跑完整恢复用例。
- [ ] 运行所有本页聚焦测试、`pnpm run typecheck` 和 `pnpm run build`；README 同步后提交。

此时仍保持 enabled=false。真实标签操作和启用顺序由[验收计划](acceptance.md)负责，不能把 fixture 接入成功写成线上已监听。
