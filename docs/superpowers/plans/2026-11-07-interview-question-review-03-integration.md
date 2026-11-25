# 模块 03：面试接入与验收实施计划

> **执行要求：** 使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 按任务执行。

**目标：** 审核覆盖所有实际发布题目，成功提交后才能写题目相关记忆并发布。
**架构：** 面试编排产生无副作用的准备结果；业务层完成审核；service 使用现有事务及乐观版本锁提交。WebSocket 从已提交快照渲染。
**技术栈：** Spring Boot、现有 JDBC 仓储及 WebSocket、JUnit 5、Maven。

---

依赖：[模块 01](2026-11-07-interview-question-review-01-rules.md)、[模块 02](2026-11-07-interview-question-review-02-review-loop.md)。不引入生产审核旁路，不更改评分报告算法。

## 任务 1：候选与提交后记忆分离

- 修改 `src/main/java/com/example/demoscope/biz/interview/InterviewAgentOrchestrator.java`、`src/main/java/com/example/demoscope/biz/interview/InterviewTargetPromptBuilder.java`。
- 新建 `src/main/java/com/example/demoscope/domain/interview/PreparedInterviewTurn.java`、`src/main/java/com/example/demoscope/biz/interview/question/InterviewQuestionTurnBiz.java`。
- 修改 `src/test/java/com/example/demoscope/biz/interview/InterviewAgentOrchestratorTest.java`；新建 `src/test/java/com/example/demoscope/biz/interview/question/InterviewQuestionTurnBizTest.java`。

- [x] **红灯：** 构造初稿被拒、修订通过的主问题，以及初始评价产生错误追问、修订成功的场景。准备阶段 memory writer 调用为零；答案评价恰好一次；最终回调仅见已通过的题目。评分任务仍用既有流程。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=InterviewAgentOrchestratorTest,InterviewQuestionTurnBizTest,ScoreReviewBizTest' test`，预期缺接入。
- [x] **实现：** 将目标 Agent 调用后的 `remember` 与产生候选拆开。编排保留已有路由、分析证据、上下文，但不会对候选立即写记忆。主问题生成回调接收结构化修订意见；追问修订专用提示仅重写追问，保留评价文本、决策和能力标签。每次新题调用复用模块 02 的预算；路由、规划、检索、证据分析、Function Calling 轮次、向量和审核不能重置预算。对现有无截止时间入口添加题目专用传参/适配，而非仅给外层 Future 超时后放任内部循环继续调用。

```java
public record PreparedInterviewTurn<T>(
        T value, List<String> evidenceIds, List<String> questionTags,
        Optional<QuestionReviewBudget> publicationBudget,
        Consumer<InterviewSnapshot> afterCommit) {}
```

`InterviewQuestionTurnBiz.prepareMain(snapshot, mainQuestionNumber)` 返回 `PreparedInterviewTurn<GeneratedQuestion>`；`prepareAnswer(snapshot, question, answer, mayPublishFollowUp)` 返回 `PreparedInterviewTurn<AnswerEvaluation>`。编排先构造带 `EvidenceAnalysisResult` 的上下文并传入 `approve`；答案评价只运行一次，其初始追问作为首次候选，修订只生成新的 `GeneratedQuestion`。实际要发布追问时才调用共享审核；没有新题时 `publicationBudget` 为空，不补检、不修订。要发布的主问题和追问必须携带预算与各自核验后的不可变 `evidenceIds`，不盲继承父题引用。记忆回调使用最终文本及提交后快照，不再次调用出题模型。
- [x] **绿灯与提交：** 跑定向测试，验证审核期限不会被后续路由或工具调用重置。提交 `feat: prepare reviewed interview questions without side effects`。

## 任务 2：主问题和追问同时接入生产

- 修改 `src/main/java/com/example/demoscope/service/interview/InterviewService.java`、`src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`。
- 修改 `src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java` 的 `chatTextModel` 声明返回类型为 `AgentScopeChatTextModel`，保留 Bean 名和实例数量，验证既有接口注入。
- 修改 `src/test/java/com/example/demoscope/service/interview/InterviewServiceCreationTest.java`、`src/test/java/com/example/demoscope/service/interview/InterviewServiceAnswerTest.java`、`src/test/java/com/example/demoscope/config/interview/InterviewConfigTest.java`；同步改造总计划所列面试回归中的手工构造夹具及两类认证流程测试。

- [x] **红灯：** 验证主问题失败仍为 `QUESTION_GENERATION_PENDING`，已提交的上一答案保持；追问失败保持原题 `WAITING_FOR_ANSWER`、本次答案未新增；两种成功路径提交后写一次记忆；版本冲突或仓储异常不执行回调；达到追问上限不审核不会发布的追问。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=InterviewServiceCreationTest,InterviewServiceAnswerTest,InterviewConfigTest,JdbcInterviewRepositoryTest' test`，预期新断言失败。
- [x] **实现：** 将生产 service 构造替换为强制注入经审核的业务入口，不保留默认放行的构造器或 Bean。只有准备成功且未到期才能进入已有 `addMainQuestion` / `recordAnswerAndFollowUp` 事务。用现有 AI_UNAVAILABLE 错误类型和安全提示映射审核失败；不把证据/候选/修订意见返回客户端。成功提交后的记忆异常保留已提交题目，不重试出题，也不回滚。没有待发布题目的回答流程保留旧逻辑；需要等待下一主问题时，先使用现有记录答案事务，再启动该主问题的独立审核预算。

```java
prepared.publicationBudget().orElseThrow().requireOpen();
boolean committed = repository.addMainQuestion(id, userId, version, question, now);
InterviewSnapshot latest = reloadOrConflict(snapshot);
if (committed && latest.questions().stream().anyMatch(q -> q.id().equals(question.id()))) {
    try {
        prepared.afterCommit().accept(latest);
    } catch (RuntimeException failure) {
        log.warn("Interview question memory update failed");
    }
}
return latest;
```

以上回调只允许对本次成功提交且在返回快照中核实 ID 的题目执行，并隔离其异常；CAS 失败不调用。追问使用相同成功条件。默认值在绑定类中定义，部署方可使用 YAML 覆盖；不重命名主配置文件，也不在 `application.properties` 重复声明同一组默认值。在验收记录中提供部署示例：

```yaml
agentscope:
  interview:
    question-review:
      max-attempts: 3
      total-timeout: 120s
      semantic-top-k: 5
```
- [x] **绿灯与提交：** 重跑定向测试，并加 `InterviewServiceFinishTest`、`InterviewServiceToolCallingContextTest`、`AuthenticatedInterviewFlowTest`、`AgenticAuthenticatedInterviewFlowTest`。提交 `feat: require review before publishing interview questions`。

## 任务 3：流式、故障和真实样例联合验收

- 修改 `src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`、`src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java`、`src/test/java/com/example/demoscope/service/interview/InterviewStreamingFacadeTest.java`。
- 新建 `src/test/java/com/example/demoscope/biz/interview/question/QuestionReviewAcceptanceTest.java` 和 `docs/operations/interview-question-review-acceptance.md`。
- 保留 `src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java` 的快照渲染路径；仅在测试发现事件内容可泄露候选时，修改对应事件发送边界。

- [x] **发布边界回归：** 收集完整 WebSocket 帧和写库/记忆调用。审核失败不得含候选正文或审核内容；通过时只有已提交快照中的题目产生 delta。模拟工具/阶段事件含候选值、审核迟到和 CAS 失败，检查事件过滤与权威快照行为。

```java
assertThat(allOutboundFrames).noneMatch(frame -> frame.contains(rejectedDraft));
verify(memoryWriter, never()).write(any(), any());
```

- [x] **运行：** `.\mvnw.cmd -B '-Dtest=InterviewWebSocketHandlerTest,InterviewWebSocketHandlerToolCallTest,InterviewStreamingFacadeTest,QuestionReviewAcceptanceTest' test`。保留原有工具阶段状态与消息兼容断言。
- [x] **JVM 替身实现与验证：** 用固定样例验证以下全部决策；测试结果不仅检查结论，也检查 DB、记忆和文本帧。真实模型试运行单独执行，使用合成候选与受控证据，不上传用户面试记录。

| 样例 | 预期 |
| --- | --- |
| “你喜欢 Spring 吗？”、“介绍一下项目” | 技术准入拒绝。 |
| 基础概念无引用、无问号的实现任务 | 可通过技术及质量审核。 |
| 声称某版本特性的题无引用；引用了其他版本的段落 | 不放行，补检或退出。 |
| 伪造 ID、证据引文不匹配、合法引文但与断言无关 | 不放行。 |
| 改写的 HashMap 扩容题、同主题不同考点 | 只拒绝前者的重复。 |
| 父题相似但新增并发约束的追问、泄露答案的追问 | 前者可通过，后者修订。 |
| 超纲、占位符、非技术提示注入、审核超时 | 不发布；保留相应状态。 |

- [x] **JVM 回归与打包：** 运行 `.\mvnw.cmd -B test`、`.\mvnw.cmd -B -DskipTests package` 和 `git diff --check`，将真实数量和跳过原因写入验收记录。部署模型必须通过上述标注正反例；没有环境或模型未通过则登记未验收，不宣称可部署。
- [x] **代码审查与提交：** `test: verify question review publication boundaries`；独立规格、质量审查完成后再交付。

## 2026-11-25 执行记录

主问题和追问均通过强制 InterviewQuestionTurn 入口；生产构造和 Bean 不保留直通生成器。PreparedInterviewTurn 独立携带 questionTags，正式追问使用审核后的标签，答案 abilityTags 不改。记忆回调在提交成功后恢复用户、面试及请求元数据。贯穿真实编排、服务、仓储替身和 WebSocket 的四个回归场景通过；该组是接入后的回归测试，不声称在旧 WebSocket 实现上运行过红灯。服务门禁、标签、审计归属、预算等行为已按失败测试再实现/修复。

全量 682 项、0 失败、0 错误、2 个既有 Redis 测试跳过；主应用打包通过。接入审查两项问题已修复并只读复核通过，未启动应用或合并 main。详见[验收记录](../../operations/interview-question-review-acceptance.md)。

- [ ] 使用部署模型执行上表及验收记录中的真实标注题集：当前终端未配置模型密钥，未执行；JVM 替身测试不能替代此门槛。
