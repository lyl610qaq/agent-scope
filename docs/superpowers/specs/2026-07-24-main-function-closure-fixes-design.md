# 主分支功能闭环修复设计

## 1. 背景

当前主分支已经具备鉴权开关、Redis 短期记忆、面试评分复核、Function Calling、Token 记录、Tavily 证据搜索、数据库查询、RAG 查询和 WebSocket 协议，但代码审查确认以下链路仍未闭环：

1. Function Calling 场景下，聊天等待模型完整响应后才发送一次 `delta`，不是真正的模型流式输出。
2. “技术事实必须先查证据”只依赖系统提示词，模型可以直接返回未经工具验证的正文。
3. PostgreSQL 默认连接参数不是合法 JDBC 配置。
4. 工具关闭后仍向模型注入“必须调用工具”的规则。
5. pgvector 关闭后仍注册 RAG 工具并调用外部 Embedding API。
6. Windows Maven Wrapper 对普通 `.m2` 目录读取空 `Target[0]`，无法启动 Maven。

本次修复不改变现有 `controller / service / biz / common / constant` 分层，也不改变 HTTP 和 WebSocket 对外路径。

## 2. 目标

- 聊天在 Function Calling 场景下使用 OpenAI compatible SSE 原生流式响应，不增加重复模型请求。
- 命中已配置组件或后端关键词时，服务端必须确认成功的一手证据工具调用后才能接受最终答案。
- 工具、RAG 和数据库查询能力按照真实依赖条件装配。
- PostgreSQL 配置可通过环境变量直接使用，并且仓库中不保存默认数据库密码。
- `mvnw.cmd` 在普通 Windows 用户目录下可以正常解析 Maven Wrapper 路径。
- 保持面试结构化状态先校验、再持久化的约束，不向前端输出模型内部 JSON。

## 3. 总体架构

### 3.1 原生流式 Function Calling

扩展 `OpenAiChatCompletionClient`，增加带工具定义的流式完成方法：

```java
OpenAiChatCompletion completeStream(
        List<OpenAiChatMessage> messages,
        List<FunctionToolDefinition> tools,
        Consumer<String> onDelta);
```

原有无工具的 `completeStream(messages, onDelta)` 保留为默认兼容入口，并委托给新方法。

`AgentScopeChatTextModel` 在一个 SSE 请求内累计：

- `choices[0].delta.content`
- `choices[0].delta.tool_calls[*].id`
- `choices[0].delta.tool_calls[*].function.name`
- `choices[0].delta.tool_calls[*].function.arguments`
- 响应 ID
- usage

每轮响应只能进入以下一种模式：

- **文本模式**：收到第一个非空 `content` 后立即向 `onDelta` 转发后续文本。
- **工具模式**：收到第一个 `tool_calls` 增量后只累计工具参数，不向用户发送该轮内部文本。

如果同一轮先输出用户可见文本、随后又输出 Tool Call，则视为供应商协议冲突并终止该轮，防止已经展示的文本被后续工具结果推翻。

`ToolCallingModelService.generateStream` 每一轮都调用新的流式完成方法：

1. 模型流式返回 Tool Call。
2. 后端执行工具并追加 assistant/tool 消息。
3. 下一轮继续使用 SSE。
4. 模型流式返回最终正文。
5. 完整正文由同一批 `delta` 拼接得到，并在结束后写入短期记忆。

整个过程不额外生成第二份最终答案，也不重复记录 Token。

### 3.2 后端证据闸门

新增 `EvidenceRequirementPolicy`，根据启用的组件配置和用户输入判断本次请求是否必须取得一手证据。

匹配规则复用 `ComponentMatcher`：

- 组件编码
- 组件名称
- 别名
- 后端关键词

命中组件后，本次请求必须至少出现一次该组件对应的 `search_component_evidence` 成功结果，并且 `evidenceCount > 0`。

`ToolCallingModelService` 为每次生成维护请求级证据状态：

1. 开始生成前计算证据要求。
2. 证据尚未满足时，模型文本只写入本轮缓冲区，不发送给 WebSocket。
3. 如果模型绕过工具直接给出正文，丢弃该正文，追加后端生成的工具调用提醒并进入下一轮。
4. 工具返回有效证据后，下一轮最终文本实时发送给客户端。
5. 达到最大轮次仍没有有效证据时，返回明确追问，不接受未经验证的答案。

数据库和 RAG 工具仍可由模型按需调用，但不能替代组件官方文档与 Stack Overflow 的一手证据要求。

没有命中已配置组件时，不强制 Tavily 搜索，避免普通闲聊产生无关外部请求。

### 3.3 组件配置来源

把当前 JDBC 初始化器中的默认组件配置提取为可复用的只读默认配置集合。

- 存在 `JdbcOperations` 时，继续使用数据库配置表，并由初始化器写入默认数据。
- 不存在 `JdbcOperations` 时，组件匹配和 Tavily 工具使用内置只读默认配置。
- 数据库配置始终优先，运行时修改配置表后无需修改代码。

这样聊天可以在没有 pgvector 的情况下使用 Tavily 证据搜索，同时仍满足“后端知识配置表”在数据库环境中的可维护要求。

### 3.4 条件化工具装配

`agentscope.tools.enabled=false` 时：

- 工具注册表为空。
- 不创建 Tavily、RAG、数据库工具。
- 不注入工具调用提示词。
- 不执行证据闸门。

`agentscope.tools.enabled=true` 时：

- `search_component_evidence` 使用数据库配置或内置默认配置。
- `query_rag_knowledge` 仅在 `agentscope.pgvector.enabled=true` 时注册。
- `query_database` 仅在存在 `JdbcOperations` 时注册。
- 注册表通过可选 Bean 动态收集实际可用工具，不再创建返回空列表的伪执行器。

### 3.5 PostgreSQL 配置

默认配置调整为：

```properties
agentscope.pgvector.url=${AGENTSCOPE_PGVECTOR_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}
agentscope.pgvector.username=${AGENTSCOPE_PGVECTOR_USERNAME:postgres}
agentscope.pgvector.password=${AGENTSCOPE_PGVECTOR_PASSWORD:}
```

不再使用单引号，也不在仓库中保存默认密码。启用 interview 或 pgvector 时，仍由现有 DataSource 配置负责连接和建表。

### 3.6 Windows Maven Wrapper

修复 `mvnw.cmd` 对 `(Get-Item $MAVEN_M2_PATH).Target` 的判断：

- 普通目录的 `Target` 为 `$null` 时，直接使用 `$MAVEN_M2_PATH/wrapper/dists`。
- 目录为符号链接或 Junction 时，使用解析后的第一个目标。
- 保留 Maven 官方 Wrapper 的下载、校验和启动流程。

## 4. 面试流式边界

面试模型输出是后端结构化 JSON，必须完成 JSON 校验和业务事务后才能形成可信 `InterviewSnapshot`。因此本次不把模型内部 JSON 作为 WebSocket `delta` 输出。

面试 WebSocket 保持以下顺序：

```text
start
-> tool_call_started / tool_call_finished
-> 可读文字 delta
-> snapshot
-> done
```

其中可读文字继续由已校验的 `InterviewSnapshot` 渲染。聊天则使用真正的模型 SSE 文本流。这个边界与现有面试持久化一致性设计保持一致。

## 5. 错误处理

- SSE 连接、JSON 行或 Tool Call 增量解析失败时，记录失败 Token usage，并向上抛出统一模型调用异常。
- Tool Call 参数分片按 `index` 合并；缺少 ID、函数名或无法解析的参数进入现有工具失败结果。
- 证据工具失败时允许模型根据错误结果追问用户，但不能直接输出技术结论。
- WebSocket 断开继续沿用 `UncheckedIOException` 快速终止，避免后台继续生成和计费。
- 数据库、RAG 工具未装配时不向模型声明对应工具，避免模型调用不存在的能力。

## 6. 测试设计

### 6.1 模型流式解析

- SSE 分两段返回正文时，监听器收到两个独立 `delta`。
- Tool Call 的 ID、函数名和 arguments 跨多个 SSE 分片时能够正确合并。
- 工具轮不向文本监听器发送内容。
- usage 和原始请求只记录一次。
- 同一轮混合用户文本和 Tool Call 时明确失败。

### 6.2 工具循环与证据闸门

- 工具调用成功后，最终回答按多个 `delta` 实时输出。
- 命中组件关键词但模型第一次绕过工具时，第一次正文不发送，下一轮必须调用证据工具。
- 多轮仍无证据时返回追问。
- 普通闲聊不强制工具调用。
- `tools.enabled=false` 时系统提示词不包含工具规则。

### 6.3 Spring 条件装配

- pgvector 关闭时没有 `RagKnowledgeTool`，也不会调用 Embedding。
- 没有 JDBC 时没有 `DatabaseQueryTool`，但 Tavily 组件工具仍有内置配置。
- 有 JDBC 时初始化配置表并优先读取数据库配置。

### 6.4 配置和构建

- `application.properties` 包含合法 JDBC URL 环境变量表达式，不包含默认密码。
- `mvnw.cmd` 在普通目录和 Junction 两种 `Target` 情况下都能计算 Wrapper 目录。
- 专项测试通过后执行全量 Maven 测试；真实 Redis 集成测试仍由 `REDIS_INTEGRATION=true` 控制。

## 7. 非目标

- 不删除现有 HTTP 接口。
- 不改变 RuoYi Token 格式或 Redis key。
- 不改变面试数据库表和评分复核次数。
- 不在本次引入消息队列、分布式事务或新的数据库。
- 不自动推送或合并远端 `main`。
