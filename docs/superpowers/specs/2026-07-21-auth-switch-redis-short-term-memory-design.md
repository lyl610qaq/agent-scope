# 鉴权开关与 Redis 短期记忆设计

## 1. 背景

当前聊天和面试功能同时支持 HTTP 与 Spring WebSocket。HTTP 控制器通过 `AuthenticatedUserContext` 获取 RuoYi 用户编号，两个 WebSocket 处理器则分别解析令牌并直接调用 `SaTokenFacade`。这种实现造成了两套鉴权入口，关闭鉴权时也无法保证 HTTP 与 WebSocket 行为一致。

当前短期记忆由 `InMemoryShortTermMemoryStore` 保存在应用进程内。应用重启、扩容或请求落到不同实例后，短期记忆会丢失或不一致。系统已经使用 Redisson 访问 RuoYi 的 Sa-Token 数据，因此本次同时将 Redisson 提升为公共 Redis 基础设施，并把短期记忆迁移到 Redis。

## 2. 目标

1. 提供统一鉴权开关，覆盖聊天和面试的 HTTP、WebSocket 接口。
2. 开启鉴权时直接从 RuoYi 令牌解析 `userId`，不增加登录代理或转发层。
3. 关闭鉴权时使用服务端配置的固定匿名用户，不接受客户端传入 `userId`。
4. HTTP 与 WebSocket 使用同一套用户身份解析策略，消除重复的令牌解析逻辑。
5. 使用一个共享 `RedissonClient` 同时支撑 RuoYi Sa-Token 和 Redis 短期记忆。
6. 短期记忆以每次请求的到达时间为基准，滚动保留该时间点之前 7 天的数据。
7. 只向模型提供最近 `max-turns` 轮记忆，避免上下文无限增长。

## 3. 非目标

1. 不实现新的登录、刷新令牌、退出登录或用户管理接口。
2. 不代理或转发 RuoYi 登录请求。
3. 不允许客户端在关闭鉴权时指定或切换匿名用户编号。
4. 不改变 PostgreSQL、pgvector 长期记忆和 RAG 知识库的存储方案。
5. 不迁移进程内已有的临时记忆；短期记忆本身允许自然失效。
6. 本阶段不设计多租户匿名会话。固定匿名用户模式只面向本地开发或单用户部署。

## 4. 已确认的核心决策

| 主题 | 决策 |
| --- | --- |
| 鉴权开关 | `agentscope.auth.enabled`，默认 `true` |
| 关闭鉴权后的身份 | 固定配置用户，默认 `anonymous` |
| 身份解析方式 | 策略 Bean，根据配置只装配 RuoYi 或匿名实现 |
| RuoYi 集成 | 直接使用令牌读取 `userId`，不经过本地登录转发 |
| Redis 客户端 | 现有 Redisson 调整为公共单例，不创建第二个客户端 |
| 短期记忆存储 | Redis Sorted Set |
| 保留规则 | 以本次请求到达时间为准，保留向前滚动 7 天 |
| 模型上下文限制 | 从 7 天数据中只读取最新 `max-turns` 轮 |
| Redis 启动策略 | Redis 配置错误或不可连接时启动失败并给出明确原因 |
| 运行时记忆故障 | 聊天和面试降级为无短期记忆，主请求继续执行 |

## 5. 配置设计

使用 `@ConfigurationProperties` 管理配置，避免在多个配置类中散落 `@Value`。

```properties
# 是否校验 RuoYi 令牌。生产环境保持默认 true。
agentscope.auth.enabled=true

# 仅在关闭鉴权时生效。
agentscope.auth.anonymous-user-id=anonymous

# 传给模型的最大历史轮数，沿用现有配置语义。
agentscope.memory.short-term.max-turns=10

# Redis 中短期记忆的滚动保留窗口。
agentscope.memory.short-term.ttl=7d
```

约束如下：

- `anonymous-user-id` 去除首尾空白后必须非空。
- `max-turns` 必须大于零。
- `ttl` 必须是正时长。
- 启动时校验配置，不把非法配置推迟到首个请求才暴露。
- `/api/config` 返回 `authEnabled`。前端在关闭鉴权时不再要求或发送令牌。

## 6. 组件与目录边界

遵循当前 `controller / service / biz` 分层，并继续使用 `common` 对接外部组件、`constant` 保存常量。

### 6.1 身份解析

在 `biz/auth` 定义统一的 `CurrentUserProvider`。它只负责返回当前 `userId`，为 HTTP 请求和 WebSocket 原始令牌分别提供入口；控制器和处理器不感知 Sa-Token。

- `RuoyiCurrentUserProvider`：提取请求令牌，通过 `SaTokenFacade` 从 RuoYi Sa-Token 会话获取 `userId`。
- `AnonymousCurrentUserProvider`：忽略令牌，始终返回服务端配置的匿名用户编号。
- `BearerTokenExtractor`：保留在鉴权业务边界中，负责兼容请求头和 WebSocket 消息中的令牌格式。
- `SaTokenFacade`、`DefaultSaTokenFacade`、`RedissonSaTokenDao`：保留在 `common/ruoyi`，只承担与 RuoYi/Sa-Token 外部组件交互的职责。

通过条件装配保证同一应用实例中只有一个 `CurrentUserProvider`：

- `agentscope.auth.enabled=true`：装配 RuoYi 实现及 Sa-Token 相关 Bean。
- `agentscope.auth.enabled=false`：仅装配匿名实现，不初始化 Sa-Token 配置、DAO 和门面。

### 6.2 控制器和服务

- `AgentChatController`、`InterviewController` 继续保持薄 HTTP 转发，只解析请求、获取 `userId`、记录请求到达时间并调用 service。
- `ChatWebSocketHandler`、`InterviewWebSocketHandler` 通过同一个 `CurrentUserProvider` 获取 `userId`，删除各自重复的 `requireUserId` 和令牌规范化代码。
- service 负责编排多个 biz，不直接解析令牌，也不读取鉴权开关。
- biz 只使用已经确定的 `userId`、`conversationId` 和入口捕获的 `requestAt`。实现复用项目现有的 ContextHolder 模式携带只读请求元数据，避免为了时间参数修改整条面试 AI 接口链。

### 6.3 公共 Redis

把 `RedissonClient` 的创建从 `RuoyiAuthConfig` 移到公共 Redis 配置，例如 `config/redis/CommonRedisConfig`。客户端仍读取现有 `spring.data.redis.*` 配置，并保持与 RuoYi 数据兼容的编解码器。

- `RuoyiAuthConfig` 只管理 Sa-Token 相关 Bean。
- Redis 短期记忆实现放在 `common/memory`，通过 `RedissonClient` 操作 Redis。
- 全应用只维护一个 `RedissonClient`，由 Spring 在关闭容器时统一释放。
- 公共 Redis 配置在应用启动阶段执行一次限时 `PING`；连接失败时直接阻止应用就绪，避免把必需基础设施故障拖到首个业务请求。
- 短期记忆的 Sorted Set 显式使用 `StringCodec` 保存 JSON 字符串，不改变共享客户端为兼容 RuoYi 数据设置的默认编解码器。

### 6.4 短期记忆

保留领域接口 `ShortTermMemoryStore`，新增 `RedisShortTermMemoryStore` 替换默认的 `InMemoryShortTermMemoryStore`。`MemoryOrchestrator` 仍负责记忆读取、长期记忆组合和写入编排，不暴露 Redis 细节。

为了严格满足“以每一次请求时间为准”，HTTP/WebSocket 入口在收到请求时通过 `Clock` 记录一次 `requestAt`，并通过可嵌套且执行后自动恢复的 `RequestMetadataContextHolder` 贯穿记忆准备与本轮写入。非 HTTP 的直接 service 调用在 service 边界创建同结构的请求上下文作为兼容兜底。不能在响应结束后重新取当前时间替代该值。

## 7. 接口范围与身份流程

鉴权开关覆盖：

- `/api/chat`
- `/api/interviews/**`
- `/ws/chat`
- `/ws/interviews`

运行时配置、静态资源和健康检查保持公开，不经过业务身份解析。

### 7.1 开启鉴权

1. 请求进入 HTTP 控制器或 WebSocket 处理器，入口记录 `requestAt`。
2. `CurrentUserProvider` 提取 RuoYi 令牌。
3. `SaTokenFacade` 校验令牌并读取登录编号。
4. 登录编号规范化为非空字符串 `userId`。
5. 控制器把 `userId`、业务参数和 `requestAt` 交给 service。
6. 后续数据库、RAG、短期记忆和令牌记录都使用同一个 `userId`。

### 7.2 关闭鉴权

1. 请求进入后记录 `requestAt`。
2. `AnonymousCurrentUserProvider` 返回 `agentscope.auth.anonymous-user-id`。
3. 请求中的令牌即使存在也不参与身份判断。
4. 客户端传入的 `userId` 不被读取，避免身份伪造。
5. 其余 service、biz、数据库、RAG 和记忆流程与开启鉴权时完全一致。

固定匿名用户意味着所有匿名请求共享同一个用户空间。会话仍通过 `conversationId` 隔离；客户端如果复用同一个 `conversationId`，会共享该会话的短期记忆。这一模式不得作为多用户生产环境的身份隔离方案。

## 8. Redis 数据模型

### 8.1 键和值

```text
key    = agentscope:memory:short:v1:{SHA-256(userId + "\0" + conversationId)}
type   = Sorted Set
score  = requestAt 的 Epoch 毫秒
member = JSON
```

键中不直接出现用户编号和会话编号，避免 Redis 运维界面泄露业务标识。使用空字符分隔后再计算 SHA-256，消除简单字符串拼接产生的组合歧义。

成员 JSON 的稳定结构为：

```json
{
  "requestId": "唯一请求编号",
  "userMessage": "用户原始输入",
  "assistantMessage": "模型最终输出",
  "createdAt": "本次请求到达时间"
}
```

`requestId` 必须唯一，确保同一毫秒内内容相同的两个请求不会在 Sorted Set 中互相覆盖。读取后按 `createdAt`、`requestId` 排序，保证相同时间戳下结果稳定。

### 8.2 滚动 7 天规则

对于本次请求时间 `requestAt`：

```text
cutoff = requestAt - ttl
有效范围 = [cutoff, requestAt]
```

读取历史时通过一段原子脚本完成以下操作：删除 score 小于 `cutoff` 的成员、只查询 score 位于 `[cutoff, requestAt]` 的最新 `max-turns` 条记录，并将非空键的 TTL 刷新为配置的 `ttl`。结果最后恢复为正序交给模型，未来时间的异常记录不作为本次请求的历史返回。即使模型生成随后失败，本次已经发生的请求也完成了滚动窗口清理和续期。

写入本轮对话时，通过 Lua 脚本或等效的 Redisson 原子操作完成：

1. `ZADD` 写入本轮成员。
2. `ZREMRANGEBYSCORE` 删除 score 小于 `cutoff` 的成员。
3. 将整个键的 Redis TTL 刷新为配置的 `ttl`。

Redis 键 TTL 是空闲会话的物理回收兜底；Sorted Set 的 score 淘汰才是精确的业务时间窗口。读取和写入都会按同一个 `requestAt` 清理成员并续期，不会因为刷新键 TTL 而让旧成员超期参与模型上下文。

### 8.3 请求内时序

1. 入口生成唯一 `requestId` 并捕获 `requestAt`。
2. `MemoryOrchestrator.prepare` 按 `requestAt` 清理和读取过去 7 天内最新 `max-turns` 轮。
3. 模型完成聊天或面试响应。
4. `MemoryOrchestrator.recordTurn` 使用同一个 `requestId` 和 `requestAt` 写入本轮原始用户输入与最终模型输出。
5. 流式输出只影响传输方式，不改变记忆写入内容；仅在最终完整文本确定后写入一次。

## 9. 异常处理

### 9.1 鉴权异常

- 缺少、无效或过期的令牌：返回未认证语义，HTTP 使用 401，WebSocket 返回对应的结构化鉴权错误后关闭当前业务请求。
- Sa-Token 或 Redis 鉴权基础设施不可用：返回服务不可用语义，HTTP 使用 503，不伪装成“令牌无效”的 401。
- 关闭鉴权后不调用 Sa-Token，因此不会因 RuoYi 会话数据不可用而阻塞身份解析。
- 启动时记录明确日志说明鉴权已关闭，并标明固定匿名用户模式仅适合受控环境；日志不输出令牌。

### 9.2 短期记忆异常

- Redis 在启动阶段不可连接：共享 Redisson Bean 创建失败，应用启动失败，并保留明确连接错误。
- Redis 在运行期间短暂失败：`MemoryOrchestrator` 记录不含消息正文的告警，当前聊天或面试降级为无短期记忆并继续执行。
- 单条成员 JSON 损坏：跳过该成员并记录键摘要和请求编号，不记录用户输入、模型输出或令牌。
- 写入失败：不影响已经生成的响应，但该轮不会出现在后续短期记忆中。
- 长期记忆和 RAG 继续遵循各自现有降级策略。

## 10. 安全边界

1. 鉴权默认开启，避免遗漏生产配置时意外公开接口。
2. 关闭鉴权只改变身份获取策略，不允许客户端提交 `userId`。
3. Redis 键只保存业务标识哈希；成员仍包含原始请求和模型响应，Redis 本身必须部署在受控网络并启用现有访问凭据。
4. 日志、异常响应和运行时配置不得返回令牌、Redis 密码或记忆正文。
5. `authEnabled=false` 不等于多用户授权机制；生产多用户环境必须开启 RuoYi 鉴权。

## 11. 兼容与迁移

1. 默认 `agentscope.auth.enabled=true`，现有已配置 RuoYi 登录链路的行为保持不变。
2. 保持 `spring.data.redis.*` 配置名称，避免重复维护 Redis 地址和凭据。
3. 将 Redisson Bean 从鉴权配置迁移到公共配置后，Sa-Token DAO 继续注入同一个客户端。
4. 默认短期记忆实现从内存切换为 Redis；旧的进程内数据不迁移。
5. `ShortTermMemoryStore` 的领域边界保留；读取接口显式接收 `requestAt` 和读取上限，写入的 `MemoryTurn` 显式携带 `requestId` 与 `createdAt`，避免实现自行猜测时间语义。
6. HTTP 与 WebSocket 的业务响应协议保持不变，仅补充统一的鉴权错误和服务不可用错误映射。
7. 运行时配置新增 `authEnabled` 字段是向后兼容扩展。

## 12. 测试设计

### 12.1 配置与装配测试

- 未配置时鉴权默认开启、匿名用户默认 `anonymous`、`max-turns` 保持现有默认值 10、短期记忆 TTL 默认 7 天。
- 空匿名用户、非正数 `max-turns`、非正数 TTL 启动失败。
- 开启鉴权时只存在 RuoYi `CurrentUserProvider` 和 Sa-Token Bean。
- 关闭鉴权时只存在匿名 `CurrentUserProvider`，不存在 Sa-Token 门面和 DAO。
- 两种模式都只有一个公共 `RedissonClient`，并装配 Redis 短期记忆。
- Redis 启动探测失败时应用不进入就绪状态，日志能够定位连接配置问题。

### 12.2 HTTP 与 WebSocket 鉴权测试

- 聊天和面试 HTTP 接口在开启鉴权时从有效 RuoYi 令牌取得 `userId`。
- 两个 WebSocket 接口执行相同的身份解析规则。
- 缺失或无效令牌返回 401 语义。
- 鉴权基础设施故障返回 503 语义。
- 关闭鉴权后，四类入口都使用配置的匿名用户，并忽略客户端令牌和 `userId`。

### 12.3 Redis 短期记忆测试

- 写入后能够按用户和会话读取。
- 在本次请求时间边界上，恰好 7 天的记录保留，更早的记录删除。
- 每次请求都按该请求的 `requestAt` 重新计算窗口并刷新键 TTL。
- 7 天内数据多于 `max-turns` 时，只返回最新轮次且顺序正确。
- 同一毫秒并发写入不会覆盖，读取顺序稳定。
- 不同用户或会话的键互不影响。
- 未来时间记录不进入当前请求上下文。
- 损坏 JSON 被跳过，其他记录仍可读取。
- Redis 运行时异常时，记忆编排降级且聊天、面试主流程继续。

### 12.4 回归测试

- 聊天和面试的非流式、WebSocket 流式文字输出保持完整。
- Function Calling、工具调用、数据库查询、RAG 查询和令牌记录继续关联正确的 `userId` 与请求编号。
- 流式请求只记录一轮完整记忆，不按文本分片重复写入。
- 现有长期记忆、评分复核与面试闭环测试保持通过。

## 13. 验收标准

1. 一项配置即可同时控制聊天、面试的 HTTP 与 WebSocket 鉴权。
2. 开启鉴权时，业务直接使用 RuoYi 令牌中的 `userId`；关闭时使用固定匿名用户。
3. 控制器和 WebSocket 处理器中不再存在重复的 Sa-Token 校验流程。
4. 全应用只有一个共享 `RedissonClient`。
5. 短期记忆跨重启、跨实例可用，并严格按每次请求时间保留向前 7 天的数据。
6. 模型每次最多接收 `max-turns` 轮短期记忆。
7. Redis 记忆运行时故障不会中断聊天或面试生成；鉴权基础设施故障能与无效令牌明确区分。
8. 全部新增测试和现有聊天、面试、工具调用、RAG、令牌记录回归测试通过。
