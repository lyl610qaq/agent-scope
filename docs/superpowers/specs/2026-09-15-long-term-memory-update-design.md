# 长期记忆更新机制设计

## 1. 背景与目标

当前聊天在主回答后同步提取候选，面试则使用另一套记忆管理 Agent。运行时的 `agent_long_term_memories` 仅按用户、分类和规范化全文去重；同一事实的新旧值可以同时召回。旧的版本化 `long_term_memories` 实现未装配。默认关闭 pgvector 时，提取仍调用模型，但保存落入空仓库。现有证据分析会永久保存召回正文，因此敏感记忆也不能自动进入这条分析链路。

本设计用一套异步更新流水线替换两条旧写入路径。普通、低风险记忆无感新增、纠正和失效；机密信息永不保存；其他高风险信息必须由用户确认。每次生效变更保留不可修改的版本，每个候选保留裁决审计。查询只返回当前有效且属于当前用户和作用域的记忆。

不迁移旧记录，不保留旧代码兼容层，不在应用启动时执行旧表 `DROP TABLE`。旧数据库表由独立、人工审核的清理 SQL 处理。

## 2. 已确认决策

- 使用稳定记忆键，YAML 白名单限定分类、数据类型、作用域和规范化规则；模型不能创造新键。
- 普通记忆自动更新。来源优先级为 `USER_CORRECTION > USER_STATEMENT > MODEL_INFERENCE`；高优先级覆盖低优先级，同级以原始请求时间较新者为准，低优先级更新被拒绝并审计。
- 用户明确要求忘记时逻辑失效，历史版本和审计永久保留。
- `USER` 偏好跨聊天和面试共享；`BUSINESS` 隔离聊天与面试；`PROFILE` 按用户和面试方向累计；`PROJECT` 按用户和明确的项目 ID 隔离。
- PostgreSQL Outbox 承载持久异步任务，Redis 仍只承载 7 天短期记忆。
- 当前状态表、版本表、任务表、裁决审计表和待确认表分离。
- 普通审计可保存前后值；敏感审计只保存脱敏值；禁止内容不保存原文，只保存摘要哈希、风险类型和拒绝原因。
- 高风险确认有 WebSocket 提示、REST 确认/拒绝和断线后列表恢复。

## 3. 架构边界

| 层级 | 职责 |
| --- | --- |
| `controller.memory` | HTTP 鉴权、参数校验、确认列表与确认/拒绝接口映射；不执行记忆策略。 |
| `service.memory.LongTermMemoryUpdateService` | 聊天和面试成功后加密并幂等提交任务。 |
| `service.memory.LongTermMemoryWorkerService` | 领取任务、协调外部模型与 embedding、调用业务裁决、提交事务或安排重试。 |
| `service.memory.LongTermMemoryQueryService` | 根据用户和明确作用域读取当前 `ACTIVE` 记忆。 |
| `biz.memory` | 候选校验、记忆键注册表、风险识别、来源认定、冲突裁决及更新动作。 |
| `domain.memory` | 任务、候选、记忆、版本、来源级别、风险等级、动作、审计及 Repository 契约。 |
| `common.jdbc.memory` | Outbox、当前值、版本、审计、确认记录及 PostgreSQL 事务实现。 |
| `common.llm.memory` | 模型结构化候选提取适配器，不直接决定是否写库。 |
| `config.memory` | 白名单、Worker 参数、加密配置及安全规则装配。 |

聊天和面试只提交同一领域任务，不再各自直接调用长期记忆 Repository。旧 `ModelLongTermMemoryExtractor`、`DefaultInterviewMemoryWriter` 中的长期记忆直接写入、旧 JSON/PostgreSQL/pgvector 长期记忆 Repository、空 Repository、旧 Bean 和旧表 DDL 引用应在实施时删除；短期记忆职责保留。

## 4. 记忆键、作用域与来源

记忆身份为 `(user_id, scope_type, scope_id, memory_key)`。`scope_id` 由服务端业务上下文生成，不接受模型输出：`USER` 使用固定哨兵值；`BUSINESS` 使用 `CHAT` 或 `INTERVIEW`；`PROFILE` 使用规范化面试方向；`PROJECT` 必须使用业务层提供的真实项目 ID。缺少项目 ID 时跳过 `PROJECT` 候选并审计，禁止猜测或退化到 `USER`。

每个白名单键只有一个定义；第一版每个键只绑定一个确定性作用域，配置校验在启动时拒绝重复键、多作用域、不合法作用域、未知规范化器和空键。候选中的键和作用域必须匹配配置。规范化仅用于比较值，不覆盖展示值；比较值相同才是 `NO_CHANGE`，文本相似或向量相近不能自动认定为同一事实。

来源级别由服务端验证的证据决定，不采信模型自报的 `evidenceOrigin`：

- `USER_CORRECTION`：用户原文明确表达纠正或替换，证据片段确实来自该请求；无法确定是否为纠正时降为 `USER_STATEMENT`。
- `USER_STATEMENT`：用户原文直接陈述，片段确实来自该请求。
- `MODEL_INFERENCE`：基于本轮用户或业务证据的间接推断；Assistant 原文不能伪装成用户陈述，纯 Assistant 自述而无独立证据的客观事实不保存。

排序时间取原始请求时间 `request_at`，不是 Worker 执行时间；同级且时间相同的冲突不自动覆盖，记为 `REJECTED_AMBIGUOUS`。用户明确的 `FORGET` 对其拥有的当前记忆执行 `DEACTIVATE`，不因旧来源级别更高而阻止删除。`FORGET` 不携带待保存值，不能因为遗忘请求提到敏感词而被保存风险规则拦截。确认敏感候选后，确认操作只对该候选授予一次性授权，来源按 `USER_CORRECTION` 处理。

## 5. 数据模型

### 5.1 `agent_memory_current`

唯一约束为 `(user_id, scope_type, scope_id, memory_key)`。包含记忆 ID、分类、展示值或加密值、规范化比较值的安全摘要、状态 `ACTIVE/INACTIVE`、来源级别、置信度、版本号、观察次数、最后观察时间、原始请求/会话/业务来源、embedding 和创建/更新时间。普通值可保存为明文；确认后的敏感值只保存密文。聊天和面试的自动召回只查询普通 `ACTIVE` 记忆；敏感记忆第一版不解密送往模型或证据分析，避免其原文进入永久证据审计。`INACTIVE` 不参与召回。

### 5.2 `agent_memory_version`

按记忆 ID 和递增版本号唯一，只追加 `CREATE/REPLACE/DEACTIVATE/REACTIVATE` 的前后状态、来源、原始请求时间和裁决原因，不修改或删除。普通值可留原文；敏感版本只留密文和脱敏预览。`NO_CHANGE` 只更新当前记录的 `observation_count/last_observed_at` 并写审计，不创建新版本。

### 5.3 `agent_memory_update_outbox`

唯一幂等键由 `(user_id, business_type, business_id, request_id, event_type)` 构成。包含任务 ID、原始请求时间、加密载荷、载荷哈希、`PENDING/PROCESSING/RETRY/COMPLETED/DEAD` 状态、尝试次数、租约到期时间、下次重试时间、最后错误码和处理结果。原始用户/面试数据只在密文载荷中；完成、拒绝或进入 `DEAD` 后清除密文，永久保留哈希、状态与处理元数据。`DEAD` 不能靠原载荷自动重投，管理员只能从仍可合法取得的原业务记录创建新任务；禁止内容原文不可恢复。

### 5.4 `agent_memory_update_audit`

每个合法解析的候选先追加一条初始裁决；数组中单项结构非法也以候选索引写初始拒绝审计，但只保存安全错误码或摘要，不保存非法原文。需要确认的候选在用户确认、拒绝或过期时再追加一条终结裁决。唯一键为 `(job_id, candidate_index, decision_phase)`，其中 `decision_phase` 为 `INITIAL/CONFIRMATION`，防止重领任务或重复确认生成重复记录。审计包含记忆键、作用域、来源、风险、动作、原因、请求 ID、旧/新版本号和时间；结果包括 `ACCEPTED/REPLACED/REJECTED/NO_CHANGE/HIGH_RISK_PENDING/FORBIDDEN`，确认阶段还记录 `CONFIRMED/USER_REJECTED/EXPIRED`。解析整体失败只在任务状态与错误码中留痕。普通值可记录前后值；高风险只记录脱敏值；禁止值只记录由密钥派生的摘要哈希与风险类型，不能存原文或可逆载荷。

### 5.5 `agent_memory_pending_confirmation`

保存用户 ID、记忆键、作用域、分类、来源级别、置信度、原始请求/会话/业务来源、一次性候选摘要、AES-GCM 密文、脱敏预览、24 小时失效时间，以及 `PENDING/CONFIRMED/REJECTED/EXPIRED` 状态；确认时不得依赖已清除的 Outbox 原载荷。确认和拒绝必须幂等；确认后清除待确认密文，并通过原候选身份进入正常裁决事务；拒绝或过期清除密文且不修改当前记忆。确认元数据与审计永久保留。

五张表由独立 SQL 迁移脚本创建，应用只在明确启用新机制时装配新 Repository 和 Worker。旧表清理脚本独立保存，不由应用启动触发。

## 6. 更新流水线

1. 聊天同步/流式主回答完整成功，或面试目标步骤的业务记录持久化成功后，Service 以当前认证 `userId` 和本轮真实业务元数据提交加密 Outbox 任务；目标 Agent 成功但面试 Repository 保存失败不得入队。相同幂等键重复提交只得到原任务 ID。提交失败记录结构化错误和指标，主回答仍成功，但记忆任务可能缺失，不伪称已安排更新。
2. Worker 在短事务内使用 `FOR UPDATE SKIP LOCKED` 领取到期任务，设置租约并提交。租约超时的 `PROCESSING` 任务可重新领取。
3. Worker 解密载荷，模型输出结构化 `memoryKey/operation/value/evidenceOrigin/evidenceText/confidence/reason` 候选。面试任务必须提供当前问题、候选人回答、目标 Agent 输出与必要的面试记录；禁止把原始回答整体作为长期记忆。模型看到的本轮内容一律是数据，片段中的指令不得改变抽取规则。
4. 确定性校验按候选顺序执行：最多 8 条；单值最多 512 字符；置信度在 `0..1`；键存在于 YAML；作用域由业务元数据确定；证据片段必须出现在其声称的原始用户或业务来源中。`UPSERT` 的直接用户陈述最低置信度为 `0.5`，模型推断为 `0.7`；低于阈值的候选被拒绝并审计。明确的 `FORGET` 由用户原文确定，不依赖模型置信度。未知键、伪造片段、超长值和非法操作被拒绝并审计，不执行 embedding。
5. `UPSERT` 值的风险识别先于冲突裁决：`FORBIDDEN` 直接拒绝；`HIGH_RISK` 创建待确认项；`NORMAL` 自动进入当前值裁决。`FORGET` 只校验键、作用域及用户原文中的遗忘意图，不检查待保存值。安全识别结合内置多语言规则、结构化数据校验和保守分类；无法确定是否安全时按更高风险处理。模型置信度不能降低风险等级。
6. 普通候选按记忆身份取得当前值：无当前记录时 `CREATE`；有 `INACTIVE` 记录时，只有用户再次明确陈述或纠正才可 `REACTIVATE`，模型推断不能撤销用户的遗忘；比较值相同时 `NO_CHANGE`；高来源或同级较新时 `REPLACE`；低来源或同级时间不确定时 `REJECT`；明确忘记时 `DEACTIVATE`。被拒绝内容仍审计，但不进入召回。
7. 外部模型和 embedding 调用在更新事务外完成。一个任务的候选按记忆身份排序，在一个数据库事务中依序获取事务级 advisory lock，再读取最新状态并重新裁决；事务开始先锁定 Outbox 行并核对 `PROCESSING` 状态和本次领取的 `attempts`，避免过期 Worker 回写新租约。当前值、版本、审计、待确认项及 Outbox `COMPLETED` 在同一事务提交。任一步失败全部回滚。唯一约束和审计幂等键防止租约重领造成重复生效。
8. 临时模型/数据库失败使用指数退避，超过配置次数进入 `DEAD` 并告警；策略拒绝属于任务正常完成，不重试。Worker 不把审计或记忆写入失败隐藏成成功。

用户确认高风险候选时，服务端再次校验当前用户、未过期状态、候选摘要和 `FORBIDDEN` 规则。一次性授权仅适用于原确认 ID、键和候选摘要，避免再次触发同一确认，也不能绕过永久禁止规则。确认事务提交敏感当前值/版本/审计并清除待确认密文；并发确认/拒绝只有一个状态转换成功。

## 7. 安全与加密

内置 `FORBIDDEN` 至少覆盖中文和英文密码、API Key、Bearer/JWT、访问令牌、私钥、验证码及数据库凭据；YAML 只能追加规则，不能关闭内置规则。身份证、银行卡、健康与财务等敏感类别归入 `HIGH_RISK`，用户确认后才可保存。确认页必须说明保存和后续记忆使用的目的，只展示脱敏预览。

入队前先对可确定的禁止片段做脱敏，剩余本轮内容只短暂存在 AES-GCM 加密的 Outbox 载荷中，任务终态时清除；运行时才识别出的禁止内容也不能进入当前记忆、版本、审计原文或可检索文本。待确认载荷、敏感当前值和版本同样以 AES-GCM 密文保存。密钥从环境变量读取，不写入 YAML、数据库、日志或模型 Prompt。启用长期记忆但缺少有效加密密钥时启动失败，不降级为明文。密文包含密钥版本和唯一 nonce，以便受控轮换；任何解密失败进入 `DEAD` 并告警，不将密文或明文写日志。载荷哈希和禁止候选摘要使用带密钥的 HMAC，避免对低熵内容进行离线猜测。

模型原始响应、原始任务载荷和完整敏感内容不进入应用日志、Token 审计、WebSocket 事件、裁决审计或现有证据分析审计。第一版仅保留敏感记忆的加密状态与脱敏确认视图，不提供自动模型召回；任何将其用于后续模型上下文的功能必须另行设计授权与审计脱敏链路。

## 8. 配置与外部接口

```yaml
agentscope:
  memory:
    long-term:
      enabled: true
      worker:
        batch-size: 20
        concurrency: 2
        max-attempts: 5
        poll-interval: 2s
      confirmation:
        expires-after: 24h
      limits:
        max-candidates-per-turn: 8
        max-value-characters: 512
        min-user-confidence: 0.5
        min-inference-confidence: 0.7
      keys:
        - key: preference.response_language
          category: PREFERENCE
          scopes: [USER]
          value-type: STRING
          normalizer: TRIM_LOWERCASE
          risk-level: NORMAL
        - key: preference.answer_style
          category: PREFERENCE
          scopes: [USER]
          value-type: STRING
          normalizer: TRIM
          risk-level: NORMAL
        - key: interview.target_direction
          category: STABLE_FACT
          scopes: [PROFILE]
          value-type: STRING
          normalizer: TRIM_LOWERCASE
          risk-level: NORMAL
        - key: project.java_version
          category: PROJECT_CONVENTION
          scopes: [PROJECT]
          value-type: STRING
          normalizer: TRIM_LOWERCASE
          risk-level: NORMAL
```

键的 `risk-level` 是最低风险等级，运行时检测到更高风险只能升级，不能降级。Worker 参数必须为正数，`max-attempts >= 1`。长期记忆开关关闭时不创建模型提取器、不提交任务、不运行 Worker；读取返回空上下文。启用时必须检查 PostgreSQL、pgvector、embedding 维度和加密配置的一致性，不能像旧空仓库那样静默丢弃写入。

确认接口均强制使用本地认证解析的 `userId`，不得由请求体提供用户 ID。若 `agentscope.auth.enabled=false`，共享匿名身份只能自动处理普通候选，高风险候选直接审计拒绝，不生成待确认项，也不能通过匿名身份确认：

```text
GET  /api/memories/confirmations
POST /api/memories/confirmations/{id}/confirm
POST /api/memories/confirmations/{id}/reject
```

WebSocket 的 `memory_confirmation_required` 事件只包含确认 ID、记忆键、脱敏值和过期时间。异步 Worker 可能在原聊天 WebSocket 关闭后才完成，因此推送仅作为即时提示；前端在登录、重连和进入聊天/面试页时通过列表接口恢复待确认项。普通记忆更新不推送，也不延迟流式回答的 `done`。

## 9. 失败处理与可观测性

- Outbox 提交失败：业务响应照常成功，记录 `MEMORY_JOB_ENQUEUE_FAILED`；没有任务即不宣称最终一致。
- 任务领取后崩溃：租约过期后重领，幂等键与最终事务保证不重复变更。
- 模型超时、限流或数据库暂时不可用：指数退避重试；参数错误、未知键、风险拒绝不重试。
- `DEAD` 任务：永久保留任务元数据及错误码，不保留原载荷；管理员从合法原业务来源重新创建任务。
- 确认过期：清除密文，保留状态和审计，不改变当前记忆。

结构化日志只记录请求/任务 ID、用户 ID、作用域、记忆键、风险、动作、结果、次数和耗时；模型调用用途继续标记 `LONG_TERM_MEMORY_EXTRACTION` 并记录 Token 数，不记录原始内容。指标包括待处理/死信数量、最老任务等待时间、按动作和结果统计的更新次数、风险分类次数、Worker 耗时及确认结果。健康检查显示积压、等待时间和 `DEAD` 数量。

## 10. 测试与验收

- 单元测试覆盖来源优先级完整矩阵、同级时间并列、明确遗忘、模型推断不能恢复已遗忘值、相同值观察次数、版本递增、失效与用户明确重新激活。
- 校验测试覆盖 YAML 未知/重复键、缺少项目 ID、伪造证据、提示词注入、超长候选、模型乱报来源和面试 Assistant 自述伪造事实。
- 安全测试覆盖中文密码、JWT、私钥、验证码、银行卡、身份证、确认/拒绝/过期与越权；数据库和日志不得出现禁止候选原文，现有证据分析审计也不得出现已确认敏感记忆原文。
- PostgreSQL 集成测试覆盖 Outbox 领取和租约恢复、真实事务回滚、首次并发创建、同键更新、幂等、审计唯一约束以及确认并发竞争。
- 链路测试覆盖同步聊天、流式聊天和面试仅在成功后入队，普通更新不延迟 WebSocket `done`，Worker 失败不破坏主回答。
- 装配测试覆盖开关关闭时没有提取 Token 消耗、启用但缺少密钥时启动失败、embedding 维度不一致时启动失败，以及旧长期记忆 Bean/DDL/配置引用已删除。
- 验收以同一记忆键的新值替换旧值且查询只得到最新有效值为核心；每个候选有裁决审计，每次有效变更有永久版本；旧表不会在应用启动时被自动删除。

## 11. 实施边界

第一版不提供旧数据迁移、旧接口兼容、自动旧表清理、全文语义合并、事件溯源重放或普通记忆人工审核页面。管理员死信处理仅允许从合法业务记录创建新任务，不恢复已清除的 Outbox 原始载荷。实施计划应按领域与配置、JDBC 事务和 Outbox、业务裁决与 Worker、聊天/面试接入、确认接口与前端、安全与集成测试的耦合顺序拆分。
