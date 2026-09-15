# 长期记忆更新模块 04：高风险确认、通知与整体闭环实施计划

> **执行要求：** 逐 任务 使用 `superpowers:subagent-driven-development` 或 `superpowers:executing-plans`；先写失败测试、观察失败、实现最小行为、复测并提交。

**目标：** 完成高风险待确认的用户操作、跨流式请求的通知和断线恢复，以及日志、指标、安全和全链路验收。

**架构：** Controller 只映射身份和协议，`MemoryConfirmationService` 在 PostgreSQL 事务中重新验证风险并确认/拒绝，Worker 事务提交后通过领域通知端口发送脱敏事件。独立 `/ws/memories` 保持订阅，聊天 WebSocket 仍按 `done` 关闭；列表接口是可靠恢复来源。

**技术栈：** Spring WebMVC/WebSocket、现有本地 `CurrentUserProvider`、Spring JDBC、现有内置 HTML 页面、Spring Boot Actuator/Micrometer、JUnit 5、MockMvc、浏览器验收。

---

## 模块文件图

| 文件 | 职责 |
| --- | --- |
| 新建 `src/main/java/com/example/demoscope/domain/memory/MemoryNotificationSink.java` | Worker 到通知适配器的脱敏事件端口。 |
| 新建 `src/main/java/com/example/demoscope/service/memory/MemoryConfirmationService.java` | 用户确认、拒绝、过期和一次性授权。 |
| 新建 `src/main/java/com/example/demoscope/controller/memory/MemoryConfirmationController.java` | `GET/POST` 接口和 HTTP 状态映射。 |
| 新建 `src/main/java/com/example/demoscope/controller/memory/MemoryNotificationWebSocketHandler.java` | 独立鉴权订阅、按用户脱敏推送和断线清理。 |
| 修改 `src/main/java/com/example/demoscope/config/chat/WebSocketConfig.java` | 注册 `/ws/memories`，保留聊天/面试路由。 |
| 修改 `src/main/java/com/example/demoscope/service/memory/LongTermMemoryWorkerService.java`、`common/jdbc/memory/JdbcMemoryTransactionWriter.java` | 事务提交后通知；确认操作的再次裁决和终结审计。 |
| 修改 `src/main/resources/static/index.html` | 内置聊天页的确认入口、脱敏弹窗、REST 恢复和独立 WS。 |
| 修改 `pom.xml`、`src/main/resources/application.properties`、`src/main/java/com/example/demoscope/common/llm/OpenAiRequestLogger.java`、`AgentScopeChatTextModel.java`；新建 `config/memory/MemoryRuntimeConfig.java` | Actuator/Micrometer、积压指标和按用途禁止敏感日志/Token 请求正文。 |
| 新建 `src/main/resources/old-memory-cleanup.sql` | 仅供人工执行的旧表删除脚本，不在启动路径引用。 |
| 新建 `docs/operations/memory-dead-job-redrive.md` | 死信人工重投边界与旧载荷已清除的处置说明。 |
| 测试 | `MemoryConfirmationServiceTest`、`MemoryConfirmationControllerTest`、`MemoryNotificationWebSocketHandlerTest`、`MemoryMetricsTest`、`LongTermMemoryEndToEndTest` 和浏览器验收记录。 |

## 任务 1：用户确认、拒绝和过期事务

**文件：** 新建 `MemoryConfirmationService.java`、`MemoryConfirmationServiceTest.java`，修改 `JdbcMemoryTransactionWriter.java`、`JdbcMemoryConfirmationRepository.java`。

- [ ] **步骤 1：写失败测试。** 列表只含当前用户的脱敏项；确认后 `HIGH_RISK` 当前值/版本以密文保存，`CONFIRMATION/CONFIRMED` 审计只留脱敏预览；拒绝和过期清密文且不改当前值；并发确认/拒绝只能有一个成功；再次确认幂等；原候选重新判定为 `FORBIDDEN` 时确认必须拒绝。鉴权关闭的共享匿名用户不能确认或保存高风险记忆。

```java
assertEquals("CONFIRMED", service.confirm("u1", confirmationId).status());
assertEquals("CONFIRMED", service.confirm("u1", confirmationId).status());
assertThrows(MemoryConfirmationNotFoundException.class,
        () -> service.confirm("other-user", confirmationId));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemoryConfirmationServiceTest" test`，预期编译失败。
- [ ] **步骤 3：实现服务。** `pendingForUser(userId)` 只返回 `id/memoryKey/maskedValue/expiresAt`。确认事务固定执行：

```text
where id=? and user_id=? 锁定 PENDING 且未过期确认项
从待确认行读取分类、置信度、原始请求/会话/业务来源
解密候选，核对 HMAC、原键和作用域；不读取已清除的 Outbox 载荷
再次运行 FORBIDDEN 规则；一次性确认仅授权该 ID/键/HMAC
按记忆身份取得 advisory lock 和最新当前值，来源设 USER_CORRECTION
写加密当前值及有效版本；写 CONFIRMATION 审计
待确认标为 CONFIRMED，清除密文；整体提交
```

拒绝/过期只写终结审计、清密文，不写新有效版本。服务不返回完整敏感值。`agentscope.auth.enabled=false` 时 Worker 对 `HIGH_RISK` 候选直接审计拒绝，不生成不可访问的确认项。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: confirm encrypted high-risk memory`。

## 任务 2：薄 HTTP 确认接口与隔离状态码

**文件：** 新建 `src/main/java/com/example/demoscope/controller/memory/MemoryConfirmationController.java`、`src/test/java/com/example/demoscope/controller/memory/MemoryConfirmationControllerTest.java`，修改模块 02 已创建的 `src/main/java/com/example/demoscope/config/memory/MemoryDatabaseConfig.java` 装配确认服务；运行指标配置在任务 5 创建。

- [ ] **步骤 1：写失败测试。** 无 Token 返回 `401`；其他用户的 ID 返回 `404`；已过期返回 `410`；与相反决定冲突返回 `409`；当前用户列表 `200` 只含脱敏字段；确认/拒绝成功 `204`。请求体不接受 `userId`。

```java
mockMvc.perform(post("/api/memories/confirmations/{id}/confirm", confirmationId)
        .header("Authorization", "Bearer valid-token"))
        .andExpect(status().isNoContent());
mockMvc.perform(get("/api/memories/confirmations"))
        .andExpect(status().isUnauthorized());
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemoryConfirmationControllerTest" test`，预期 `404` 或编译失败。
- [ ] **步骤 3：实现 Controller。** 使用现有 `CurrentUserProvider.requireUserId(HttpServletRequest)`，方法签名固定：

```java
@GetMapping("/api/memories/confirmations")
public List<MemoryConfirmationView> pending(HttpServletRequest request);
@PostMapping("/api/memories/confirmations/{id}/confirm")
public ResponseEntity<Void> confirm(@PathVariable UUID id, HttpServletRequest request);
@PostMapping("/api/memories/confirmations/{id}/reject")
public ResponseEntity<Void> reject(@PathVariable UUID id, HttpServletRequest request);
```

Controller 仅映射用户 ID、调用 Service 和映射状态，不解密、分类或直接写 JDBC。REST 错误体不含原始敏感值。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: expose memory confirmation endpoints`。

## 任务 3：独立 WebSocket 脱敏通知与断线恢复

**文件：** 新建 `MemoryNotificationSink.java`、`MemoryNotificationWebSocketHandler.java`、`MemoryNotificationWebSocketHandlerTest.java`；修改 `WebSocketConfig.java`、`LongTermMemoryWorkerService.java`。

- [ ] **步骤 1：写失败测试。** 未鉴权订阅收不到事件；客户端第一条消息 `{type:"subscribe",token:"..."}` 后只订阅 Token 对应用户，不能指定别的用户；其他用户事件不投递；事件不含明文；连接关闭从用户会话表移除。Worker 在数据库事务提交之前不推送，提交后推送失败不回滚记忆任务；跨实例丢通知时列表接口仍恢复待确认项。

```java
handler.publish("u1", confirmationView);
verify(sessionForU1).sendMessage(argThat(message ->
        message.getPayload().contains("memory_confirmation_required")
        && !message.getPayload().contains("完整身份证号")));
verify(sessionForU2, never()).sendMessage(any());
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemoryNotificationWebSocketHandlerTest" test`，预期编译失败。
- [ ] **步骤 3：实现通知端口和 Handler。** 注册 `/ws/memories`，客户端只在第一条 `subscribe` 消息上传 Token，禁止 URL 查询参数传 Token。Handler 用 `CurrentUserProvider.requireUserId(token)` 绑定用户，使用线程安全会话表并串行发送；事件结构固定：

```json
{"type":"memory_confirmation_required","confirmationId":"...",
 "memoryKey":"...","maskedValue":"...","expiresAt":"..."}
```

Worker 在 `transactionWriter.completeJob()` 返回后查询本任务新建的待确认项并调用 `MemoryNotificationSink.publish(userId, view)`；发送失败仅安全日志，客户端通过 REST 列表恢复。鉴权关闭时不建立高风险订阅。现有 `/ws/chat` 和 `/ws/interviews` 的路由/`done` 不改。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: notify pending memory confirmations`。

## 任务 4：内置页面确认入口

仓库只有 `src/main/resources/static/index.html` 这一内置聊天页，没有独立面试前端；面试客户端可复用确认 REST 列表和 `/ws/memories`，第一版不凭空新增面试页面。

**文件：** 修改 `src/main/resources/static/index.html`，新建浏览器验收记录 `docs/testing/long-term-memory-confirmation-ui.md`。

- [ ] **步骤 1：写页面失败验收。** 启动本地测试服务后打开 `http://127.0.0.1:8081/`；当前页没有确认入口、脱敏列表与独立订阅，记录失败截图/步骤。仅用专用测试用户和虚构敏感值。当前聊天页没有项目 ID 输入，无法验证项目作用域。
- [ ] **步骤 2：实现界面。** 聊天仍是第一屏主工作流。页面加一个紧凑的“记忆确认”按钮和原生 `dialog`；列表行只显示键名、脱敏值、到期时间以及确认/拒绝两个命令。聊天工具栏加可选项目 ID 输入，只有显式填写时才把 `projectId` 送入 HTTP/WS 请求；不填不生成项目记忆，也不猜测 ID。客户端在登录、Token 变更、重连和页面 `visibilitychange` 时调用 `GET /api/memories/confirmations`，请求 Header 使用现有 `tokenHeaderName`。独立 WS 不随聊天 `done` 关闭：

```javascript
const memorySocket = new WebSocket(webSocketUrl("/ws/memories"));
memorySocket.onopen = () => memorySocket.send(JSON.stringify({
    type: "subscribe", token: tokenInput.value.trim()
}));
memorySocket.onmessage = event => {
    const payload = JSON.parse(event.data);
    if (payload.type === "memory_confirmation_required") {
        refreshPendingConfirmations();
    }
};
```

确认弹窗不得显示密文或完整高风险值；网络失败保留列表和错误状态，不误报已确认；响应 `204` 后重新查询列表。移动端 dialog/按钮不遮挡聊天输入和流式回答。
- [ ] **步骤 3：浏览器验证。** 用虚构身份证样例和本地登录 Token 完成“待确认 → 确认/拒绝 → 刷新恢复/消失”；断开独立 WS 后重新加载，列表仍可恢复。填写项目 ID 时请求确实携带它，空值时不携带。桌面和窄屏截图无裁切，聊天逐段回答不被确认事件混入正文。
- [ ] **步骤 4：提交。** 仅暂存页面与验收记录，提交 `feat: confirm memories in chat page`。

## 任务 5：指标、健康和日志安全

**文件：** 修改 `pom.xml`、`src/main/resources/application.properties`、`src/main/java/com/example/demoscope/common/llm/OpenAiRequestLogger.java`、`AgentScopeChatTextModel.java`，新建 `src/main/java/com/example/demoscope/config/memory/MemoryRuntimeConfig.java`、`src/test/java/com/example/demoscope/config/memory/MemoryMetricsTest.java`；修改 Worker/JDBC 安全日志，更新 `src/test/java/com/example/demoscope/common/llm/OpenAiRequestLoggerTest.java`、`AgentScopeChatTextModelTest.java`。

- [ ] **步骤 1：写失败测试。** Outbox 待处理数、死信数、最老等待秒数有 Gauge；动作/风险/确认有 Counter 或 Timer；健康详情只有数量与耗时，不含用户内容。`OpenAiRequestLoggerTest` 将用途设为 `LONG_TERM_MEMORY_EXTRACTION`，输入含虚构密码、JWT 和身份证时，请求预览不含正文片段或 `curl -d`，只保留用途、model、stream、tool 数量；其他用途现有日志测试仍通过。`AgentScopeChatTextModelTest` 验证该用途的 Token 记录仍有用量但 `rawRequestJson="[REDACTED]"`，`requestHash` 对占位字符串计算，失败时 `errorMessage` 仅为安全错误码；其它用途保持原记录。异常日志也不含解密明文。
- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemoryMetricsTest,OpenAiRequestLoggerTest,AgentScopeChatTextModelTest" test`，预期缺少 MeterRegistry/健康 Bean 或正文日志/Token 审计断言失败。
- [ ] **步骤 3：加 Actuator 与指标。** `pom.xml` 增加现有 Spring Boot 父 POM 管理版本的 `spring-boot-starter-actuator`，不自填版本；这是 [Spring Boot 4.0 官方推荐的启用方式](https://docs.spring.io/spring-boot/4.0/reference/actuator/enabling.html)。`OpenAiRequestLogger.buildRequestPreview()` 对 `LONG_TERM_MEMORY_EXTRACTION` 直接走仅元数据分支，不再经过通用正文清洗或打印 request body；其他用途保持原行为。`AgentScopeChatTextModel.record()` 对同一用途只把固定占位字符串及其 SHA-256 写入当前非空的 Token 审计列，错误消息改安全错误码，保留 Token 数和状态；其它用途原始请求记录不变。`MemoryRuntimeConfig` 注册 `outbox_pending_total/outbox_dead_total/outbox_oldest_wait_seconds/memory_update_total/memory_risk_total/memory_worker_duration/memory_confirmation_total`；Outbox SQL 按当前时间计算数量与等待秒数。`/actuator/health` 展示数量，不公开明文；`/actuator/metrics` 默认不向公网暴露，运营启用时单独配置受保护管理端口。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: observe memory update backlog`。

## 任务 6：整体验收、安全审计和旧表人工脚本

**文件：** 新建 `src/test/java/com/example/demoscope/service/memory/LongTermMemoryEndToEndTest.java`、`src/main/resources/old-memory-cleanup.sql`、`docs/operations/memory-dead-job-redrive.md`；修改被验收发现问题的本模块文件。

- [ ] **步骤 1：写全链路失败测试。** 普通 `project.java_version` 从 `17` 到 `21` 只召回 `21`；遗忘后不召回，模型推断不能恢复；低来源被拒审计；高风险确认后只保存密文且证据分析 `raw_content` 无原文；禁止候选无原文；聊天和面试失败时不入队；服务重启后租约过期任务重领，终态载荷清除。
- [ ] **步骤 2：运行测试。** `.\mvnw.cmd -B "-Dtest=LongTermMemoryEndToEndTest" test`，预期首次在未闭环路径失败。
- [ ] **步骤 3：修复发现的问题并写人工脚本。** 仅对专用旧表创建单独脚本，脚本头部写明“先备份并核对库名/表名，应用不调用本脚本”；SQL 仅包含 `agent_long_term_memories` 和 `long_term_memories` 两个明确表的 `DROP TABLE IF EXISTS`，不得包含 `knowledge_chunks` 或新记忆表。脚本只生成，不执行。死信操作说明写清 `DEAD` 原载荷已清除、第一版无管理员重投 HTTP API；只能从仍合法可读的业务记录产生新的 `requestId/eventType` 任务。面试可从持久业务记录重建；聊天若没有合法来源就标记无法重投，不恢复已清除载荷。
- [ ] **步骤 4：复测并提交。** 先运行专项，再运行 `.\mvnw.cmd -B test` 和 `git diff --check`；预期全量 `BUILD SUCCESS`、无空白错误。提交 `test: close memory update and confirmation flows`。

## 模块验收

- [ ] 确认三条业务流只有普通记忆自动更新；高风险必须由当前登录用户确认；鉴权关闭时不允许共享匿名用户确认。
- [ ] 浏览器测试桌面/移动端内置页，并确认独立通知 WS 与聊天 `done` 互不影响。
- [ ] 检查新表、证据审计、日志和 WebSocket 均无敏感原文；人工旧表脚本从未由应用或测试连接执行。
- [ ] 完成 [总体计划](2026-09-15-long-term-memory-overall-implementation.md) 的每条验收清单后，再进行最终代码审核和实施分支集成决策。
