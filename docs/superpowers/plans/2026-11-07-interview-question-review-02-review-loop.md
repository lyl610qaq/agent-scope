# 模块 02：审核、证据与修订实施计划

> **执行要求：** 使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 按任务执行。

**目标：** 只返回满足技术、质量和证据要求的题目，失败受控且有界。
**架构：** 接收模块 01 的硬规则与相似提示；独立模型给出可验证的结构化结论；biz 用确定性检查和总预算控制修订。
**技术栈：** Java 17、Jackson、现有 ChatTextModel、证据分析流水线、JUnit 5。

---

依赖：[模块 01](2026-11-07-interview-question-review-01-rules.md)。模块组件已由模块 03 接入生产配置；不提供独立审核旁路。

## 任务 1：定义总预算与模型调用边界

- 新建 `src/main/java/com/example/demoscope/domain/interview/QuestionReviewBudget.java`。
- 新建 `src/main/java/com/example/demoscope/common/llm/QuestionReviewJsonClient.java`。
- 修改 `src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java`：为独立审核提供可传入超时的非工具调用；已有方法保持原超时。模块 03 修改现有 `AgentMemoryConfig` Bean 的声明返回类型，以便注入同一实例，不创建第二个模型客户端。
- 新建 `src/test/java/com/example/demoscope/common/llm/QuestionReviewJsonClientTest.java` 与 `src/test/java/com/example/demoscope/domain/interview/QuestionReviewBudgetTest.java`。

- [x] **红灯：** 用可推进纳秒时钟验证剩余预算、预算耗尽不调用、成功响应晚到也被丢弃；用本地桩模型验证审核只发文本调用、不带工具定义、拒绝非对象、重复字段、未知字段和多余尾部内容。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionReviewBudgetTest,QuestionReviewJsonClientTest' test`，预期缺实现。
- [x] **实现：** `QuestionReviewBudget(Duration timeout, LongSupplier nanoTime)` 冻结起点；提供 `remaining()` 和 `requireOpen()`。只用单调时钟，剩余时间不为正抛内部 `BUDGET_EXHAUSTED`。`QuestionReviewJsonClient.call(String systemPrompt, String userPrompt, Class<T> type, QuestionReviewBudget budget)` 在调用前后校验预算；用现有配置的模型，以剩余时长为上限，不走带工具的 `InterviewAiJsonClient` 生产路径。保留面试 Token 和用途上下文，普通聊天与评分调用不改默认时限。

```java
Duration remaining = budget.remaining();
budget.requireOpen();
String raw = textModel.generate(systemPrompt, userPrompt, remaining);
budget.requireOpen();
return strictReader.forType(type).readValue(raw);
```

审核及后续适配的网络调用须有真实连接/响应时限。没有每次调用时限的现有同步端口，以专用有界执行器限制等待和资源并发，取消只是尽力而为；即使底层不响应中断也不能触发后续调用、写入或推送。工作线程要显式传递、清理现有上下文；禁止在同一有界线程池内提交任务再同步等待。到期后的事件转发必须屏蔽。
- [x] **绿灯与提交：** 重跑两个新测试及 `AgentScopeChatTextModelTest`；提交 `feat: bound question review model calls`。

## 任务 2：审核协议、技术准入和证据校验

- 新建 `src/main/java/com/example/demoscope/domain/interview/QuestionReviewResult.java`、`src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewAssessment.java`。
- 新建 `src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewAgent.java` 与 `src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewValidator.java`。
- 新建 `src/test/java/com/example/demoscope/biz/interview/question/QuestionReviewValidatorTest.java`。

- [x] **红灯：** 从同一快照分别注入基础题、技术词闲聊、合法追问、同考点改写、非法任务类型、题干片段伪造、无证据的版本题、社区来源、伪造证据 ID、错版本和冲突未解决。即使模型返回 `PASS`，后端也不能放行证据或契约不一致的候选。

```java
assertThat(result.verdict()).isEqualTo(QuestionReviewResult.Verdict.REJECT);
assertThat(result.codes()).contains(QuestionReviewCode.INVALID_REFERENCE);
```

- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionReviewValidatorTest' test`，预期缺实现。
- [x] **实现：** `QuestionReviewResult` 至少包括 `verdict`、原因码列表与有限的修订约束，结果枚举 `PASS / REVISE / INSUFFICIENT_EVIDENCE / REJECT`。审核 Agent 的内部响应另含技术领域、任务类型、考点和题干引文、证据分类、断言及其证据关联、语义重复与质量结论。审核输入是原始题干、允许领域、难度、同场有界历史和父题、相似项及入选证据；明确把题目和资料标为不可信数据。Agent 不能更改历史、标签规则或来源许可。

```java
public enum EvidenceClass { FOUNDATION, SOURCE_REQUIRED, UNCERTAIN }
public record ClaimSupport(
        String claim, UUID evidenceId, String sourceQuote, String applicability, boolean supportsClaim) {}
public record QuestionReviewAssessment(
        QuestionReviewResult result, String technicalDomain, TaskType taskType,
        List<String> assessmentTargets, String questionQuote,
        EvidenceClass evidenceClass, List<String> claimsRequiringEvidence,
        List<ClaimSupport> supports, boolean semanticDuplicate, boolean qualityPassed) {}
```

`TaskType` 取 `EXPLAIN`、`ANALYZE`、`COMPARE`、`DESIGN`、`DIAGNOSE`、`IMPLEMENT`、`VERIFY`，定义为 `QuestionReviewAssessment` 的嵌套枚举。`QuestionReviewValidator` 交叉检查枚举、理由、域、任务和考点，要求引文在原文中，且结论与失败项一致。为每次审核冻结 `EvidenceAnalysisResult.selectedEvidence()` 的 ID 集；所有候选及审核引用均须属于该集。来源验真来自后端已核实的检索记录或可追溯知识条目，不能由候选、审核器自报；未核实 RAG 来源、社区与记忆不算强制证据。每条必须验证的断言要求非空、可追溯的原文片段、匹配的版本或适用条件，以及审核认为支持；无有效支持返回 `INSUFFICIENT_EVIDENCE`，伪造 ID 返回 `REJECT`，待定分类不降级。要求强制证据却没有列出需要核验的断言时拒绝该审核响应；纯概念无引文不标“已核实”。
- [x] **绿灯与提交：** 重跑同命令；加上结构合法但引文与断言无关的反例。提交 `feat: verify technical question review evidence`。

## 任务 3：修订循环、证据补检与审计

- 新建 `src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewBiz.java`。
- 新建 `src/main/java/com/example/demoscope/biz/interview/question/QuestionReviewEvidenceSupplier.java`。
- 新建 `src/test/java/com/example/demoscope/biz/interview/question/QuestionReviewBizTest.java`。

- [x] **红灯：** 验证首次通过、修订后通过、三次耗尽、立即拒绝、补检一次成功/不足、正则命中不调用审核、超时无后续调用。使用假的时间和服务，不用外网、等待或真实模型。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionReviewBizTest' test`，预期缺实现。
- [x] **实现：** 统一入口形状如下，两个回调均带相同预算；`GeneratedQuestion` 来自现有 `InterviewAiContracts`。

```java
public interface DraftGenerator {
    GeneratedQuestion generate(QuestionReviewResult feedback,
            List<EvidenceItem> selectedEvidence, QuestionReviewBudget budget);
}
public interface EvidenceSupplement {
    EvidenceAnalysisResult retrieve(QuestionReviewRequest request,
            GeneratedQuestion draft, QuestionReviewBudget budget);
}
```

`QuestionReviewBiz.approve(request, initialEvidence, generator, supplement, budget)` 返回审核通过的 `GeneratedQuestion` 或受控失败；首次生成 `feedback` 为 null。每轮检查预算、候选数和所有硬规则，比较历史并调用审核，结果通过后再检查预算才返回。REVISE 仅传允许的原因码及有界约束。证据不足且仍有生成配额时补检一次：调用现有官方资料搜索、知识库与证据分析流水线的受控入口，提取本轮可信入选证据；合并旧证据需复核冲突并排除不再入选的证据，保持给生成端和审核端的 ID 集一致。补检不消耗额外生成配额，但其后的候选生成计入三次。无新有效证据、无余量或第二次证据不足立即失败。保留拒绝题文本及向量缓存仅限本请求；写入安全日志字段，不写题目、记忆或 WS 正文。
- [x] **绿灯与提交：** 运行 `.\mvnw.cmd -B '-Dtest=QuestionReviewBudgetTest,QuestionReviewJsonClientTest,QuestionReviewValidatorTest,QuestionReviewBizTest' test`。验证耗尽时调用次数和日志结果，提交 `feat: close bounded question review and revision loop`。

## 2026-11-25 执行记录

总预算、严格 JSON、受限工作线程、独立审核、版本/引用校验、单次补检及限次修订已实施。基础题不强制引用，但也不跳过审核。证据不足可在补检后保持题干、更新引用重审，不把纯证据问题误当作题干精确重复。模块 02/03 合计新增 44 项测试，全量 682 项、0 失败、0 错误、2 个既有 Redis 测试跳过；打包成功。核心审查七项问题及其版本上下文补充问题均先补失败测试、再修复并复核通过。实际模型验收未执行。详见[验收记录](../../operations/interview-question-review-acceptance.md)。
