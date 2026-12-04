# Wiki 实施计划

> **执行要求：** 使用 superpowers:executing-plans 按任务执行；复选框只记录实际实现。

**目标：** 从固定提交构建可追溯的三级 Wiki，让 DSH 工程任务按需读取源码证据。

**架构：** 版本化来源清单驱动编译；Wiki provider 继续拥有写入；快照目录与 manifest 决定模型读取的一致版本。

**技术栈：** TypeScript、Zod、Git、SQLite、现有 Wiki provider、DSH 工具与 Session。

---

[返回实施总览](../2026-12-04-agent-scope-wiki-issues.md) · [设计依据](../../specs/agent-scope-wiki-issues/wiki.md)

除明确写为 agent-scope 的路径外，下列文件均相对于 Lylflow 仓库。新增文件是计划交付物，当前尚不存在。

## 任务 1：来源清单与 Java 上下文

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 新增，agent-scope | `docs/knowledge/manifest.json`、`docs/knowledge/README.md` | 八个模块的稳定 ID、显式入口、测试和排除规则；解释来源清单的维护方式。 |
| 修改 | `src/config.ts`、`src/repository-context.ts` | 新增 `knowledgeManifest` 和 `wikiDisclosure` 配置；读取 Java/XML/SQL/HTML，识别 pom；排除构建输出与部署文件。 |
| 新增 | `src/wiki/source-manifest.ts`、`src/wiki/source-snapshot.ts` | Zod 校验清单；从固定 Git 对象读取，生成可核对的来源记录。 |
| 测试 | `tests/wiki-source-snapshot.spec.ts`、`tests/repository-tools.spec.ts` | 固定提交、路径约束、Java 可发现性、大小和敏感内容处理。 |

清单 schema 使用以下字段；实现时填入设计中的全部八个模块，本片段展示一条完整模块记录：

```json
{
  "version": 1,
  "repoId": "1241265782",
  "overviewPage": "concepts/project-overview",
  "modules": [{
    "id": "question-review",
    "title": "面试问题审核",
    "sources": [
      "src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewBiz.java",
      "src/main/java/com/example/demoscope/biz/interview/question/QuestionSimilarity.java"
    ],
    "tests": [
      "src/test/java/com/example/demoscope/biz/interview/question/QuestionSimilarityTest.java",
      "src/test/java/com/example/demoscope/service/interview/InterviewReviewedPublicationTest.java"
    ]
  }],
  "exclude": ["**/*.properties", ".env*", "config/**", "data/**", "target/**"]
}
```

配置缺少 manifest 时保留现有 Markdown 初始化；明确配置但文件不存在、repoId 不符、路径重复或 module-id 冲突则失败。部署选择采用的完整八模块清单，不能自动默认为仅此示例。

- [ ] 在临时 Git 仓库提交一份 Java 与 pom，随后修改工作区；新增测试断言来源读取返回已提交内容，工作区修改不进入 Wiki。
- [ ] 增加源码可发现性测试：现有 `readRepository` 从目录能发现 Java，排除 `target/` 和 properties；执行 `pnpm exec vitest run tests/repository-tools.spec.ts tests/wiki-source-snapshot.spec.ts`，确认新增用例因缺少实现失败。
- [ ] 实现 Git 文件类型、清单和字节校验；拒绝 `../`、绝对路径、symlink、超预算和疑似凭据。敏感内容错误只返回路径与错误码。
- [ ] 按 schema 填入全部模块；从固定提交核验每条 source/test 路径；重复运行上述聚焦测试。
- [ ] 更新 README 配置说明，检查 diff 后仅提交本任务文件。

核心来源记录在 `source-manifest.ts` 中定义，文件与持久数据入口使用对应 Zod schema，不靠类型断言相信 JSON：

```ts
type SourceRef = {
  repoId: string
  commit: string
  path: string
  startLine: number
  endLine: number
  contentDigest: string
}
```

字符串身份沿用现有解析后的 repo/PageId 类型；新增快照 ID 使用 Zod brand。`SourceRef` 是字段说明，生产导出类型从校验 schema 推导。

## 任务 2：分层编译与一致发布

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 新增 | `src/wiki/disclosure.ts` | 层级、页面模板、来源支持性和链接校验；输出有界页集合。 |
| 新增 | `src/wiki/snapshots.ts` | immutable 内容快照、活动 manifest、引用保留、构建检查点与恢复。 |
| 修改 | `src/wiki/provider.ts`、`src/wiki/vector-index.ts`、`src/wiki/index-jobs.ts` | 按快照/页摘要读写；索引限定快照；保留人工修订检查和迟到结果校验。 |
| 修改 | `src/stages.ts`、`src/index.ts`、`src/sqlite-store.ts` | 接入初始化、合并更新、定期 main 变更发现；迁移与卸载。 |
| 新增测试 | `tests/wiki-disclosure.spec.ts`、`tests/wiki-snapshots.spec.ts` | 分层链接、增量失效、崩溃恢复和固定版本读取。 |

快照目录由 Wiki provider 管理，放在项目目录内的 `snapshots/<snapshotId>/`，不允许调用方直接拼接任意目标路径。页 ID 仍然不含快照 ID；manifest 将稳定页 ID 映射到该快照内容摘要及层级。SQLite 新集合使用 `wiki-snapshots`、`wiki-active-snapshot`、`wiki-snapshot-refs` 和 `wiki-builds`，每条记录有 `version: 1`；大型页体放文件，记录遵循现有 `maxRecordBytes`。

改变读取和恢复语义时，将 SQLite `user_version` 从当前 2 单调升级到 3，保留原数据库备份并验证迁移；旧插件须拒绝 v3，不提供不安全降级。Wiki 与 Issue 子计划共享此迁移，只由本任务集中拥有版本号和备份实现；同时更新插件升级文档。

发布顺序固定为 `collect → compile → validate → stage pages → index snapshot → activate`。模型读取和新任务仅使用 active manifest；兼容现有客户端的逐页投影可稍后同步，但必须显示版本及同步中状态，不能把混合投影称为原子发布。若客户端无法可靠展示此状态，首期在整组同步期间拒绝该项目读操作并返回可重试状态。

- [ ] 增加测试：L0 只含摘要和链接，L1 指向可读取 L2，每个必要断言有固定来源；断言非法种类和跨项目链接被拒绝。
- [ ] 在每个发布阶段设置故障注入；断言重启后 active 仍为旧完整快照，或新完整快照，不能混合；执行 `pnpm exec vitest run tests/wiki-disclosure.spec.ts tests/wiki-snapshots.spec.ts` 观察失败。
- [ ] 实现快照写入、digest 校验、索引完成标识及事务内激活；通过已有 provider 接收修订，不新增第二个文件写入者。
- [ ] 修改单文件只重建依赖证据和祖先；删除来源后新快照不得继续召回旧事实；人工改页冲突保留当前版本并阻断覆盖。
- [ ] 为 main 定期检测复用生命周期调度与 Git transport；无 HEAD 变化不调用模型；外部合并也刷新，而未合并 PR 不刷新正式事实。
- [ ] 添加 v2→v3 迁移、重复迁移、备份失败和旧版本拒绝测试；验证引用中的旧快照不会被历史清理删除。
- [ ] 运行上述测试及 `tests/wiki-init.spec.ts`、`tests/wiki-writeback.spec.ts`、`tests/wiki-conflicts.spec.ts`、`tests/wiki-migration.spec.ts`，更新升级说明后提交。

新增 `snapshotHistory=10` 和 `snapshotBytes=268435456` 配置建议值，用于快照保留与总磁盘预算；实际部署可调整。达到限制时先清理未引用历史快照，仍不足则阻断生成，保留当前可读版本和错误状态。

## 任务 3：模型逐层读取与呈现

| 操作 | 文件 | 职责 |
| --- | --- | --- |
| 新增 | `src/wiki/read-tool.ts` | `lylflow_wiki_read` 的参数、输出、有界读取、失败和纯呈现。 |
| 修改 | `src/dsh-agents.ts`、`src/repository-tools.ts`、`src/stages.ts` | 向任务绑定快照；注册读取工具；初始只注入 L0，替换原整页召回注入。 |
| 新增测试 | `tests/wiki-read-tool.spec.ts` | 层级、参数、总预算、跨项目、旧快照、工具失败码。 |
| 修改测试 | `tests/agent-loop-prompt.spec.ts`、`tests/requirement-wiki-loop.spec.ts` | 模型可见内容、回放与端到端闭环。 |

工具参数为 `pageId`、`startLine`（默认 1）、`lineCount`（受单次预算限制）。返回字段采用以下协议；所有输出都通过现有 tool/result 持久化：

```ts
type WikiReadResult = {
  pageId: string
  title: string
  level: 0 | 1 | 2
  snapshotId: string
  sourceCommit: string
  startLine: number
  endLine: number
  text: string
  sources: SourceRef[]
  children: { pageId: string; title: string; summary: string }[]
  nextLine: number | null
  truncated: boolean
}
```

`SourceRef` 由任务 1 的 schema 导出；页面、快照 ID 在生产协议中使用对应 branded 类型。错误扩展现有 `LylflowError`，至少覆盖 `WIKI_PAGE_NOT_FOUND`、`WIKI_PROJECT_MISMATCH`、`WIKI_SNAPSHOT_STALE`、`WIKI_READ_BUDGET`，完整 code 带已有 `LYLFLOW_` 前缀。

- [ ] 编写测试：初始提示不含 L2 页体；读取一个模块及一页证据只产生对应记录；重复读取计入 maxReads 和总字节。
- [ ] 编写负例：其他项目页、无效行号、失效快照、超预算；断言结构化错误而非成功样式文本。运行 `pnpm exec vitest run tests/wiki-read-tool.spec.ts tests/agent-loop-prompt.spec.ts` 确认缺失能力导致失败。
- [ ] 实现工具及任务绑定。planning 的允许工具集合必须包含此只读工具；不能因现有 `allow: []` 或 implementationTools 白名单使工具不可达。用真实工具注册测试验证可调用性。
- [ ] Host presenter 显示标题、版本、行范围与截断；Web 使用持久结果。源码定位和子页索引只引用当前项目；工具输出不泄露绝对宿主路径。
- [ ] 新增可重放 Session fixture，确认 L0、工具参数、实际页体、错误和终止均可重建；有意改变的模型提示更新对应期望值。
- [ ] 运行聚焦测试及 `tests/requirement-wiki-loop.spec.ts`；记录初始输入 token 与总读取字节，更新文档后提交。

完成 01 后可独立验收 Wiki。Issue 监听尚未完成时，不能把手工查询 Wiki 的成功记成 Issue 流程成功。
