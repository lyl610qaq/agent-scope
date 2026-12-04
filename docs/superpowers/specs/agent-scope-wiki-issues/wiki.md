# Wiki 分层、来源与更新

[返回设计总览](../2026-12-04-agent-scope-wiki-issues-design.md) · [对应实施计划](../../plans/agent-scope-wiki-issues/wiki.md)

## 三级阅读

| 层级 | 内容 | 进入方式 |
| --- | --- | --- |
| L0 项目概览 | 项目用途、模块目录、关键不变量、当前快照、下一层链接。 | 任务开始时只提供本页和必要约束。 |
| L1 模块说明 | 模块职责、主要调用关系、输入输出、失败行为、测试和 L2 索引。 | 根据任务选择相关模块；允许多个模块，但有总预算。 |
| L2 证据与操作 | 固定提交源码、行号、测试、接口说明、变更记录；保留返回上层链接。 | 按符号、文件或页 ID 获取必要段落。 |

命名使用现有 `PageId` 可接受的种类。统一前缀为 `projects/repo-1241265782/`；L0 使用 `concepts/project-overview`，L1 使用 `components/<module-id>`，L2 使用 `sources/<stable-id>`、`decisions/<stable-id>`、`changes/<stable-id>`。不新增现有解析器无法接受的 `overview/` 或 `modules/` 种类。

网页端先用 Markdown 目录和链接实现逐层阅读；模型端通过新增 `lylflow_wiki_read` 工具获取页面片段。两者共享页面和版本。现有客户端的目录浏览、整页搜索不会自动产生模型分层加载。

## 首批模块

下表路径均相对于仓库根；Java 源码根为 `src/main/java/com/example/demoscope/`，测试根为 `src/test/java/com/example/demoscope/`。

| module-id | 入口与事实来源 | 初始说明重点 |
| --- | --- | --- |
| `chat-streaming` | `controller/chat/AgentChatController.java`、`ChatWebSocketHandler.java`；`service/chat/OpenAiAgentChatService.java`。 | 请求、上下文、证据、工具调用和流式输出如何连接。 |
| `interview` | `controller/interview/InterviewController.java`；`service/interview/InterviewService.java`、`InterviewStreamingFacade.java`。 | 创建、回答、提交、恢复与对外发布的先后关系。 |
| `question-review` | `biz/interview/question/InterviewQuestionTurnBiz.java`、`QuestionReviewBiz.java`、`QuestionRuleValidator.java`、`QuestionSimilarity.java`。 | 技术准入、重复检测、审核预算及主问题/追问发布条件。 |
| `evidence-rag` | `biz/evidence/EvidenceAnalysisPipeline.java`；`biz/rag/RagKnowledgeTool.java`。 | 证据归一化、筛选、分析、验证与引用；检索结果不自动成为可信结论。 |
| `tools` | `biz/tool/ToolCallingModelService.java`；`common/tool/`。 | 工具发现、执行限制、结果与记录的关联。 |
| `memory` | `service/memory/MemoryOrchestrator.java`；`biz/memory/`。 | 会话记忆与长期记忆的读取、更新和用户隔离。 |
| `auth-runtime` | `service/user/UserAuthService.java`、`service/runtime/AgentRuntimeConfigService.java`；`config/`。 | 身份、会话与运行配置职责；敏感值只说明来源，不复制。 |
| `build-storage` | `pom.xml`、`.mvn/wrapper/maven-wrapper.properties`；已跟踪的 `schema.sql`、`interview-schema.sql`、`user-schema.sql`。 | 构建版本、持久数据职责、测试依赖与启动前提。 |

初始人工核验重点包括 `InterviewReviewedPublicationTest`、`QuestionRuleValidatorTest`、`QuestionSimilarityTest`、`EvidenceAnalysisPipelineTest`、`ToolCallingModelServiceTest`、`MemoryOrchestratorTest` 和 `UserAuthServiceTest`。测试存在只说明覆盖意图，执行结果必须另有本次记录。

## 固定快照与事实来源

读取采用 `git ls-tree` 加 `git show <commit>:<path>`，或已有隔离检出；源码、行号和内容摘要都必须来自同一提交。只解析普通文件，拒绝符号链接、子模块、绝对路径和离开仓库的路径。

允许的默认范围为 `pom.xml`、Maven wrapper 版本文件、Java 源码及测试、已跟踪 SQL、静态界面源码和显式列出的 Markdown。排除 `.env`、应用 properties、`config/` 内部署材料、`data/`、`target/`、`.git/`、`.codegraph/`、`.worktrees/` 和日志；排除规则优先于允许规则。允许范围仍要做敏感内容检查，出现疑似凭据时阻断该文件生成并报告路径，不打印值。

每条事实来源至少包含 `repoId`、`commit`、`path`、`startLine`、`endLine`、`contentDigest`；行号针对固定提交计算。每页记录生成器版本、来源集合、内容摘要和生成时间。历史设计与代码冲突时，页中说明差异并以已核对代码为准；没有可核对证据的内容标记为未核实，不作为执行约束。

现有初始化需显式配置 `documents` 为 `docs/user-management-api.md` 和 `docs/operations/interview-question-review-acceptance.md`，避免缺失 README 导致失败。这两份材料只是启动种子，完整模块 Wiki 仍需新的源码编译阶段。长文按标题和完整片段分批，不能默默截断后发布完整性声明。

## 按需加载协议

新增配置 `wikiDisclosure`，字段及建议初值为 `overviewBytes=6000`、`moduleBytes=12000`、`detailBytes=16000`、`totalBytes=48000`、`maxReads=8`、`maxPagesPerBuild=128`、`maxSourceBytes=262144`、`maxBuildBytes=4194304`、`snapshotPollMs=300000`、`snapshotHistory=10`、`snapshotBytes=268435456`。均须在 Config 中校验；模型 token 成本另外实测，UTF-8 字节预算不冒充 token 预算。

`lylflow_wiki_read` 接收 `pageId`、可选的 `startLine` 和 `lineCount`。所属项目及快照由任务注入，不接受模型传入任意仓库目录。返回页 ID、层级、固定快照、所读行、来源、下一段位置和子页索引；单次与总量都受配置限制。使用已有工具结果日志保留实际可见文本；L0 初始输入同样走可回放的消息路径，不另开隐式上下文。

任务固定 `wikiSnapshotId`，继续读取时不会混入新版本。任务的代码基线与 Wiki 来源不同就返回过期提示，优先从当前固定代码基线核实；不得用“最新”别名掩盖版本差异。向量检索先选 L1 摘要，随后按需读 L2，不能恢复为把命中整页一次塞入初始提示。关键权限、编译/测试要求和发布条件始终放在可见约束中。

网页读者可通过同项目链接进入详情。工具结果的 Host 展示提供标题、版本、已读范围、截断提示；Web 展示只从记录的结果派生，不触发第二次未记录读取。跨项目、失效页和超预算分别返回结构化失败，并给出可继续的页 ID 或缩小读取范围的方法。

## 增量更新与发布

使用版本化来源清单建立“源码路径 → 证据页 → 模块页 → 概览”的反向关系。正式生成读取远端 main；合并事实已核验的 Lylflow 任务立即触发刷新，定期检查 main HEAD 捕获人工或外部 PR 合并。

内容未变化时保持页 ID 和摘要；变更重建受影响页及上层摘要。重命名由显式清单保留模块 ID，证据路径重新绑定；不能确定同一事实时按删除加新增处理。删除来源后先标记依赖事实过期，再从新快照索引移除，历史快照保留可审计记录。失败不得让旧内容冒充新提交。

生成在暂存区完成：先校验来源、同项目链接和字节预算，再通过现有 Wiki provider 的 revision/operation ID 写入、建立新 generation 索引，最后原子切换活动清单。崩溃前未切换的 generation 不提供给新任务；重启按持久检查点续作。现有 provider 只有单页写入保证，因此整组发布与固定快照读取必须新增，不能声称已有跨页原子事务。

人工编辑继续使用 provider 的修订检查。自动生成遇到人工修改时保留当前有效版本，将冲突列入待处理项；不能以重新初始化覆盖。第一阶段采用 `exclusiveWiki=false`，所有自动写入仍经过现有写入队列。旧快照的删除必须等待引用任务结束，并遵循配置保留数量；磁盘预算不足时阻断新生成而不删除仍被引用的内容。
