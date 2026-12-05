# Wiki 与 Issue 监听实现记录

记录日期：2026-12-05。实现分支为两个仓库的 `codex/agent-scope-wiki-issues`。插件工作树位于 `C:/Users/13211/Desktop/myproject/dsh-plugin/lylflow-wiki-issues`，目标项目工作树位于 `C:/Users/13211/Desktop/myproject/agent-scope-wiki-issues`。原工作区的未提交配置、SQL 和 IDE 文件保留。

## 已实现

Lylflow 新增固定 Git 提交来源清单、Java/XML/SQL/HTML 的有界发现、三级 Wiki 编译、不可变快照、同项目按需读取工具、持久任务读取预算、main 定期刷新、修订冲突保护和删除来源的投影清理。模型初始只接收概览，后续读取通过工具结果记录；真实子任务 Session 已验证 planning 中工具可达且结果可回放。

Issue 监听新增标签门槛、当前资格 GET、持久分页、重叠增量和全量补扫、双入口去重、仓库 ID 校验、速率限制处理及停止顺序。`/lylflow watch-status <projectId>` 返回成功时间、进度、下一次扫描和错误。webhook 超时会终止实际请求体读取。

SQLite 单调升级至 v3，并在升级已存在的 v1/v2 文件前创建校验过的版本备份。升级方法见插件 `docs/upgrade-guide/v0.2.1/wiki-issue-watch/guide.md`。

评测器提供内容、检索、轨迹、工具和结果五维评分，缺少证据不生成完整总分；提供按任务配对 bootstrap 和精确 McNemar。24 个试运行问题已列入 `docs/knowledge/evaluation/cases.jsonl`，尚未完成独立答案标注或真实模型实验。

## 实际验证

| 检查 | 结果 |
| --- | --- |
| JDK 21，隔离检出的七类 Java 聚焦测试 | 64 项通过，0 失败、0 错误、0 跳过。 |
| `mvnw.cmd -B test` | 682 项，0 失败、0 错误，2 项既有 Redis 集成测试跳过。 |
| `mvnw.cmd -B -DskipTests package` | 成功生成 Spring Boot JAR。 |
| 真实项目固定提交 `adf87ec2e3eb12a0ffdf2969f62202548ece7fa5` | 读取 41 个文件，编译并通过 Wiki provider 发布 59 页：L0 1 页、L1 8 页、L2 50 页。 |
| 实际三级读取 | 概览有 8 个模块入口；读取一个模块和 20 行证据，记录 2 次按需读取与 11616 字节。 |
| 真实 GitHub API，只读扫描 | 仓库 ID `1241265782` 与凭据权限有效；`dsh:implement` 存在；扫描成功，合格 Issue 数为 0，没有派发任务。 |

一份包含凭据样式文本的证据工具测试夹具未纳入 Wiki 来源清单，其余必需业务测试仍参与 Maven 检查；未关闭敏感内容检查。

插件 `pnpm run build`、`pnpm run typecheck` 均通过；最终 `pnpm exec vitest run` 为 52 个文件、104 项全部通过。聚焦测试、真实子任务 fixture 和最终插件回归的运行日志保存在插件工作树 `.execution/`。最初回归发现当前资格 GET 的旧夹具遗漏及 Git fixture 的并发超时，已通过本地 API 夹具和单次 Git 执行修复；验收以最终回归结果为准。

## 部署状态

本机生成的 Wiki 位于插件工作树 `.execution/agent-scope-smoke/knowledge/projects/repo-1241265782/`，属于隔离验证产物。常驻宿主配置尚未切换到新构建，Issue watcher 默认仍为 false。目标 main 还未包含 `docs/knowledge/manifest.json`；合入该清单并将插件安装到宿主、配置仓库及启用 watcher 后，才能持续自动接入标签 Issue。

未执行真实模型实现 Issue、创建验证 PR、合并验证 PR或三组对照实验；只读 GitHub 扫描、fixture 和既有 Java 单测不替代这些结果。部署完成前不能把本记录写成线上自动执行已生效。
