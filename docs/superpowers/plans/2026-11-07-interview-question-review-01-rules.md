# 模块 01：规则与语义比较实施计划

> **执行要求：** 使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 按任务执行。

**目标：** 构建独立可测的题目规则及有界的相似题提示。
**架构：** domain 承载不可变请求，config 绑定部署策略，biz 负责规则与比较。向量只提供提示，不能决定题目通过。
**技术栈：** Java 17、Spring Boot 配置绑定、RE2/J 1.8、现有 EmbeddingClient、JUnit 5。

---

## 任务 1：冻结输入、配置和原因码

- 新建 `src/main/java/com/example/demoscope/domain/interview/QuestionReviewRequest.java`：类型、历史与候选题上下文。
- 新建 `src/main/java/com/example/demoscope/config/interview/QuestionReviewProperties.java`：绑定 `agentscope.interview.question-review`。
- 新建 `src/main/java/com/example/demoscope/constant/interview/QuestionReviewCode.java`：固定内部原因码。
- 新建 `src/test/java/com/example/demoscope/config/interview/QuestionReviewPropertiesTest.java`。

- [x] **红灯：** 绑定默认与自定义值，断言默认 `maxAttempts=3`、`totalTimeout=120s`；非法超时、负数、倒置长度范围、非法正则及空白标签均不能通过校验。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionReviewPropertiesTest' test`，预期缺类型或失败断言。
- [x] **实现：** 配置包含 `maxAttempts`、`totalTimeout`、`minLength`、`maxLength`、`allowedDomains`、`allowedTags`、`blockedPatterns`、`semanticTopK`、`ruleVersion` 和可选标注样例。建议初始长度 8～2000 个码点、候选数 5；领域默认覆盖设计范围，标签表以项目现有标签和领域为基线。部署配置可覆盖，不接收请求值。不设关闭审核开关。对输入长度先限界，再执行预编译且不含无界嵌套重复的维护者模式。

```java
public record QuestionReviewRequest(
        InterviewSnapshot snapshot, InterviewQuestion.Type type,
        int mainQuestionNumber, InterviewQuestion parent) {}
```

构造器校验快照非空、题号 1～5；主问题无父题；追问必须引用同快照所属、同主问题编号的有效父题。当前请求内的已否决候选由循环持有，不并入历史快照。原因码冻结为 `INVALID_SHAPE`、`TAG_NOT_ALLOWED`、`PATTERN_MATCH`、`EXACT_DUPLICATE`、`SEMANTIC_DUPLICATE`、`NOT_TECHNICAL`、`QUALITY_MISMATCH`、`INVALID_REFERENCE`、`EVIDENCE_REQUIRED`、`INVALID_REVIEW`、`BUDGET_EXHAUSTED`、`UPSTREAM_UNAVAILABLE`、`REJECTED`。
- [x] **绿灯与提交：** 重跑同命令；预期通过。提交 `feat: define question review rule contracts`。

## 任务 2：题干硬规则与精确重复

- 新建 `src/main/java/com/example/demoscope/biz/interview/question/QuestionRuleValidator.java`。
- 新建 `src/test/java/com/example/demoscope/biz/interview/question/QuestionRuleValidatorTest.java`。

- [x] **红灯：** 参数化覆盖超长、未知标签、未替换模板、明确答案标记、纯空白、重复历史和重复已拒候选。另测包含技术名词的闲聊不会被关键词放行，使用代码标点且无问号的技术任务不被硬规则误杀。

```java
assertThat(rules.check(request, candidate, rejected))
        .contains(QuestionReviewCode.EXACT_DUPLICATE);
```

- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionRuleValidatorTest' test`，预期缺实现。
- [x] **实现：** `check(QuestionReviewRequest, GeneratedQuestion, List<String>)` 返回不可变原因码列表，先判结构、长度，再判标签、正则和精确重复。使用 `text.replace("\r\n", "\n").replace('\r', '\n').strip()` 规范化，SHA-256 命中再比较文本，保留大小写、符号、否定和版本。精确重复覆盖父题，但父题高相似仅进入语义复核。候选内容合法性和技术准入不由正则单独决定。
- [x] **绿灯与提交：** 重跑同命令；验证带不同版本号、否定词或代码条件的两个文本不会被判精确重复。提交 `feat: validate question draft hard rules`。

## 任务 3：语义候选与有界降级

- 新建 `src/main/java/com/example/demoscope/biz/interview/question/QuestionSimilarity.java`。
- 新建 `src/test/java/com/example/demoscope/biz/interview/question/QuestionSimilarityTest.java`。

- [x] **红灯：** 假向量覆盖稳定 TopK、缓存命中、父题相似、技术/非技术标注示例分组、零向量、维度不符、NaN 及调用异常。预期降级后仍提供完整有界文本历史供审核，不返回“自动通过”。
- [x] **运行：** `.\mvnw.cmd -B '-Dtest=QuestionSimilarityTest' test`，预期缺实现。
- [x] **实现：** 注入现有 `EmbeddingClient`。`compare(String candidate, List<String> history, List<String> rejected, Map<String,float[]> requestCache)` 返回 `Result(List<String> ranked, List<String> historyForReview, List<String> technicalExamples, List<String> nonTechnicalExamples, boolean degraded)`。本轮缓存不跨请求或用户；标注样例分组排序，不混入历史判重。验证向量有限、非零、同维；余弦排序同分按原顺序，取 TopK。无比较对象时不调用向量模型；失败返回空排序及示例列表，但仍携带全部有界历史和本轮已拒文本，不吞后续模型审核。01 仅定义适配面，02 负责把时限注入实际向量调用。
- [x] **绿灯与提交：** 重跑三个新测试类，预期全通过。提交 `feat: rank similar interview questions`。

模块交付仅为可测试规则组件；不新增服务 Bean，不修改面试运行路径。

## 2026-11-24 执行记录

模块 01 三个任务已按红绿步骤落地；初次新增 25 项测试通过，全量 636 项、0 失败、0 错误、2 个既有 Redis 集成测试跳过，主应用打包通过。三个初始代码检查点为 `56d3de1`、`89e8c75`、`c06dff8`。独立审查后再补红灯并修复正则与比较边界问题，专项测试增至 27 项且通过。正则实际使用固定 RE2/J 1.8，安全性不依赖手写语法扫描；额外保留有界、无分组量词的部署子集。补充了当前父题、历史归属、数量和 ID 唯一性测试。初始检查点未装配生产 Bean；2026-11-25 模块 02/03 已实施并接入生产配置。最新回归和复核见[实施记录](../../operations/interview-question-review-progress.md)。
