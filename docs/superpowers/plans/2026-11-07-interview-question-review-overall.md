# 面试出题审核总体实施计划

> **执行要求：** 使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 按任务执行。复选框只记录实际完成的工作。

**目标：** 主问题和追问都经过技术准入、质量、重复与证据审核，通过并成功提交后才发布。
**架构：** biz 负责审核和修订，service 负责会话状态与提交，common 封装模型及外部调用。复用既有面试事务、记忆写入和 WebSocket 快照渲染。
**技术栈：** Java 17、Spring Boot 4.0.6、Jackson、现有模型与 EmbeddingClient、Maven、JUnit 5。

---

设计依据：[2026-11-05 出题审核设计](../specs/2026-11-05-interview-question-review-design.md)，提交 `7639790`。已确认追问审核耗尽时本次答案和追问均不提交，保留原待答状态。工作分支 `codex/interview-question-review`；与沙箱分支独立。

## 模块和依赖

| 顺序 | 模块 | 交付物 | 依赖与发布边界 |
| --- | --- | --- | --- |
| 01 | [规则与语义比较](2026-11-07-interview-question-review-01-rules.md) | 配置、题目输入、硬规则、精确判重、向量排序与降级 | 单测可独立运行；不接生产。 |
| 02 | [审核、证据和修订](2026-11-07-interview-question-review-02-review-loop.md) | 独立审核、证据准入、受控补检、共享时限与修订循环 | 依赖 01；不接生产。 |
| 03 | [面试接入与验收](2026-11-07-interview-question-review-03-integration.md) | 主问题与追问接入、提交后记忆、流式保护、联合回归 | 依赖 01、02；主问题与追问同时装配，不允许只接一条路径上线。 |

01 独占规则配置类型，02 使用其值；03 独占生产 Bean 装配和面试服务改动。01、02 均不能用临时放行 Bean 接进生产。默认最多三次候选（含首次），共用默认 120 秒；补检最多一次且不重置预算。基础题可无引用，组件行为、版本、配置或混合题不可缺证据。评分报告仍由原有 ScoreReviewBiz 处理。

## 基线与执行检查点

- [x] 在 `7639790` 建立独立工作树，保留主工作区修改。
- [x] 在 JDK 21 上运行现有六个面试测试类，共 41 项，0 失败、0 错误、0 跳过。
- [x] 2026-11-24 模块 01 的规则、配置和向量降级红绿测试通过：新增 27 项，审查问题已修复并复核，未接生产。
- [x] 2026-11-25 模块 02 的证据验证、审核协议、修订和截止时间测试通过；审查问题已修复并复核。
- [x] 2026-11-25 模块 03 的主问题、追问、失败及并发闭环通过；服务到 WebSocket 的候选发布边界回归通过。
- [x] 2026-11-25 本地全量回归 682 项，0 失败、0 错误、2 个既有 Redis 集成测试跳过；主应用打包通过。
- [x] 模块 01 最终检查点回归：638 项，0 失败、0 错误、2 个既有 Redis 集成测试跳过；打包通过。此项不代替模块 03 后的最终回归。
- [ ] 使用实际部署模型与规则组合运行标注样例，记录逐项结果，再允许部署。

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B '-Dtest=InterviewServiceCreationTest,InterviewServiceAnswerTest,InterviewAgentOrchestratorTest,InterviewConfigTest,InterviewWebSocketHandlerTest,ScoreReviewBizTest' test
.\mvnw.cmd -B test
.\mvnw.cmd -B -DskipTests package
git diff --check
```

上述 JVM 测试、打包及 diff 检查均已运行。使用部署模型的标注题集验收与 JVM 测试分别记账；当前终端没有模型密钥，真实题集未执行，不能以桩模型代替。实现与运行边界见[验收记录](../../operations/interview-question-review-acceptance.md)。

## 设计覆盖

| 设计要求 | 实施验证 |
| --- | --- |
| 技术领域、技术任务、可评价考点 | 01 的规则契约；02 的模型结果和题干片段验证；03 的正反例。 |
| 正则、精确与语义重复、有效追问 | 01 完成确定性检查与排序，02 决定语义重复，03 验证父题相关但深化的情况。 |
| 强制证据、证据补检、审计 | 02 校验来源、断言、引文、冲突及补检预算；03 验证接入和日志隔离。 |
| 耗尽、超时、并发与发布 | 02 保证截止时间和尝试数；03 验证不落库、不写题目记忆、不发候选正文。 |

不新增公共端点、数据库表、向量库或 Temporal；不依赖真实沙箱，不改变现有证据和 Token 审计留存策略。
