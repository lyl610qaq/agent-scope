# 出题审核接入与验收记录

日期：2026-11-25。工作分支：`codex/interview-question-review`。本文件记录代码接入，不表示已修改正在运行的进程或已合并主分支。

## 实际调用链

```text
HTTP / WebSocket
  -> InterviewService
  -> InterviewQuestionTurn（生产仅装配 InterviewQuestionTurnBiz）
  -> 预算约束的路由、检索、证据分析及目标 Agent
  -> QuestionReviewBiz
     -> 硬规则、精确重复
     -> 向量排序、完整有界历史
     -> 独立 ModelQuestionReviewAgent（同一模型客户端，无工具）
     -> 后端校验领域、考点、引用、适用版本及结论
     -> 限次修订 / 最多一次补检 / 通过 / 失败
  -> 原有事务及会话版本检查
  -> 核实本次新题或答案 ID
  -> 提交后记忆（恢复用户、面试和请求上下文）
  -> 从已提交快照渲染 WebSocket delta / snapshot / done
```

主问题与追问同时接入。生产 InterviewService 不再接受未审核的生成器、评价器组合，Spring 不再注册旧的两个直通 Bean。测试目录的 QuestionTurnFixtures 仅用于隔离原有服务单测，不进入生产制品。

## 已实现的约束

- 基础概念题允许无外部引用，但仍需独立审核技术任务、可评价考点、质量及语义重复；不标记为有证据证实。
- 草稿仍可 Function Calling；其阶段不预先强迫每一道基础题取得官方证据，最终分类和放行由独立审核完成。聊天和非草稿工具策略不因此取消。
- 组件行为、版本、配置及混合题必须取得入选证据。审核器不能自行生成证据；ID、原文引文和官方来源由后端核对。
- 官方证据仅认可后端 Tavily 工具已标记为官方资料、且 HTTPS 主机匹配可信组件配置的结果。未核实来源的知识库上传和论坛不能单独支撑强制证据题。
- 版本按断言的适用范围分别核对，并检查整题版本覆盖；比较多个版本不要求每一份资料包含全部版本。
- 所有支持引文均检查是否存在于原文，包括基础题。显式 REJECT 不会被重复或质量规则改为可重试。
- 审核 JSON 禁止重复字段、尾随内容、未知/缺失/空必填字段、数字枚举及标量类型强制转换。异常和超时均不放行。
- 默认最多三个候选，包括初次生成和两次修订；补检后生成仍计入次数。总预算默认 120 秒，路由、工具、检索、向量、审核及修订共用，不重置。
- 仅因证据不足的题干可在补检后保持文字不变、更新引用并重新完整审核。质量不合格的已拒题干仍进入本轮判重，不允许反复原样提交。
- 同一证据 ID 的后续撤选决定覆盖旧选择；相同 ID 却更改证据正文属于异常，不沿用旧引用。
- 追问修订只改题目，不重复评价用户答案；题目标签独立携带审核后的 questionTags，答案的 abilityTags 不被改写。
- 追问失败时，本次答案和追问均不提交，原题保持待答。用户重新提交属于新请求，不承诺跨请求缓存评价。
- 主问题失败保持待出题；若上一题答案已经提交，不回滚该答案。并发 CAS 失败方不写候选记忆、不发布自己的候选。
- 只有提交成功、并在权威快照核实本次 ID 后才调用记忆。记忆失败只日志记录，不回滚已提交问题、不重试出题。记忆继续使用原预算，余量不足时可能跳过更新。
- WebSocket 使用已有快照渲染方式逐段发送合格题，不直接转发草稿模型文本。工具阶段文本替换为固定安全消息；取消后的增量和阶段事件不再转发。

## 超时和资源

QuestionReviewExecutor 使用四个受限工作线程，不建立无限任务队列；饱和时受控失败，不能递归提交到同一执行器等待。用户、业务、用途及原始请求元数据显式传递并清理。

模型和 Tavily 请求使用剩余预算限制实际 HTTP 请求。没有逐次 deadline 的同步向量/存储端口由受限执行器限制调用方等待，超时标记取消并尽力中断；之后的模型、工具、外部步骤及发布前都检查预算。底层库若忽略中断，可能占用工作线程直到返回，不能声称强制终止该底层调用。不能通过增加无限线程或取消审核缓解饱和。

发布时限在开启存储事务前再次检查；已经开始的数据库事务及记忆写入继续遵循原有存储语义，不靠计时器撤销已经提交的数据。因此这里不是底层不可中断 I/O 的严格墙钟终止保证。

题目日志只增加会话关联、规则版本、尝试、原因码及降级状态，不记录原始候选或用户答案。Token 原始请求、工具及证据审计仍按既有策略记录；本次没有改变它们的留存规则或新增表。

## 配置

继续使用现有模型、向量、PostgreSQL、Redis 与鉴权配置。本次不增加接口、不切换登录方式、不依赖出题容器或 Temporal。

```yaml
agentscope:
  interview:
    enabled: true
    question-review:
      max-attempts: 3
      total-timeout: 120s
      min-length: 8
      max-length: 2000
      semantic-top-k: 5
      rule-version: question-review-v1
```

允许领域、标签、受限正则、技术/非技术标注样例也可通过同前缀覆盖。非法配置启动失败，无审核旁路开关。默认值在配置类型中定义，未在 application.properties 重复声明。既有面试总题数和追问次数规则不变。

模型继续读取 OPENAI_API_KEY、OPENAI_BASE_URL 和 AGENTSCOPE_OPENAI_MODEL_NAME。模型若不支持现有工具协议或不能稳定输出审核 JSON，调用会受控失败，而非跳过审核。强制官方证据题还需要已有 Tavily 及组件来源配置；未找到可靠资料时停止发布。

## 测试与审查

以下均是本地代码和替身协议验收，不等于部署模型的质量验收：

- 预算倒计时、取消、迟到响应、有界工作线程、禁止嵌套调度。
- 严格 JSON 格式、字段类型及实际模型 HTTP 超时参数；保留既有 Token 记录。
- 基础题无引用、版本题缺资料、错版本、多版本分别引用、论坛证据、伪造 ID/引文。
- 硬规则失败跳过审核、限次修订耗尽、单次补检及补检无新证据停止。
- 工具结果的证据进入审核；撤选生效；证据与缓存不跨请求。
- 工具 started 回调取消后不启动实际工具；流式回调取消后不转发迟到增量。
- 实际服务的主问题、追问、失败状态与提交后记忆。
- WebSocket 端到端：先拒绝非技术草稿再修订；仅已提交题目发送正文；失败无正文、快照或记忆；CAS 失败不泄候选；追问失败保留原题。
- 审核后题目标签与原答案标签不同仍正确落库；记忆模型保留用户和面试审计归属。
- 独立核心审查七项与接入审查两项问题已逐项补失败测试并修复，包含版本正文上下文的补充回归；两轮只读复核均确认原发现已闭合。审查本身没有运行测试，执行结果来自本分支实际 Maven 运行。
- 模块 02/03 新增 44 项 JVM 测试，包含 4 项服务到 WebSocket 的发布边界验收；全量 682 项，0 失败、0 错误、2 跳过。
- 跳过项为既有 RedisShortTermMemoryStoreIntegrationTest 和 RedissonUserSessionStoreIntegrationTest，未启用 REDIS_INTEGRATION；本轮没有跳过新的出题审核测试。
- 最终 Maven package 成功；git diff --check 无错误。没有启动或重启用户正在运行的主应用。

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=QuestionReviewBudgetTest,QuestionReviewJsonClientTest,QuestionReviewExecutorTest,QuestionReviewModelTimeoutTest,QuestionReviewBudgetContextTest,QuestionReviewValidatorTest,QuestionReviewBizTest,QuestionReviewEvidenceSupplierTest,InterviewQuestionTurnBizTest,QuestionReviewAcceptanceTest,InterviewReviewedPublicationTest,InterviewConfigTest' test
.\mvnw.cmd -B test
.\mvnw.cmd -B -DskipTests package
git diff --check
```

## 真实模型验收未执行

当前工具终端未设置 OPENAI_API_KEY，也未设置模型名/地址覆盖；未读取或输出密钥值，未调用外部付费模型。IDE 或其他部署进程的配置可能不同，不能据此断言它们没有凭证。

部署前须用目标模型和实际规则运行标注题集，至少包含“技术词闲聊”“泛项目介绍”“无问号实现任务”“同主题不同考点”“有效深化追问”“多版本比较”“伪造引用”“证据不足”“提示注入”和“超时”样例，记录模型名、规则版本、逐例结论及错误发布数。所有应拒绝样例不得被发布；正例不能仅因同主题或无外部引用被错误拒绝。未执行或未通过时，不宣称模型质量已经验收或可以直接上线。
