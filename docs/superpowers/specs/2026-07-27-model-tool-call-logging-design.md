# 模型请求与工具调用日志设计

## 背景

浏览器通过 WebSocket 接收聊天增量，但 Java 服务调用 Ollama/OpenAI
兼容接口时仍使用 HTTP。一次聊天请求至少可能包含两类模型调用：

- 聊天主回答：模型响应使用流式模式，`stream=true`。
- 长期记忆提取：主回答完成后执行内部分析，使用非流式模式，
  `stream=false`。

当前 `OpenAiRequestLogger` 只在 `generate()` 和 `generateStream()` 入口
输出重新拼装的 curl 预览。Tool Calling 使用的 `complete()` 和
`completeStream()` 没有统一日志，因此日志既缺少调用用途，也不一定等于
真正发送的请求体，容易把 WebSocket 传输与模型 HTTP 调用混为一谈。

## 目标

1. 每一次真实模型 HTTP 请求只记录一次。
2. 明确标注聊天主回答和长期记忆提取。
3. 明确区分模型 HTTP 传输与模型响应的流式模式。
4. 记录 Tool Call 的开始、完成和失败。
5. 工具参数、结果和错误信息必须脱敏。
6. 不改变聊天、面试、记忆或 Tool Calling 的业务行为。

## 非目标

- 不修改 WebSocket 协议和前端消息格式。
- 不修改模型请求的 `stream` 值。
- 不改变 Tool Call 数据库审计表结构。
- 不引入新的日志框架或链路追踪组件。

## 方案

### 模型调用用途

新增模型调用用途枚举和线程上下文：

- `CHAT_RESPONSE`：聊天主回答及其 Tool Calling 模型轮次。
- `LONG_TERM_MEMORY_EXTRACTION`：长期记忆候选提取。
- `INTERVIEW`：面试问题、评分和报告等模型调用。
- `UNSPECIFIED`：没有显式上下文的兼容兜底值。

上下文 API 沿用项目已有的 `TokenUsageContextHolder` 和
`RequestMetadataContextHolder` 模式，通过 `try/finally` 恢复上一个值，
避免线程复用导致用途串线。

`StreamingAgentChatService` 和非流式聊天服务在调用模型服务时设置
`CHAT_RESPONSE`。`ModelLongTermMemoryExtractor` 在调用模型时设置
`LONG_TERM_MEMORY_EXTRACTION`。面试模型入口设置 `INTERVIEW`。

### 模型请求日志

日志移动到 `AgentScopeChatTextModel` 的真实 HTTP 请求边界：

- `complete()` 在发送非流式请求前记录。
- `completeStream()` 在发送流式请求前记录。
- `generate()` 和 `generateStream()` 不再重复记录。

日志使用实际发送的请求体，不再重新拼装固定 system prompt。日志头至少包含：

```text
MODEL_REQUEST purpose=CHAT_RESPONSE transport=HTTP stream=true
model=qwen3:8b tools=3
```

随后保留可复现 curl。API Key 继续掩码，请求体通过
`SensitiveJsonSanitizer` 脱敏。这里的 `transport=HTTP` 指 Java 服务到模型
服务的传输，与浏览器到 Java 服务的 WebSocket 是两条独立链路。

### Tool Call 日志

在 `ToolCallingModelService.executeToolCall()` 中记录：

```text
TOOL_CALL_STARTED id=<UUID> businessType=CHAT
conversationId=<id> tool=search_component_evidence arguments=<脱敏 JSON>
```

执行结束后记录：

```text
TOOL_CALL_FINISHED id=<UUID> businessType=CHAT
tool=search_component_evidence status=SUCCESS durationMs=328
evidenceCount=5 result=<脱敏 JSON>
```

参数和结果复用 `SensitiveJsonSanitizer`。失败时仍输出
`TOOL_CALL_FINISHED`，状态为 `FAILED`，并附带脱敏错误信息。日志记录失败不能
中断工具执行或覆盖原有数据库审计。

## 数据流

```text
浏览器 WebSocket
  -> ChatWebSocketHandler
  -> StreamingAgentChatService
  -> purpose=CHAT_RESPONSE
  -> ToolCallingModelService
  -> AgentScopeChatTextModel.completeStream()
  -> MODEL_REQUEST stream=true transport=HTTP
  -> 可选 TOOL_CALL_STARTED / TOOL_CALL_FINISHED
  -> WebSocket delta
  -> MemoryOrchestrator.recordTurn()
  -> ModelLongTermMemoryExtractor
  -> purpose=LONG_TERM_MEMORY_EXTRACTION
  -> AgentScopeChatTextModel.complete()
  -> MODEL_REQUEST stream=false transport=HTTP
```

## 错误处理

- 模型请求日志格式化失败时不得改变模型请求行为。
- Tool Call 日志使用已经脱敏的审计数据，避免二次解析失败。
- 缺少用途上下文时记录 `UNSPECIFIED`，不抛出异常。
- 上下文必须在成功、失败和异常路径中恢复。

## 测试

1. `ModelCallPurposeContextHolderTest`
   - 默认值为 `UNSPECIFIED`。
   - 嵌套上下文正确恢复。
   - 异常路径正确恢复。
2. `OpenAiRequestLoggerTest`
   - 日志预览包含 purpose、HTTP、stream、model 和 tools 数量。
   - 使用实际请求体。
   - API Key 和敏感字段被脱敏。
3. `AgentScopeChatTextModelTest`
   - `complete()` 只记录一次 `stream=false`。
   - `completeStream()` 只记录一次 `stream=true`。
   - `generate()` 和 `generateStream()` 不重复记录。
4. `ModelLongTermMemoryExtractorTest`
   - 模型调用期间用途为 `LONG_TERM_MEMORY_EXTRACTION`。
   - 调用完成后上下文恢复。
5. `StreamingAgentChatServiceTest`
   - 主回答模型调用期间用途为 `CHAT_RESPONSE`。
6. `ToolCallingModelServiceTest`
   - 成功和失败均输出开始/完成日志。
   - 参数、结果和错误信息均已脱敏。

## 验收标准

- 聊天主回答日志明确显示 `purpose=CHAT_RESPONSE` 和 `stream=true`。
- 长期记忆提取日志明确显示
  `purpose=LONG_TERM_MEMORY_EXTRACTION` 和 `stream=false`。
- Tool Call 日志能通过同一个 UUID 关联开始和完成事件。
- 日志不泄露 API Key、token、password、secret 等敏感信息。
- 现有聊天、面试、记忆和 Tool Calling 测试全部通过。
