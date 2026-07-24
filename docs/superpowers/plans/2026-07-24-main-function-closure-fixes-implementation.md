# 主分支功能闭环修复实施计划

> **面向智能体执行者：** 必须使用 `superpowers:subagent-driven-development`（推荐）或 `superpowers:executing-plans`，严格按任务顺序执行。每个步骤使用复选框跟踪状态。

**目标：** 修复 Function Calling 真流式、证据闸门、条件化工具装配、PostgreSQL 默认配置和 Windows Maven Wrapper，使聊天工具链路具备可验证的生产闭环。

**架构：** 在 `common/llm` 扩展 OpenAI compatible SSE 聚合能力，在 `biz/tool` 维护工具循环和证据状态，在 `config/tool` 根据真实依赖注册工具。面试继续以结构化快照作为持久化依据，不向 WebSocket 暴露模型 JSON。

**技术栈：** Java 17、Spring Boot 4、Spring WebSocket、Java HTTP Client、Jackson、JUnit 6、AssertJ、Mockito、Maven Wrapper。

---

## 文件结构

### 新建文件

- `src/main/java/com/example/demoscope/biz/tool/EvidenceRequirement.java`
  - 表示一次请求必须满足的组件证据集合，并判断工具结果能否满足要求。
- `src/main/java/com/example/demoscope/biz/tool/EvidenceRequirementPolicy.java`
  - 根据用户输入计算请求级证据要求。
- `src/main/java/com/example/demoscope/biz/tool/ConfiguredEvidenceRequirementPolicy.java`
  - 使用组件配置和 `ComponentMatcher` 实现确定性关键词匹配。
- `src/main/java/com/example/demoscope/constant/tool/DefaultComponentKnowledgeConfigs.java`
  - 保存数据库和无 JDBC 环境共用的默认组件配置。
- `src/test/java/com/example/demoscope/biz/tool/ConfiguredEvidenceRequirementPolicyTest.java`
  - 验证组件关键词匹配和证据结果判定。

### 修改文件

- `src/main/java/com/example/demoscope/common/llm/OpenAiChatCompletionClient.java`
  - 增加带工具定义并返回完整结果的流式完成接口。
- `src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java`
  - 解析流式正文、Tool Call 分片、响应 ID 和 usage。
- `src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
  - 使用原生 SSE 完成工具循环，并增加服务端证据闸门。
- `src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java`
  - 按开关、JDBC 和 pgvector 条件注册工具。
- `src/main/java/com/example/demoscope/common/jdbc/JdbcToolSchemaInitializer.java`
  - 使用共享默认组件配置初始化数据库。
- `src/main/resources/application.properties`
  - 修复 PostgreSQL 环境变量和默认 JDBC URL。
- `mvnw.cmd`
  - 修复普通目录下空 `Target` 的访问。
- `src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
  - 让 `FakeModel` 适配并记录新的流式接口。
- `src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java`
  - 让 `FakeStreamingChatTextModel` 适配新的流式接口。

---

### 任务 1：实现支持 Tool Call 的原生 SSE 完成

**文件：**

- 修改：`src/main/java/com/example/demoscope/common/llm/OpenAiChatCompletionClient.java`
- 修改：`src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java`
- 修改：`src/test/java/com/example/demoscope/common/llm/AgentScopeChatTextModelToolCallTest.java`
- 修改：`src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java`
- 修改：`src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
- 修改：`src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java`

- [ ] **步骤 1：编写流式 Tool Call 分片失败测试**

在 `AgentScopeChatTextModelToolCallTest` 增加一个本地 HTTP SSE 测试。服务端依次返回：

```text
data: {"id":"chatcmpl-tools-1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"search_component_evidence","arguments":"{\"question\":"}}]}}]}

data: {"id":"chatcmpl-tools-1","choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"Spring Boot\"}"}}]},"finish_reason":"tool_calls"}]}

data: {"id":"chatcmpl-tools-1","choices":[],"usage":{"prompt_tokens":20,"completion_tokens":8,"total_tokens":28}}

data: [DONE]
```

测试调用期望的新接口：

```java
OpenAiChatCompletion completion = model.completeStream(
        List.of(OpenAiChatMessage.user("Spring Boot 如何自动配置？")),
        List.of(componentEvidenceDefinition()),
        deltas::add);

assertThat(completion.responseId()).isEqualTo("chatcmpl-tools-1");
assertThat(completion.content()).isNull();
assertThat(completion.toolCalls()).containsExactly(new OpenAiToolCall(
        "call-1",
        "search_component_evidence",
        "{\"question\":\"Spring Boot\"}"));
assertThat(deltas).isEmpty();
assertThat(recorder.records).singleElement().satisfies(record -> {
    assertThat(record.streaming()).isTrue();
    assertThat(record.totalTokens()).isEqualTo(28);
});
```

- [ ] **步骤 2：运行测试并确认按预期失败**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=AgentScopeChatTextModelToolCallTest' test
```

预期：编译失败，提示 `completeStream` 不接受工具定义或不返回 `OpenAiChatCompletion`。

- [ ] **步骤 3：扩展流式客户端接口**

把接口改为：

```java
public interface OpenAiChatCompletionClient {

    OpenAiChatCompletion complete(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools);

    OpenAiChatCompletion completeStream(
            List<OpenAiChatMessage> messages,
            List<FunctionToolDefinition> tools,
            Consumer<String> onDelta);

    default void completeStream(
            List<OpenAiChatMessage> messages,
            Consumer<String> onDelta) {
        completeStream(messages, List.of(), onDelta);
    }
}
```

`ToolCallingConfig.StreamingChatTextModelOpenAiAdapter`、`ToolCallingModelServiceTest.FakeModel` 和 `ToolCallingConfigTest.FakeStreamingChatTextModel` 增加三参数方法。无工具适配器使用以下实现：

```java
@Override
public OpenAiChatCompletion completeStream(
        List<OpenAiChatMessage> messages,
        List<FunctionToolDefinition> tools,
        Consumer<String> onDelta) {
    if (tools != null && !tools.isEmpty()) {
        throw new IllegalStateException(
                "StreamingChatTextModel fallback cannot handle tool definitions.");
    }
    FlattenedMessages flattened = flatten(messages);
    StringBuilder answer = new StringBuilder();
    model.generateStream(
            flattened.systemPrompt(),
            flattened.userPrompt(),
            delta -> {
                answer.append(delta);
                onDelta.accept(delta);
            });
    return new OpenAiChatCompletion(
            "streaming-chat-text-model",
            answer.toString(),
            List.of());
}
```

- [ ] **步骤 4：实现 SSE 聚合器**

在 `AgentScopeChatTextModel` 中：

1. `sendStreamRequest` 返回 `CallResult<OpenAiChatCompletion>`。
2. `StreamResult` 增加正文缓冲和按 `index` 排序的 Tool Call 累加器。
3. `emitDelta` 同时解析 `content` 和 `tool_calls`。
4. 第一种有效增量决定本轮是文本模式还是工具模式。
5. 文本模式实时回调并累积完整正文。
6. 工具模式只累积 ID、函数名和 arguments。
7. 文本模式后出现 Tool Call，或工具模式后出现非空正文时抛出 `OpenAI compatible stream mixes content and tool calls.`。
8. `[DONE]` 后构造并返回 `OpenAiChatCompletion`。

核心 Tool Call 累加器使用：

```java
private static final class StreamingToolCall {
    private String id;
    private String type;
    private final StringBuilder name = new StringBuilder();
    private final StringBuilder arguments = new StringBuilder();

    OpenAiToolCall toToolCall() {
        if (!"function".equals(type)
                || id == null
                || id.isBlank()
                || name.isEmpty()) {
            throw new IllegalStateException(
                    "OpenAI compatible stream contains an invalid tool call.");
        }
        return new OpenAiToolCall(id, name.toString(), arguments.toString());
    }
}
```

- [ ] **步骤 5：增加正文分段和混合模式测试**

增加两个测试：

```java
assertThat(deltas).containsExactly("Spring ", "Boot");
assertThat(completion.content()).isEqualTo("Spring Boot");
assertThat(completion.toolCalls()).isEmpty();
```

以及：

```java
assertThatThrownBy(() -> model.completeStream(messages, tools, deltas::add))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("OpenAI compatible stream mixes content and tool calls.");
```

- [ ] **步骤 6：运行专项测试**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=AgentScopeChatTextModelTest,AgentScopeChatTextModelToolCallTest,ToolCallingConfigTest' test
```

预期：所有测试通过，流式 Token 记录仍只有一条。

- [ ] **步骤 7：提交**

```powershell
git add -- src/main/java/com/example/demoscope/common/llm/OpenAiChatCompletionClient.java src/main/java/com/example/demoscope/common/llm/AgentScopeChatTextModel.java src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java src/test/java/com/example/demoscope/common/llm src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java
git commit -m "feat: 支持流式 Function Calling 响应"
```

---

### 任务 2：增加请求级证据闸门并改造工具循环

**文件：**

- 新建：`src/main/java/com/example/demoscope/biz/tool/EvidenceRequirement.java`
- 新建：`src/main/java/com/example/demoscope/biz/tool/EvidenceRequirementPolicy.java`
- 新建：`src/main/java/com/example/demoscope/biz/tool/ConfiguredEvidenceRequirementPolicy.java`
- 新建：`src/test/java/com/example/demoscope/biz/tool/ConfiguredEvidenceRequirementPolicyTest.java`
- 修改：`src/main/java/com/example/demoscope/biz/tool/ToolCallingModelService.java`
- 修改：`src/test/java/com/example/demoscope/biz/tool/ToolCallingModelServiceTest.java`
- 修改：`src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceToolCallingTest.java`

- [ ] **步骤 1：编写证据策略失败测试**

测试使用 Spring Boot 和 Redis 两个组件配置：

```java
EvidenceRequirement requirement =
        policy.requirementFor("Spring Boot 自动配置为什么没有生效？")
                .orElseThrow();

assertThat(requirement.componentCodes()).containsExactly("spring-boot");
assertThat(policy.requirementFor("帮我润色一句话")).isEmpty();
```

再验证只有对应组件的一手证据可以满足要求：

```java
ToolCallResult result = ToolCallResult.success(
        "search_component_evidence",
        Map.of("componentCode", "spring-boot"),
        2);

assertThat(requirement.isSatisfiedBy(result)).isTrue();
```

- [ ] **步骤 2：运行测试并确认失败**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ConfiguredEvidenceRequirementPolicyTest' test
```

预期：编译失败，因为证据策略类型尚不存在。

- [ ] **步骤 3：实现证据要求类型**

`EvidenceRequirementPolicy`：

```java
public interface EvidenceRequirementPolicy {

    Optional<EvidenceRequirement> requirementFor(String userInput);

    static EvidenceRequirementPolicy none() {
        return ignored -> Optional.empty();
    }
}
```

`EvidenceRequirement` 保存不可变组件编码集合，`isSatisfiedBy` 必须同时满足：

- `toolName` 为 `search_component_evidence`
- `status` 为 `SUCCESS`
- `evidenceCount > 0`
- payload 的 `componentCode` 在要求集合内

`ConfiguredEvidenceRequirementPolicy` 每次请求读取 `findAllEnabled()`，使用：

```java
new ComponentMatcher(configurations)
        .match(userInput, null, List.of())
```

计算要求，确保数据库配置修改可以在下一次请求生效。

- [ ] **步骤 4：编写模型绕过工具的失败测试**

为 `ToolCallingModelServiceTest` 增加：

1. 第一轮流式返回未经验证的 `"直接猜测答案"`。
2. 第二轮返回 `search_component_evidence` Tool Call。
3. 工具返回 `componentCode=spring-boot`、`evidenceCount=2`。
4. 第三轮按 `"有证据"`、`"的答案"` 两段输出。

断言：

```java
assertThat(answer).isEqualTo("有证据的答案");
assertThat(deltas).containsExactly("有证据", "的答案");
assertThat(deltas).doesNotContain("直接猜测答案");
assertThat(model.streamCalls).hasSize(3);
```

再增加最大轮次内始终绕过工具的测试，断言只输出 `MAX_ROUNDS_CLARIFICATION`。

- [ ] **步骤 5：运行工具循环测试并确认失败**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ToolCallingModelServiceTest' test
```

预期：失败，因为当前 `generateStream` 使用同步 `complete`，也不检查证据。

- [ ] **步骤 6：实现流式工具循环和证据状态**

给 `ToolCallingModelService` 注入 `EvidenceRequirementPolicy`，保留原构造器并默认使用 `none()`，避免无关调用方一次性大改。

每次生成：

```java
Optional<EvidenceRequirement> requirement =
        evidenceRequirementPolicy.requirementFor(userPrompt);
boolean evidenceSatisfied = requirement.isEmpty();
```

每轮调用：

```java
List<String> bufferedDeltas = new ArrayList<>();
Consumer<String> roundConsumer = evidenceSatisfied
        ? onDelta
        : bufferedDeltas::add;
OpenAiChatCompletion completion = model.completeStream(
        messages,
        registry.definitions(),
        roundConsumer);
```

处理规则：

- 有 Tool Call：执行并追加结果；任一结果满足要求后更新 `evidenceSatisfied`。
- 无 Tool Call且证据已满足：返回流式完成的完整正文。
- 无 Tool Call且证据未满足：不发送缓冲正文，追加 assistant 消息和后端提醒消息，继续下一轮。
- 达到轮次上限：只发送并返回统一追问。

同步 `generate` 使用相同证据规则，避免面试 JSON 调用绕过证据。

- [ ] **步骤 7：运行业务专项测试**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ConfiguredEvidenceRequirementPolicyTest,ToolCallingModelServiceTest,StreamingAgentChatServiceToolCallingTest,InterviewAiJsonClientToolCallingTest' test
```

预期：全部通过；聊天测试收到多个真实 `delta`，面试仍返回完整可解析 JSON。

- [ ] **步骤 8：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/tool src/test/java/com/example/demoscope/biz/tool src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceToolCallingTest.java
git commit -m "feat: 增加工具证据闸门"
```

---

### 任务 3：按真实依赖装配工具和默认组件配置

**文件：**

- 新建：`src/main/java/com/example/demoscope/constant/tool/DefaultComponentKnowledgeConfigs.java`
- 修改：`src/main/java/com/example/demoscope/common/jdbc/JdbcToolSchemaInitializer.java`
- 修改：`src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java`
- 修改：`src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java`
- 修改：`src/test/java/com/example/demoscope/common/jdbc/JdbcToolSchemaInitializerTest.java`

- [ ] **步骤 1：编写条件装配失败测试**

在 `ToolCallingConfigTest` 增加三个上下文断言：

```java
assertThat(context).hasSingleBean(ComponentEvidenceTool.class);
assertThat(context).doesNotHaveBean(RagKnowledgeTool.class);
assertThat(context).doesNotHaveBean(DatabaseQueryTool.class);
assertThat(context.getBean(ComponentKnowledgeConfigRepository.class)
        .findAllEnabled()).isNotEmpty();
```

pgvector 开启且提供 `KnowledgeRetriever` 时：

```java
assertThat(context).hasSingleBean(RagKnowledgeTool.class);
```

工具关闭时：

```java
assertThat(context).doesNotHaveBean(TavilySearchClient.class);
assertThat(context.getBean(FunctionToolRegistry.class).definitions()).isEmpty();
assertThat(service.generate("system", "user", ToolCallContext.unknown()))
        .doesNotContain("工具调用规则");
```

- [ ] **步骤 2：运行测试并确认失败**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ToolCallingConfigTest' test
```

预期：失败，因为当前无 JDBC 时组件配置为空，并且 RAG/数据库工具仍被注册。

- [ ] **步骤 3：提取共享默认组件配置**

新建 `DefaultComponentKnowledgeConfigs`。把
`JdbcToolSchemaInitializer.java:50-204` 的完整 `DEFAULT_COMPONENT_CONFIGS`
数据块移动到该类并转换为 `ComponentKnowledgeConfig`，不得修改任何字段值。
必须完整迁移以下 17 个 `componentCode`：

```java
List.of(
        "spring-boot",
        "spring-framework",
        "spring-websocket",
        "spring-security",
        "mybatis",
        "mybatis-plus",
        "ruoyi",
        "sa-token",
        "redisson",
        "redis",
        "postgresql",
        "pgvector",
        "nacos",
        "kafka",
        "rabbitmq",
        "openai-api",
        "langchain4j");
```

类的公开结构固定为：

```java
public final class DefaultComponentKnowledgeConfigs {

    private static final List<ComponentKnowledgeConfig> VALUES =
            createValues();

    public static List<ComponentKnowledgeConfig> values() {
        return VALUES;
    }

    private static ComponentKnowledgeConfig component(
            String componentCode,
            String componentName,
            List<String> aliases,
            List<String> officialDomains,
            List<String> officialEntryUrls,
            List<String> stackOverflowTags,
            List<String> backendKeywords,
            int priority) {
        return new ComponentKnowledgeConfig(
                componentCode,
                componentName,
                aliases,
                officialDomains,
                officialEntryUrls,
                stackOverflowTags,
                backendKeywords,
                priority,
                true);
    }

    private DefaultComponentKnowledgeConfigs() {
    }
}
```

`createValues()` 返回上述源代码区间转换后的 17 个完整配置。迁移后删除
`JdbcToolSchemaInitializer.ComponentSeed`、`seed(...)` 和原数据块；初始化器遍历
`DefaultComponentKnowledgeConfigs.values()` 写入数据库。

- [ ] **步骤 4：实现条件化 Bean**

修改 `ToolCallingConfig`：

- Tavily、组件证据工具只在 `agentscope.tools.enabled=true` 时创建。
- 无 JDBC 时 `ComponentKnowledgeConfigRepository` 返回 `DefaultComponentKnowledgeConfigs::values`。
- `DatabaseQueryConfigRepository`、`DatabaseQueryExecutor` 和 `DatabaseQueryTool` 增加 `@ConditionalOnBean(JdbcOperations.class)`。
- `RagKnowledgeTool` 增加：

```java
@ConditionalOnProperty(
        name = "agentscope.pgvector.enabled",
        havingValue = "true")
```

- 注册表按固定顺序收集三个 `Optional` 工具：

```java
List<FunctionTool> tools = Stream.of(
                componentEvidenceTool,
                ragKnowledgeTool,
                databaseQueryTool)
        .flatMap(Optional::stream)
        .map(FunctionTool.class::cast)
        .toList();
```

- 工具关闭时注入 `EvidenceRequirementPolicy.none()`。
- 工具开启时注入 `ConfiguredEvidenceRequirementPolicy`。
- `ToolCallingModelService.initialMessages` 仅在注册表非空时应用 `ToolCallingPromptPolicy`。

- [ ] **步骤 5：验证默认配置仍完整写入数据库**

更新 `JdbcToolSchemaInitializerTest`，断言：

```java
assertThat(DefaultComponentKnowledgeConfigs.values())
        .extracting(ComponentKnowledgeConfig::componentCode)
        .contains(
                "spring-boot",
                "spring-framework",
                "spring-websocket",
                "ruoyi",
                "sa-token",
                "redis",
                "postgresql",
                "pgvector",
                "openai-api");
```

同时保留 JDBC `insert into ai_component_knowledge_config` 调用次数和幂等测试。

- [ ] **步骤 6：运行装配专项测试**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ToolCallingConfigTest,JdbcToolSchemaInitializerTest,ComponentEvidenceToolTest,ComponentMatcherTest' test
```

预期：全部通过，pgvector 关闭的上下文不会创建 RAG 工具。

- [ ] **步骤 7：提交**

```powershell
git add -- src/main/java/com/example/demoscope/constant/tool/DefaultComponentKnowledgeConfigs.java src/main/java/com/example/demoscope/common/jdbc/JdbcToolSchemaInitializer.java src/main/java/com/example/demoscope/config/tool/ToolCallingConfig.java src/test/java/com/example/demoscope/config/tool/ToolCallingConfigTest.java src/test/java/com/example/demoscope/common/jdbc/JdbcToolSchemaInitializerTest.java
git commit -m "fix: 按依赖条件装配模型工具"
```

---

### 任务 4：修复 PostgreSQL 默认配置和 Windows Maven Wrapper

**文件：**

- 修改：`src/main/resources/application.properties`
- 修改：`src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`
- 修改：`mvnw.cmd`

- [ ] **步骤 1：编写 PostgreSQL 配置失败测试**

在 `ApplicationPropertiesTest` 增加：

```java
assertEquals(
        "${AGENTSCOPE_PGVECTOR_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}",
        properties.getProperty("agentscope.pgvector.url"));
assertEquals(
        "${AGENTSCOPE_PGVECTOR_USERNAME:postgres}",
        properties.getProperty("agentscope.pgvector.username"));
assertEquals(
        "${AGENTSCOPE_PGVECTOR_PASSWORD:}",
        properties.getProperty("agentscope.pgvector.password"));
assertFalse(properties.getProperty("agentscope.pgvector.password")
        .contains("123456"));
```

- [ ] **步骤 2：运行配置测试并确认失败**

运行：

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ApplicationPropertiesTest' test
```

预期：失败，实际值仍带单引号且没有环境变量表达式。

- [ ] **步骤 3：修复 application.properties**

替换为：

```properties
agentscope.pgvector.url=${AGENTSCOPE_PGVECTOR_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}
agentscope.pgvector.username=${AGENTSCOPE_PGVECTOR_USERNAME:postgres}
agentscope.pgvector.password=${AGENTSCOPE_PGVECTOR_PASSWORD:}
```

运行 `ApplicationPropertiesTest`，预期通过。

- [ ] **步骤 4：复现 Windows Wrapper 错误**

在修改 `mvnw.cmd` 前运行：

```powershell
.\mvnw.cmd -v
```

预期：退出码非零，并包含 `Cannot index into a null array` 或 `Cannot start maven from wrapper`。

- [ ] **步骤 5：修复 Wrapper 目录判断**

把：

```powershell
if ((Get-Item $MAVEN_M2_PATH).Target[0] -eq $null) {
```

改为先保存目录项并判断目标：

```powershell
$MAVEN_M2_ITEM = Get-Item $MAVEN_M2_PATH
if ($null -eq $MAVEN_M2_ITEM.Target -or $MAVEN_M2_ITEM.Target.Count -eq 0) {
  $MAVEN_WRAPPER_DISTS = "$MAVEN_M2_PATH/wrapper/dists"
} else {
  $MAVEN_WRAPPER_DISTS = $MAVEN_M2_ITEM.Target[0] + "/wrapper/dists"
}
```

- [ ] **步骤 6：验证 Wrapper 和配置**

运行：

```powershell
.\mvnw.cmd -v
.\mvnw.cmd -B '-Dtest=ApplicationPropertiesTest,InterviewDatabaseConfigTest' test
```

预期：两个命令退出码均为零，Maven 输出版本，专项测试通过。

- [ ] **步骤 7：提交**

```powershell
git add -- src/main/resources/application.properties src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java mvnw.cmd
git commit -m "fix: 修复数据库配置和 Maven Wrapper"
```

---

### 任务 5：验证 WebSocket 闭环并完成最终审查

**文件：**

- 修改：`src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`
- 修改：`docs/superpowers/specs/2026-07-24-main-function-closure-fixes-design.md`，仅在实现与已批准设计存在必要差异时更新

- [ ] **步骤 1：增加聊天 WebSocket 顺序回归测试**

假模型先发送工具事件，再分两段发送最终文本。断言消息类型严格为：

```java
assertThat(types(session.sentText())).containsExactly(
        "start",
        "tool_call_started",
        "tool_call_finished",
        "delta",
        "delta",
        "done");
```

同时断言两个 `delta` 分别包含 `"Spring "` 和 `"Boot"`，而不是一次完整答案。

- [ ] **步骤 2：增加面试 WebSocket 边界回归测试**

断言面试仍保持：

```java
assertThat(types(session.sentText())).containsExactly(
        "start",
        "tool_call_started",
        "tool_call_finished",
        "delta",
        "snapshot",
        "done");
```

并断言所有 `delta.content` 都不包含结构化模型字段，例如 `"decision"`、`"followUpQuestion"` 或 JSON 代码块。

- [ ] **步骤 3：运行 WebSocket 和主流程专项测试**

运行：

```powershell
.\mvnw.cmd -B '-Dtest=ChatWebSocketHandlerTest,InterviewWebSocketHandlerTest,StreamingAgentChatServiceToolCallingTest,AgenticAuthenticatedInterviewFlowTest' test
```

预期：全部通过。

- [ ] **步骤 4：运行全量测试**

运行：

```powershell
.\mvnw.cmd -B test
```

预期：退出码为零，失败数和错误数均为零；如果未设置 `REDIS_INTEGRATION=true`，只允许真实 Redis 集成测试按既有条件跳过。

- [ ] **步骤 5：执行静态检查**

运行：

```powershell
git diff --check
git status --short
```

预期：`git diff --check` 无输出；状态只包含本计划范围内尚未提交的文件。

- [ ] **步骤 6：请求最终代码审查**

审查范围为设计提交之后至当前 HEAD：

```powershell
git log --oneline --decorate -8
git diff c604238..HEAD --stat
```

审查重点：

- SSE Tool Call 分片是否按 index 正确聚合。
- 是否存在重复模型调用或重复 Token 记录。
- 未满足证据时是否可能泄露草稿 delta。
- 条件 Bean 是否造成缺失依赖或启动回归。
- 工具关闭时是否完全恢复普通模型行为。
- 配置文件是否仍包含默认密码。

- [ ] **步骤 7：修复审查问题并重新验证**

所有 Critical 和 Important 问题必须修复；每个修复先增加失败测试，再执行对应专项测试和全量测试。

- [ ] **步骤 8：提交最终测试和审查修复**

```powershell
git add -- src/test docs/superpowers/specs/2026-07-24-main-function-closure-fixes-design.md
git commit -m "test: 完成主分支功能闭环验证"
```

如果没有新增文件或审查修复，不创建空提交。

---

## 完成标准

- Function Calling 最终回答由模型 SSE 多个 `delta` 实时输出。
- 工具轮和最终文本轮均不产生重复模型请求。
- 命中组件关键词时，没有成功一手证据就不能返回技术结论。
- 工具关闭时不注入工具提示词或证据策略。
- pgvector 关闭时不创建 RAG 工具，也不调用 Embedding API。
- 无 JDBC 时不声明数据库查询工具，Tavily 仍能使用内置组件配置。
- PostgreSQL 默认 URL 是合法 JDBC URL，源码不包含默认密码。
- `mvnw.cmd -v` 和 `mvnw.cmd -B test` 在 Windows 上可以运行。
- 全量自动化测试失败数和错误数均为零。
