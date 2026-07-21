# 鉴权开关与 Redis 短期记忆实施计划

> **供智能体执行：** 必须使用 `superpowers:subagent-driven-development`（推荐）或 `superpowers:executing-plans`，逐项执行并使用复选框跟踪进度。

**目标：** 为聊天和面试的 HTTP、Spring WebSocket 接口增加统一鉴权开关，并用共享 Redisson 实现按请求时间滚动保留 7 天的 Redis 短期记忆。

**架构：** 通过条件装配选择 RuoYi 或固定匿名身份提供者，控制器仅获取 `userId` 后转发给 service。公共 Redisson 与 Sa-Token 解耦，Redis Sorted Set 使用 Lua 原子清理、读取、写入和续期；入口创建的只读请求元数据通过项目既有的 ContextHolder 模式传给聊天与面试记忆链。

**技术栈：** Java 17、Spring Boot 4、Spring MVC、Spring WebSocket、Sa-Token 1.45、Redisson 3.52、Jackson、JUnit 5、Mockito、AssertJ。

---

## 执行约束

- 设计依据：`docs/superpowers/specs/2026-07-21-auth-switch-redis-short-term-memory-design.md`。
- 当前工作树包含尚未提交的 Function Calling 相关改动，尤其是聊天、面试、流式消息和配置文件。执行每个任务前先运行 `git diff -- <目标文件>`，只保留并暂存本计划新增的改动，不覆盖已有内容。
- 每次提交前运行 `git diff --cached --name-only` 和 `git diff --cached --check`。如果目标文件已有无法分离的改动，先完成测试但暂不提交该文件，并在任务记录中注明，禁止把无关改动混入提交。
- 所有新增文档、注释和用户可见文本使用中文；Java 类型名、配置键和协议字段保持英文。
- Redis 集成测试默认不依赖本机 Redis；实际 Redis 测试通过 `REDIS_INTEGRATION=true` 显式启用。

## 文件结构

**新增文件**

- `src/main/java/com/example/demoscope/domain/request/RequestMetadata.java`：不可变请求编号和请求到达时间。
- `src/main/java/com/example/demoscope/common/request/RequestMetadataContextHolder.java`：嵌套安全的请求元数据上下文。
- `src/main/java/com/example/demoscope/config/redis/CommonRedisConfig.java`：唯一 Redisson 客户端和启动连通性检查。
- `src/main/java/com/example/demoscope/config/auth/AuthProperties.java`：鉴权类型化配置。
- `src/main/java/com/example/demoscope/config/auth/AuthenticationConfig.java`：匿名身份条件装配。
- `src/main/java/com/example/demoscope/biz/auth/CurrentUserProvider.java`：HTTP/WebSocket 统一身份接口。
- `src/main/java/com/example/demoscope/biz/auth/RuoyiCurrentUserProvider.java`：RuoYi 令牌身份实现。
- `src/main/java/com/example/demoscope/biz/auth/AnonymousCurrentUserProvider.java`：固定匿名身份实现。
- `src/main/java/com/example/demoscope/domain/auth/AuthenticationServiceUnavailableException.java`：鉴权基础设施故障。
- `src/main/java/com/example/demoscope/controller/auth/AuthenticationExceptionHandler.java`：HTTP 401/503 映射。
- `src/main/java/com/example/demoscope/config/memory/ShortTermMemoryProperties.java`：短期记忆上限和 TTL。
- `src/main/java/com/example/demoscope/constant/memory/MemoryConstants.java`：Redis 键前缀。
- `src/main/java/com/example/demoscope/common/memory/ShortTermMemoryKeyFactory.java`：哈希 Redis 键。
- `src/main/java/com/example/demoscope/common/memory/RedisMemoryScripts.java`：读取和写入 Lua 脚本。
- `src/main/java/com/example/demoscope/common/memory/RedisShortTermMemoryStore.java`：Redis 短期记忆适配器。
- 对应测试放在同包的 `src/test/java/com/example/demoscope/**` 下。

**删除文件**

- `src/main/java/com/example/demoscope/biz/auth/AuthenticatedUserContext.java`
- `src/main/java/com/example/demoscope/biz/auth/RuoyiSaTokenUserContext.java`
- `src/main/java/com/example/demoscope/common/memory/InMemoryShortTermMemoryStore.java`
- 原实现对应测试改名并迁移，不保留两套默认实现。

**主要修改文件**

- `src/main/java/com/example/demoscope/config/auth/RuoyiAuthConfig.java`
- `src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java`
- `src/main/java/com/example/demoscope/biz/auth/BearerTokenExtractor.java`
- `src/main/java/com/example/demoscope/domain/memory/MemoryTurn.java`
- `src/main/java/com/example/demoscope/domain/memory/ShortTermMemoryStore.java`
- `src/main/java/com/example/demoscope/service/memory/MemoryOrchestrator.java`
- `src/main/java/com/example/demoscope/controller/chat/AgentChatController.java`
- `src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java`
- `src/main/java/com/example/demoscope/controller/interview/InterviewController.java`
- `src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java`
- `src/main/java/com/example/demoscope/controller/stream/StreamMessage.java`
- `src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- `src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- `src/main/java/com/example/demoscope/biz/memory/InterviewMemoryContextProvider.java`
- `src/main/java/com/example/demoscope/biz/memory/DefaultInterviewMemoryWriter.java`
- `src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`
- `src/main/java/com/example/demoscope/service/runtime/AgentRuntimeConfigService.java`
- `src/main/resources/application.properties`
- `src/main/resources/static/index.html`

### 任务 1：建立请求元数据上下文

**文件：**

- 新建：`src/main/java/com/example/demoscope/domain/request/RequestMetadata.java`
- 新建：`src/main/java/com/example/demoscope/common/request/RequestMetadataContextHolder.java`
- 测试：`src/test/java/com/example/demoscope/common/request/RequestMetadataContextHolderTest.java`

- [ ] **步骤 1：先写失败测试**

测试固定时钟创建的 `requestAt`、唯一 `requestId`、嵌套上下文恢复以及异常后的清理：

```java
class RequestMetadataContextHolderTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-07-21T02:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsMetadataFromClockAndRestoresNestedContext() {
        RequestMetadata outer = RequestMetadata.create(CLOCK);
        RequestMetadata inner = new RequestMetadata(
                "request-inner", Instant.parse("2026-07-21T03:00:00Z"));

        RequestMetadataContextHolder.runWithContext(outer, () -> {
            assertEquals(outer, RequestMetadataContextHolder.current().orElseThrow());
            RequestMetadataContextHolder.runWithContext(inner, () ->
                    assertEquals(inner, RequestMetadataContextHolder.current().orElseThrow()));
            assertEquals(outer, RequestMetadataContextHolder.current().orElseThrow());
        });

        assertTrue(RequestMetadataContextHolder.current().isEmpty());
        assertEquals(CLOCK.instant(), outer.requestAt());
        assertFalse(outer.requestId().isBlank());
    }

    @Test
    void clearsContextWhenOperationFails() {
        assertThrows(IllegalStateException.class, () ->
                RequestMetadataContextHolder.callWithContext(
                        RequestMetadata.create(CLOCK),
                        () -> { throw new IllegalStateException("boom"); }));
        assertTrue(RequestMetadataContextHolder.current().isEmpty());
    }
}
```

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=RequestMetadataContextHolderTest test`

预期：编译失败，提示 `RequestMetadata` 和 `RequestMetadataContextHolder` 不存在。

- [ ] **步骤 3：实现最小请求上下文**

`RequestMetadata` 使用以下完整结构：

```java
public record RequestMetadata(String requestId, Instant requestAt) {
    public RequestMetadata {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        Objects.requireNonNull(requestAt, "requestAt");
    }

    public static RequestMetadata create(Clock clock) {
        return new RequestMetadata(
                UUID.randomUUID().toString(),
                Objects.requireNonNull(clock, "clock").instant());
    }
}
```

`RequestMetadataContextHolder` 提供 `current`、`currentOrCreate`、`runWithContext`、`callWithContext` 和 `callWithCurrentOrNew`。所有执行方法必须在 `finally` 中恢复旧值：

```java
public final class RequestMetadataContextHolder {
    private static final ThreadLocal<RequestMetadata> CONTEXT = new ThreadLocal<>();

    private RequestMetadataContextHolder() {
    }

    public static Optional<RequestMetadata> current() {
        return Optional.ofNullable(CONTEXT.get());
    }

    public static RequestMetadata currentOrCreate(Clock clock) {
        return current().orElseGet(() -> RequestMetadata.create(clock));
    }

    public static void runWithContext(RequestMetadata metadata, Runnable operation) {
        callWithContext(metadata, () -> { operation.run(); return null; });
    }

    public static <T> T callWithCurrentOrNew(Clock clock, Supplier<T> operation) {
        RequestMetadata current = CONTEXT.get();
        return current == null
                ? callWithContext(RequestMetadata.create(clock), operation)
                : operation.get();
    }

    public static <T> T callWithContext(RequestMetadata metadata, Supplier<T> operation) {
        RequestMetadata previous = CONTEXT.get();
        CONTEXT.set(Objects.requireNonNull(metadata, "metadata"));
        try {
            return Objects.requireNonNull(operation, "operation").get();
        } finally {
            if (previous == null) CONTEXT.remove(); else CONTEXT.set(previous);
        }
    }
}
```

- [ ] **步骤 4：运行测试确认通过**

运行：`.\mvnw.cmd -Dtest=RequestMetadataContextHolderTest test`

预期：2 个测试通过。

- [ ] **步骤 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/request/RequestMetadata.java src/main/java/com/example/demoscope/common/request/RequestMetadataContextHolder.java src/test/java/com/example/demoscope/common/request/RequestMetadataContextHolderTest.java
git commit -m "feat: 增加请求元数据上下文"
```

### 任务 2：将 Redisson 提升为公共基础设施

**文件：**

- 新建：`src/main/java/com/example/demoscope/config/redis/CommonRedisConfig.java`
- 新建：`src/test/java/com/example/demoscope/config/redis/CommonRedisConfigTest.java`
- 修改：`src/main/java/com/example/demoscope/config/auth/RuoyiAuthConfig.java`
- 修改：`src/test/java/com/example/demoscope/config/auth/RuoyiAuthConfigTest.java`
- 修改：`src/test/java/com/example/demoscope/testsupport/TestRedissonConfig.java`

- [ ] **步骤 1：先写公共 Redis 配置失败测试**

覆盖无账号配置、账号密码配置、RuoYi 兼容 `CompositeCodec`、PING 成功和 PING 失败：

```java
@Test
void createsRuoYiCompatibleSingleServerConfig() {
    Config config = CommonRedisConfig.redissonConfig("localhost", 6379, 2, "", "");
    SingleServerConfig server = config.useSingleServer();
    assertEquals("redis://localhost:6379", server.getAddress());
    assertEquals(2, server.getDatabase());
    assertNull(server.getUsername());
    assertInstanceOf(CompositeCodec.class, config.getCodec());
}

@Test
void startupVerifierRejectsUnavailableRedis() {
    RedissonClient client = mock(RedissonClient.class);
    NodesGroup<Node> nodes = mock(NodesGroup.class);
    when(client.getNodesGroup()).thenReturn(nodes);
    when(nodes.pingAll(5, TimeUnit.SECONDS)).thenReturn(false);

    ApplicationRunner runner = CommonRedisConfig.redisStartupVerifier(client);
    assertThrows(IllegalStateException.class, () -> runner.run(null));
}
```

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=CommonRedisConfigTest,RuoyiAuthConfigTest test`

预期：`CommonRedisConfig` 不存在。

- [ ] **步骤 3：实现公共客户端和启动探测**

把 `RuoyiAuthConfig` 中 `RedissonClient`、`redissonConfig`、`ruoyiCodec` 原样迁移到 `CommonRedisConfig`，并增加：

```java
@Bean(destroyMethod = "shutdown")
@ConditionalOnMissingBean(RedissonClient.class)
RedissonClient redissonClient(
        @Value("${spring.data.redis.host:localhost}") String host,
        @Value("${spring.data.redis.port:6379}") int port,
        @Value("${spring.data.redis.database:0}") int database,
        @Value("${spring.data.redis.username:}") String username,
        @Value("${spring.data.redis.password:}") String password) {
    return Redisson.create(redissonConfig(host, port, database, username, password));
}

@Bean
static ApplicationRunner redisStartupVerifier(RedissonClient client) {
    return ignored -> {
        if (!client.getNodesGroup().pingAll(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Redis 启动连通性检查失败");
        }
    };
}

static Config redissonConfig(
        String host,
        int port,
        int database,
        String username,
        String password) {
    Config config = new Config();
    config.setCodec(ruoyiCodec());
    SingleServerConfig server = config.useSingleServer()
            .setAddress("redis://" + host + ":" + port)
            .setDatabase(database);
    if (StringUtils.hasText(username)) server.setUsername(username);
    if (StringUtils.hasText(password)) server.setPassword(password);
    return config;
}

private static CompositeCodec ruoyiCodec() {
    ObjectMapper mapper = new ObjectMapper();
    mapper.registerModule(new JavaTimeModule());
    mapper.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
    mapper.activateDefaultTyping(
            LaissezFaireSubTypeValidator.instance,
            ObjectMapper.DefaultTyping.NON_FINAL);
    TypedJsonJacksonCodec jsonCodec = new TypedJsonJacksonCodec(Object.class, mapper);
    return new CompositeCodec(StringCodec.INSTANCE, jsonCodec, jsonCodec);
}
```

`TestRedissonConfig` 必须让启动检查成功：

```java
@Bean
RedissonClient testRedissonClient() {
    RedissonClient client = mock(RedissonClient.class);
    @SuppressWarnings("unchecked")
    NodesGroup<Node> nodes = mock(NodesGroup.class);
    when(client.getNodesGroup()).thenReturn(nodes);
    when(nodes.pingAll(anyLong(), any(TimeUnit.class))).thenReturn(true);
    return client;
}
```

- [ ] **步骤 4：从 RuoYi 配置删除 Redis 客户端职责**

`RuoyiAuthConfig` 只保留 `SaTokenConfig`、`SaTokenDao`、`SaTokenFacade` 和用户身份 Bean。将原配置测试中的 Redisson 断言移动到 `CommonRedisConfigTest`，`RuoyiAuthConfigTest` 只保留：

```java
@Test
void usesConfiguredTokenNameForSharedRuoYiRedisKeys() {
    SaTokenConfig config = RuoyiAuthConfig.saTokenConfig("Authorization");
    assertEquals("Authorization", config.getTokenName());
}
```

- [ ] **步骤 5：运行测试确认通过**

运行：`.\mvnw.cmd -Dtest=CommonRedisConfigTest,RuoyiAuthConfigTest,DemoScopeApplicationTests test`

预期：公共 Redis、RuoYi 配置和应用上下文测试通过；测试环境不连接本机 6379。

- [ ] **步骤 6：提交**

```powershell
git add -- src/main/java/com/example/demoscope/config/redis/CommonRedisConfig.java src/test/java/com/example/demoscope/config/redis/CommonRedisConfigTest.java src/main/java/com/example/demoscope/config/auth/RuoyiAuthConfig.java src/test/java/com/example/demoscope/config/auth/RuoyiAuthConfigTest.java src/test/java/com/example/demoscope/testsupport/TestRedissonConfig.java
git commit -m "refactor: 统一公共 Redisson 配置"
```

### 任务 3：实现条件鉴权策略

**文件：**

- 新建：`src/main/java/com/example/demoscope/config/auth/AuthProperties.java`
- 新建：`src/main/java/com/example/demoscope/config/auth/AuthenticationConfig.java`
- 新建：`src/main/java/com/example/demoscope/biz/auth/CurrentUserProvider.java`
- 新建：`src/main/java/com/example/demoscope/biz/auth/RuoyiCurrentUserProvider.java`
- 新建：`src/main/java/com/example/demoscope/biz/auth/AnonymousCurrentUserProvider.java`
- 新建：`src/main/java/com/example/demoscope/domain/auth/AuthenticationServiceUnavailableException.java`
- 修改：`src/main/java/com/example/demoscope/biz/auth/BearerTokenExtractor.java`
- 修改：`src/main/java/com/example/demoscope/config/auth/RuoyiAuthConfig.java`
- 修改：`src/main/java/com/example/demoscope/constant/auth/AuthConstants.java`
- 修改：`src/main/resources/application.properties`
- 删除：`src/main/java/com/example/demoscope/biz/auth/AuthenticatedUserContext.java`
- 删除：`src/main/java/com/example/demoscope/biz/auth/RuoyiSaTokenUserContext.java`
- 测试：`src/test/java/com/example/demoscope/config/auth/AuthenticationConfigTest.java`
- 测试：`src/test/java/com/example/demoscope/biz/auth/CurrentUserProviderTest.java`
- 修改：`src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`
- 删除：`src/test/java/com/example/demoscope/biz/auth/RuoyiSaTokenUserContextTest.java`

- [ ] **步骤 1：写身份策略和条件装配失败测试**

覆盖默认开启、关闭时只有匿名 Provider、原始/Bearer 令牌都可解析、空令牌 401 语义、Redis 异常 503 语义：

```java
@Test
void anonymousProviderIgnoresBothHttpAndWebSocketTokens() {
    AnonymousCurrentUserProvider provider = new AnonymousCurrentUserProvider("anonymous-test");
    assertEquals("anonymous-test", provider.requireUserId(mock(HttpServletRequest.class)));
    assertEquals("anonymous-test", provider.requireUserId("attacker-token"));
}

@Test
void ruoyiProviderSeparatesInvalidTokenFromInfrastructureFailure() {
    RuoyiCurrentUserProvider invalid = provider(token -> null);
    assertThrows(UnauthenticatedUserException.class,
            () -> invalid.requireUserId("Bearer invalid"));

    RuoyiCurrentUserProvider unavailable = provider(token -> {
        throw new IllegalStateException("redis down");
    });
    assertThrows(AuthenticationServiceUnavailableException.class,
            () -> unavailable.requireUserId("valid-looking-token"));
}

private RuoyiCurrentUserProvider provider(SaTokenFacade facade) {
    return new RuoyiCurrentUserProvider(
            new BearerTokenExtractor("Authorization"), facade);
}
```

使用 `ApplicationContextRunner` 分别设置 `agentscope.auth.enabled=true/false`，断言 `CurrentUserProvider` 的具体类型以及 `SaTokenDao`、`SaTokenFacade` 是否存在。

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=AuthenticationConfigTest,CurrentUserProviderTest,ApplicationPropertiesTest test`

预期：新类型不存在或属性断言失败。

- [ ] **步骤 3：实现类型化配置和统一接口**

先在 `AuthConstants` 集中定义配置名与默认值，并让条件注解、属性类和运行时配置服务引用这些常量：

```java
public static final String AUTH_ENABLED_PROPERTY = "agentscope.auth.enabled";
public static final String ANONYMOUS_USER_ID_PROPERTY = "agentscope.auth.anonymous-user-id";
public static final String DEFAULT_ANONYMOUS_USER_ID = "anonymous";
public static final String RUOYI_TOKEN_NAME_PROPERTY = "agentscope.auth.ruoyi.token-name";
public static final String DEFAULT_TOKEN_HEADER = "Authorization";
public static final String BEARER_PREFIX = "Bearer ";
```

`AuthProperties` 使用 `@ConfigurationProperties("agentscope.auth")`，默认值固定如下，并在 setter 中拒绝空值：

```java
public class AuthProperties {
    private boolean enabled = true;
    private String anonymousUserId = "anonymous";
    private final Ruoyi ruoyi = new Ruoyi();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAnonymousUserId() {
        return anonymousUserId;
    }

    public void setAnonymousUserId(String anonymousUserId) {
        this.anonymousUserId = requireText(anonymousUserId, "anonymous-user-id");
    }

    public Ruoyi getRuoyi() {
        return ruoyi;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    public static final class Ruoyi {
        private String tokenName = "Authorization";

        public String getTokenName() {
            return tokenName;
        }

        public void setTokenName(String tokenName) {
            this.tokenName = requireText(tokenName, "ruoyi.token-name");
        }
    }
}
```

统一接口和两个实现必须提供 HTTP 与 WebSocket 两个入口：

```java
public interface CurrentUserProvider {
    String requireUserId(HttpServletRequest request);
    String requireUserId(String rawToken);
}

public final class AnonymousCurrentUserProvider implements CurrentUserProvider {
    private final String userId;
    public AnonymousCurrentUserProvider(String userId) {
        if (userId == null || userId.isBlank()) throw new IllegalArgumentException("anonymous userId must not be blank");
        this.userId = userId.trim();
    }
    public String requireUserId(HttpServletRequest request) { return userId; }
    public String requireUserId(String rawToken) { return userId; }
}
```

`BearerTokenExtractor` 增加 `normalize(String rawToken)`，`extract(request)` 只读取 Header 后委托该方法。`RuoyiCurrentUserProvider` 对 `null/blank loginId` 抛 `UnauthenticatedUserException`，对其他 `RuntimeException` 包装为 `AuthenticationServiceUnavailableException("authentication service unavailable", cause)`。

- [ ] **步骤 4：实现条件 Bean**

`AuthenticationConfig` 始终启用属性，只有关闭鉴权时创建匿名 Provider：

```java
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class AuthenticationConfig {
    @Bean
    @ConditionalOnProperty(name = "agentscope.auth.enabled", havingValue = "false")
    @ConditionalOnMissingBean(CurrentUserProvider.class)
    CurrentUserProvider anonymousCurrentUserProvider(AuthProperties properties) {
        return new AnonymousCurrentUserProvider(properties.getAnonymousUserId());
    }
}
```

`RuoyiAuthConfig` 类增加：

```java
@ConditionalOnProperty(
        name = "agentscope.auth.enabled",
        havingValue = "true",
        matchIfMissing = true)
```

并在该类中创建 `BearerTokenExtractor`、Sa-Token Bean 和 `RuoyiCurrentUserProvider`；Provider Bean 同样加 `@ConditionalOnMissingBean(CurrentUserProvider.class)`。关闭鉴权时不得创建 `SaTokenConfig`、`SaTokenDao`、`SaTokenFacade`。

- [ ] **步骤 5：写入应用默认配置**

```properties
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:true}
agentscope.auth.anonymous-user-id=${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}
agentscope.auth.ruoyi.token-name=${AGENTSCOPE_RUOYI_TOKEN_NAME:Authorization}
```

更新 `ApplicationPropertiesTest`，精确断言以上三个值。

- [ ] **步骤 6：运行测试确认通过**

运行：`.\mvnw.cmd -Dtest=AuthenticationConfigTest,CurrentUserProviderTest,ApplicationPropertiesTest,RuoyiAuthConfigTest test`

预期：全部通过，关闭鉴权上下文不包含 Sa-Token Bean。

- [ ] **步骤 7：提交**

```powershell
git add -- src/main/java/com/example/demoscope/config/auth src/main/java/com/example/demoscope/biz/auth src/main/java/com/example/demoscope/domain/auth src/main/java/com/example/demoscope/constant/auth/AuthConstants.java src/main/resources/application.properties src/test/java/com/example/demoscope/config/auth src/test/java/com/example/demoscope/biz/auth
git commit -m "feat: 增加可切换的统一身份策略"
```

### 任务 4：接入 HTTP、运行时配置和演示页

**文件：**

- 新建：`src/main/java/com/example/demoscope/controller/auth/AuthenticationExceptionHandler.java`
- 修改：`src/main/java/com/example/demoscope/controller/chat/AgentChatController.java`
- 修改：`src/main/java/com/example/demoscope/controller/interview/InterviewController.java`
- 修改：`src/main/java/com/example/demoscope/service/runtime/AgentRuntimeConfigService.java`
- 修改：`src/main/resources/static/index.html`
- 修改：`src/test/java/com/example/demoscope/controller/chat/AgentChatControllerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewControllerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/runtime/AgentRuntimeConfigControllerTest.java`

- [ ] **步骤 1：先写 HTTP 401、503 和匿名模式失败测试**

在聊天和面试控制器测试中把假实现迁移为 `CurrentUserProvider`，并增加基础设施故障：

```java
@Test
void chatReturnsServiceUnavailableWhenAuthenticationBackendFails() throws Exception {
    currentUserProvider.failure = new AuthenticationServiceUnavailableException("authentication service unavailable");
    mockMvc.perform(post("/api/chat")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"conversationId":"c-1","message":"hello"}"""))
            .andExpect(status().isServiceUnavailable());
}

@Test
void anonymousProviderAllowsRequestWithoutToken() throws Exception {
    CapturingAgentChatService service = new CapturingAgentChatService();
    MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AgentChatController(service, new AnonymousCurrentUserProvider("anonymous")))
            .setControllerAdvice(new AuthenticationExceptionHandler())
            .build();
    mvc.perform(post("/api/chat").contentType(APPLICATION_JSON)
            .content("""{"conversationId":"c-1","message":"hello"}"""))
            .andExpect(status().isOk());
    assertEquals("anonymous", service.lastUserId);
}
```

运行时配置测试增加 `jsonPath("$.authEnabled").value(false/true)`。

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=AgentChatControllerTest,InterviewControllerTest,AgentRuntimeConfigControllerTest test`

预期：控制器构造器类型、503 映射和 `authEnabled` 断言失败。

- [ ] **步骤 3：实现薄控制器和统一异常映射**

两个控制器只注入 `CurrentUserProvider` 并直接调用：

```java
String userId = currentUserProvider.requireUserId(servletRequest);
```

删除各控制器中的 `UnauthenticatedUserException` 捕获。新增统一 Advice：

```java
@RestControllerAdvice
public class AuthenticationExceptionHandler {
    @ExceptionHandler(UnauthenticatedUserException.class)
    ResponseEntity<Void> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    @ExceptionHandler(AuthenticationServiceUnavailableException.class)
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
```

- [ ] **步骤 4：公开鉴权状态并更新页面行为**

`AgentRuntimeConfigService.AgentRuntimeConfigResponse` 新增顶层 `boolean authEnabled`，值来自 `AuthProperties.isEnabled()`；保留现有 `ruoyiAuth.tokenHeaderName` 兼容字段。

`index.html` 增加 `let authEnabled = true`。加载 `/api/config` 后执行：

```javascript
authEnabled = config.authEnabled !== false;
tokenInput.disabled = !authEnabled;
tokenInput.closest(".field").hidden = !authEnabled;
```

WebSocket 请求体只在开启鉴权时附加令牌：

```javascript
const payload = { conversationId, message };
if (authEnabled) payload.token = tokenInput.value.trim();
socket.send(JSON.stringify(payload));
```

同时把页面“短期记忆保存在当前进程”改为“短期记忆在 Redis 中滚动保留 7 天”。

- [ ] **步骤 5：运行测试确认通过**

运行：`.\mvnw.cmd -Dtest=AgentChatControllerTest,InterviewControllerTest,AgentRuntimeConfigControllerTest test`

预期：HTTP 鉴权开启、关闭、401、503 和运行时配置测试全部通过。

- [ ] **步骤 6：提交**

```powershell
git add -- src/main/java/com/example/demoscope/controller/auth/AuthenticationExceptionHandler.java src/main/java/com/example/demoscope/controller/chat/AgentChatController.java src/main/java/com/example/demoscope/controller/interview/InterviewController.java src/main/java/com/example/demoscope/service/runtime/AgentRuntimeConfigService.java src/main/resources/static/index.html src/test/java/com/example/demoscope/controller/chat/AgentChatControllerTest.java src/test/java/com/example/demoscope/controller/interview/InterviewControllerTest.java src/test/java/com/example/demoscope/controller/runtime/AgentRuntimeConfigControllerTest.java
git commit -m "feat: 为 HTTP 接口接入鉴权开关"
```

### 任务 5：统一 WebSocket 鉴权和错误协议

**文件：**

- 修改：`src/main/java/com/example/demoscope/controller/stream/StreamMessage.java`
- 修改：`src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java`
- 修改：`src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java`
- 修改：`src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerToolCallTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java`

- [ ] **步骤 1：先写 WebSocket 双模式和错误代码失败测试**

聊天与面试各覆盖 RuoYi Provider、匿名 Provider、401 和 503。错误 JSON 固定为：

```json
{"type":"error","message":"invalid authentication token","status":"UNAUTHORIZED"}
```

```json
{"type":"error","message":"authentication service unavailable","status":"SERVICE_UNAVAILABLE"}
```

匿名测试不发送 `token`，并验证 service 收到 `anonymous`。

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=ChatWebSocketHandlerTest,InterviewWebSocketHandlerTest test`

预期：构造器仍依赖 `SaTokenFacade`，错误消息没有 `status`。

- [ ] **步骤 3：扩展流式错误协议**

在 `StreamMessage` 保留现有 `error(String)`，增加：

```java
public static StreamMessage error(String status, String message) {
    return new StreamMessage(
            "error", null, null, null, null, null,
            requireText(message, "message"),
            requireText(status, "status"), null, null);
}
```

- [ ] **步骤 4：替换两个处理器的重复鉴权代码**

构造器改为注入 `CurrentUserProvider`。解析请求后只执行：

```java
String userId = currentUserProvider.requireUserId(request.token());
```

删除 `BEARER_PREFIX`、`requireUserId`、`normalizeToken` 和 `SaTokenFacade` 依赖。异常顺序必须为：

```java
} catch (UnauthenticatedUserException ex) {
    send(session, StreamMessage.error("UNAUTHORIZED", ex.getMessage()));
} catch (AuthenticationServiceUnavailableException ex) {
    send(session, StreamMessage.error("SERVICE_UNAVAILABLE", ex.getMessage()));
} catch (IllegalArgumentException | InterviewServiceException ex) {
    send(session, StreamMessage.error(ex.getMessage()));
}
```

聊天处理器没有 `InterviewServiceException`，保留各自业务异常集合。

- [ ] **步骤 5：运行 WebSocket 与工具事件回归**

运行：`.\mvnw.cmd -Dtest=ChatWebSocketHandlerTest,InterviewWebSocketHandlerTest,ChatWebSocketHandlerToolCallTest,InterviewWebSocketHandlerToolCallTest,StreamMessageToolCallTest test`

预期：流式文本、工具开始/结束事件和新增鉴权错误全部通过。

- [ ] **步骤 6：提交**

这些文件已有 Function Calling 改动，提交前必须按“执行约束”核对暂存区；无法安全分离时跳过本步骤的提交。

```powershell
git add -- src/main/java/com/example/demoscope/controller/stream/StreamMessage.java src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerTest.java src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java src/test/java/com/example/demoscope/controller/chat/ChatWebSocketHandlerToolCallTest.java src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerToolCallTest.java
git diff --cached --check
git commit -m "feat: 统一 WebSocket 鉴权策略"
```

### 任务 6：实现 Redis Sorted Set 短期记忆

**文件：**

- 新建：`src/main/java/com/example/demoscope/config/memory/ShortTermMemoryProperties.java`
- 新建：`src/main/java/com/example/demoscope/constant/memory/MemoryConstants.java`
- 新建：`src/main/java/com/example/demoscope/common/memory/ShortTermMemoryKeyFactory.java`
- 新建：`src/main/java/com/example/demoscope/common/memory/RedisMemoryScripts.java`
- 新建：`src/main/java/com/example/demoscope/common/memory/RedisShortTermMemoryStore.java`
- 修改：`src/main/java/com/example/demoscope/domain/memory/MemoryTurn.java`
- 修改：`src/main/java/com/example/demoscope/domain/memory/ShortTermMemoryStore.java`
- 修改：`src/main/resources/application.properties`
- 删除：`src/main/java/com/example/demoscope/common/memory/InMemoryShortTermMemoryStore.java`
- 新建：`src/test/java/com/example/demoscope/common/memory/RedisShortTermMemoryStoreTest.java`
- 新建：`src/test/java/com/example/demoscope/common/memory/RedisShortTermMemoryStoreIntegrationTest.java`
- 删除：`src/test/java/com/example/demoscope/common/memory/InMemoryShortTermMemoryStoreTest.java`

- [ ] **步骤 1：先写键、边界、排序和损坏数据失败测试**

单元测试至少包含：同用户会话键稳定、用户/会话组合不碰撞；恰好 7 天记录保留、更早记录删除；只返回最新 `maxTurns`；相同毫秒按 `requestId` 稳定排序；损坏 JSON 跳过；写入参数包含原始用户消息、完整助手消息和入口时间。

关键测试方法使用以下代码，不以字符串拼接模拟存储逻辑：

```java
@Test
void keyUsesDelimitedIdentityHash() {
    assertEquals(
            ShortTermMemoryKeyFactory.create("user-a", "conversation-a"),
            ShortTermMemoryKeyFactory.create("user-a", "conversation-a"));
    assertNotEquals(
            ShortTermMemoryKeyFactory.create("ab", "c"),
            ShortTermMemoryKeyFactory.create("a", "bc"));
    assertFalse(ShortTermMemoryKeyFactory.create("user-a", "conversation-a")
            .contains("user-a"));
}

@Test
void recentSkipsMalformedJsonAndSortsEqualScoresByRequestId() throws Exception {
    RScript script = mock(RScript.class);
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    Instant now = Instant.parse("2026-07-21T02:00:00Z");
    MemoryTurn second = new MemoryTurn("request-b", "q2", "a2", now);
    MemoryTurn first = new MemoryTurn("request-a", "q1", "a1", now);
    doReturn(List.of(
            mapper.writeValueAsString(second),
            "{broken-json",
            mapper.writeValueAsString(first)))
            .when(script).eval(
                    eq(RScript.Mode.READ_WRITE),
                    eq(RedisMemoryScripts.RECENT),
                    eq(RScript.ReturnType.MULTI),
                    anyList(), any(), any(), any(), any());
    RedisShortTermMemoryStore store = new RedisShortTermMemoryStore(
            script, mapper, Duration.ofDays(7));

    assertEquals(
            List.of(first, second),
            store.recent("user-a", "conversation-a", now, 10));
}

@Test
void appendPassesOriginalPayloadRequestTimeCutoffAndTtlToLua() {
    RScript script = mock(RScript.class);
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    RedisShortTermMemoryStore store = new RedisShortTermMemoryStore(
            script, mapper, Duration.ofDays(7));
    Instant now = Instant.parse("2026-07-21T02:00:00Z");

    store.append("user-a", "conversation-a", new MemoryTurn(
            "request-1", "原始问题", "完整回答", now));

    verify(script).eval(
            eq(RScript.Mode.READ_WRITE),
            eq(RedisMemoryScripts.APPEND),
            eq(RScript.ReturnType.INTEGER),
            anyList(),
            eq(now.toEpochMilli()),
            contains("\"userMessage\":\"原始问题\""),
            eq(now.minus(Duration.ofDays(7)).toEpochMilli()),
            eq(Duration.ofDays(7).toMillis()));
}
```

接口测试使用以下签名：

```java
public interface ShortTermMemoryStore {
    void append(String userId, String conversationId, MemoryTurn turn);
    List<MemoryTurn> recent(
            String userId,
            String conversationId,
            Instant requestAt,
            int maxTurns);
}
```

`MemoryTurn` 的生产构造参数固定为：

```java
new MemoryTurn("request-1", "原始问题", "完整回答", requestAt)
```

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=RedisShortTermMemoryStoreTest test`

预期：Redis 记忆类型和新接口不存在。

- [ ] **步骤 3：实现配置、键和数据结构**

`ShortTermMemoryProperties` 使用以下完整结构：

```java
@ConfigurationProperties("agentscope.memory.short-term")
public class ShortTermMemoryProperties {
    private int maxTurns = 10;
    private Duration ttl = Duration.ofDays(7);

    public int getMaxTurns() {
        return maxTurns;
    }

    public void setMaxTurns(int maxTurns) {
        if (maxTurns <= 0) throw new IllegalArgumentException("max-turns must be positive");
        this.maxTurns = maxTurns;
    }

    public Duration getTtl() {
        return ttl;
    }

    public void setTtl(Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        this.ttl = ttl;
    }
}
```

`MemoryConstants`：

```java
public static final String SHORT_TERM_KEY_PREFIX = "agentscope:memory:short:v1:";
```

`ShortTermMemoryKeyFactory.create` 使用完整方法：

```java
static String create(String userId, String conversationId) {
    if (userId == null || userId.isBlank()) throw new IllegalArgumentException("userId must not be blank");
    if (conversationId == null || conversationId.isBlank()) {
        throw new IllegalArgumentException("conversationId must not be blank");
    }
    byte[] source = (userId + "\0" + conversationId).getBytes(StandardCharsets.UTF_8);
    try {
        String hash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(source));
        return MemoryConstants.SHORT_TERM_KEY_PREFIX + "{" + hash + "}";
    } catch (NoSuchAlgorithmException exception) {
        throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
}
```

`MemoryTurn` 改为四字段 record，并保留三字段兼容构造器供已有长期记忆测试使用：

```java
public record MemoryTurn(
        String requestId,
        String userMessage,
        String assistantMessage,
        Instant createdAt) {
    public MemoryTurn(String userMessage, String assistantMessage, Instant createdAt) {
        this(UUID.randomUUID().toString(), userMessage, assistantMessage, createdAt);
    }
}
```

- [ ] **步骤 4：实现原子 Lua 脚本**

写脚本：

```lua
redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[3])
redis.call('PEXPIRE', KEYS[1], ARGV[4])
return 1
```

读脚本：

```lua
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[1])
local values = redis.call(
    'ZREVRANGEBYSCORE', KEYS[1], ARGV[2], ARGV[1],
    'LIMIT', 0, ARGV[3])
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('PEXPIRE', KEYS[1], ARGV[4])
end
return values
```

其中 `ARGV[1]=cutoffEpochMilli`、读取脚本 `ARGV[2]=requestAtEpochMilli`，保证未来记录不进入当前上下文。

- [ ] **步骤 5：实现 Redis 适配器**

`RedisShortTermMemoryStore` 使用以下完整核心结构。公开构造器通过 `redissonClient.getScript(StringCodec.INSTANCE)` 获取脚本对象，包级构造器供单元测试注入 mock：

```java
public final class RedisShortTermMemoryStore implements ShortTermMemoryStore {
    private static final Logger log = LoggerFactory.getLogger(RedisShortTermMemoryStore.class);

    private final RScript script;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public RedisShortTermMemoryStore(
            RedissonClient redissonClient,
            ObjectMapper objectMapper,
            Duration ttl) {
        this(redissonClient.getScript(StringCodec.INSTANCE), objectMapper, ttl);
    }

    RedisShortTermMemoryStore(RScript script, ObjectMapper objectMapper, Duration ttl) {
        this.script = Objects.requireNonNull(script, "script");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        this.ttl = ttl;
    }

    @Override
    public void append(String userId, String conversationId, MemoryTurn turn) {
        Objects.requireNonNull(turn, "turn");
        String key = ShortTermMemoryKeyFactory.create(userId, conversationId);
        try {
            String json = objectMapper.writeValueAsString(turn);
            script.eval(
                    RScript.Mode.READ_WRITE,
                    RedisMemoryScripts.APPEND,
                    RScript.ReturnType.INTEGER,
                    List.of(key),
                    turn.createdAt().toEpochMilli(),
                    json,
                    turn.createdAt().minus(ttl).toEpochMilli(),
                    ttl.toMillis());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("short-term memory serialization failed", exception);
        }
    }

    @Override
    public List<MemoryTurn> recent(
            String userId,
            String conversationId,
            Instant requestAt,
            int maxTurns) {
        Objects.requireNonNull(requestAt, "requestAt");
        if (maxTurns <= 0) throw new IllegalArgumentException("maxTurns must be positive");
        String key = ShortTermMemoryKeyFactory.create(userId, conversationId);
        List<Object> values = script.eval(
                RScript.Mode.READ_WRITE,
                RedisMemoryScripts.RECENT,
                RScript.ReturnType.MULTI,
                List.of(key),
                requestAt.minus(ttl).toEpochMilli(),
                requestAt.toEpochMilli(),
                maxTurns,
                ttl.toMillis());
        List<MemoryTurn> turns = new ArrayList<>();
        for (Object value : values) {
            try {
                turns.add(objectMapper.readValue(String.valueOf(value), MemoryTurn.class));
            } catch (JsonProcessingException exception) {
                log.warn("跳过损坏的短期记忆，key={}，异常={}",
                        key, exception.getClass().getSimpleName());
            }
        }
        return turns.stream()
                .sorted(Comparator.comparing(MemoryTurn::createdAt)
                        .thenComparing(MemoryTurn::requestId))
                .toList();
    }
}
```

日志只允许包含哈希键和异常类型，不记录 `userMessage`、`assistantMessage`、令牌或 Redis 密码。

- [ ] **步骤 6：增加可选真实 Redis 集成测试**

`RedisShortTermMemoryStoreIntegrationTest` 使用以下完整测试主体：

```java
@EnabledIfEnvironmentVariable(named = "REDIS_INTEGRATION", matches = "true")
class RedisShortTermMemoryStoreIntegrationTest {
    private RedissonClient redisson;
    private RedisShortTermMemoryStore store;
    private String userId;
    private String conversationId;

    @BeforeEach
    void setUp() {
        Config config = new Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:6379");
        redisson = Redisson.create(config);
        store = new RedisShortTermMemoryStore(
                redisson,
                new ObjectMapper().registerModule(new JavaTimeModule()),
                Duration.ofDays(7));
        userId = "integration-user-" + UUID.randomUUID();
        conversationId = "integration-conversation-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        redisson.getKeys().delete(ShortTermMemoryKeyFactory.create(userId, conversationId));
        redisson.shutdown();
    }

    @Test
    void keepsSevenDayBoundaryRefreshesTtlAndPreservesConcurrentTurns() throws Exception {
        Instant requestAt = Instant.parse("2026-07-21T02:00:00Z");
        store.append(userId, conversationId, new MemoryTurn(
                "expired", "old", "old-answer",
                requestAt.minus(Duration.ofDays(7)).minusMillis(1)));
        store.append(userId, conversationId, new MemoryTurn(
                "boundary", "boundary", "boundary-answer",
                requestAt.minus(Duration.ofDays(7))));

        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> writes = IntStream.range(0, 20)
                    .mapToObj(index -> (Callable<Void>) () -> {
                        store.append(userId, conversationId, new MemoryTurn(
                                "request-" + index,
                                "question-" + index,
                                "answer-" + index,
                                requestAt));
                        return null;
                    })
                    .toList();
            for (Future<Void> future : executor.invokeAll(writes)) future.get();
        } finally {
            executor.shutdownNow();
        }

        List<MemoryTurn> turns = store.recent(userId, conversationId, requestAt, 100);
        assertFalse(turns.stream().anyMatch(turn -> turn.requestId().equals("expired")));
        assertTrue(turns.stream().anyMatch(turn -> turn.requestId().equals("boundary")));
        assertEquals(20, turns.stream()
                .filter(turn -> turn.requestId().startsWith("request-"))
                .count());
        assertEquals(5, store.recent(userId, conversationId, requestAt, 5).size());

        long ttl = redisson.getScoredSortedSet(
                ShortTermMemoryKeyFactory.create(userId, conversationId),
                StringCodec.INSTANCE).remainTimeToLive();
        assertTrue(ttl > 0 && ttl <= Duration.ofDays(7).toMillis());
    }
}
```

默认单元测试不连接 Redis；本地 Redis 可用时运行：

```powershell
$env:REDIS_INTEGRATION='true'
.\mvnw.cmd -Dtest=RedisShortTermMemoryStoreIntegrationTest test
```

预期：真实 Redis 测试通过，并发写入数量与请求数量一致。

- [ ] **步骤 7：写入默认配置并运行单元测试**

```properties
agentscope.memory.short-term.max-turns=${AGENTSCOPE_MEMORY_SHORT_TERM_MAX_TURNS:10}
agentscope.memory.short-term.ttl=${AGENTSCOPE_MEMORY_SHORT_TERM_TTL:7d}
```

运行：`.\mvnw.cmd -Dtest=RedisShortTermMemoryStoreTest,ApplicationPropertiesTest test`

预期：单元测试通过；集成测试默认跳过。

- [ ] **步骤 8：提交**

```powershell
git add -- src/main/java/com/example/demoscope/config/memory/ShortTermMemoryProperties.java src/main/java/com/example/demoscope/constant/memory/MemoryConstants.java src/main/java/com/example/demoscope/common/memory src/main/java/com/example/demoscope/domain/memory/MemoryTurn.java src/main/java/com/example/demoscope/domain/memory/ShortTermMemoryStore.java src/main/resources/application.properties src/test/java/com/example/demoscope/common/memory
git commit -m "feat: 使用 Redis 保存七天短期记忆"
```

### 任务 7：接入聊天记忆与请求时间

**文件：**

- 修改：`src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java`
- 修改：`src/main/java/com/example/demoscope/service/memory/MemoryOrchestrator.java`
- 修改：`src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java`
- 修改：`src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java`
- 修改：`src/main/java/com/example/demoscope/controller/chat/AgentChatController.java`
- 修改：`src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java`
- 修改：`src/test/java/com/example/demoscope/service/memory/MemoryOrchestratorTest.java`
- 修改：`src/test/java/com/example/demoscope/service/chat/OpenAiAgentChatServiceMemoryTest.java`
- 修改：`src/test/java/com/example/demoscope/service/chat/StreamingAgentChatServiceTest.java`
- 修改：`src/test/java/com/example/demoscope/config/memory/AgentMemoryConfigTokenUsageTest.java`

- [ ] **步骤 1：先写同一请求时间贯穿读写的失败测试**

在固定 `RequestMetadata("request-42", REQUEST_AT)` 上下文中调用聊天 service，捕获 `ShortTermMemoryStore.recent` 和 `append` 参数，断言：

```java
assertEquals(REQUEST_AT, store.lastRequestAt);
assertEquals(10, store.lastMaxTurns);
assertEquals("request-42", store.appended.requestId());
assertEquals(REQUEST_AT, store.appended.createdAt());
assertEquals("question", store.appended.userMessage());
assertEquals("answer", store.appended.assistantMessage());
```

流式测试继续断言只在完整答案生成后调用一次 `append`，分片不单独写入。

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=MemoryOrchestratorTest,OpenAiAgentChatServiceMemoryTest,StreamingAgentChatServiceTest,AgentMemoryConfigTokenUsageTest test`

预期：新 `recent` 签名、requestId 或 Redis Bean 依赖导致失败。

- [ ] **步骤 3：切换默认 Store 并传入读取上限**

`AgentMemoryConfig` 增加 `@EnableConfigurationProperties(ShortTermMemoryProperties.class)`；删除与鉴权无关的 `BearerTokenExtractor` Bean；替换 Store Bean：

```java
@Bean
ShortTermMemoryStore shortTermMemoryStore(
        RedissonClient redissonClient,
        ObjectMapper objectMapper,
        ShortTermMemoryProperties properties) {
    return new RedisShortTermMemoryStore(
            redissonClient, objectMapper, properties.getTtl());
}
```

`MemoryOrchestrator` 构造器增加 `int maxTurns`。`prepare` 使用：

```java
RequestMetadata request = RequestMetadataContextHolder.currentOrCreate(clock);
shortTermMemoryStore.recent(userId, conversationId, request.requestAt(), maxTurns);
```

`recordTurn` 使用同一上下文：

```java
RequestMetadata request = RequestMetadataContextHolder.currentOrCreate(clock);
MemoryTurn turn = new MemoryTurn(
        request.requestId(), userMessage, assistantMessage, request.requestAt());
```

- [ ] **步骤 4：在聊天入口建立上下文**

HTTP 控制器和 WebSocket 处理器注入共享 `Clock`，收到请求后立即创建 `RequestMetadata`。HTTP 公共方法包装包含校验、鉴权和 service 调用的私有方法：

```java
public ChatResponse chat(HttpServletRequest servletRequest, @RequestBody ChatRequest request) {
    RequestMetadata metadata = RequestMetadata.create(clock);
    return RequestMetadataContextHolder.callWithContext(
            metadata,
            () -> chatWithinContext(servletRequest, request));
}

private ChatResponse chatWithinContext(
        HttpServletRequest servletRequest,
        ChatRequest request) {
    validate(request);
    String userId = currentUserProvider.requireUserId(servletRequest);
    return new ChatResponse(agentChatService.chat(
            userId, request.conversationId(), request.message()));
}
```

WebSocket 的 `handleTextMessage` 使用 `runWithContext` 包装私有处理方法；私有方法把 `IOException` 转为 `UncheckedIOException`，外层再还原为声明的 `IOException`：

```java
@Override
public void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
    try {
        RequestMetadataContextHolder.runWithContext(
                RequestMetadata.create(clock),
                () -> handleWithinContext(session, message));
    } catch (UncheckedIOException exception) {
        throw exception.getCause();
    }
}
```

两个聊天 service 构造器增加 `Clock`。非控制器直接调用 service 时，`chat` 最外层使用：

```java
return RequestMetadataContextHolder.callWithCurrentOrNew(clock, () ->
        TokenUsageContextHolder.callWithContext(tokenContext, operation));
```

这样控制器时间优先，测试或内部直接调用仍只创建一个覆盖 prepare/record 的请求上下文。

- [ ] **步骤 5：修复配置测试的 Redis 依赖并运行回归**

`AgentMemoryConfig` 创建 `MemoryOrchestrator` 时传入 `properties.getMaxTurns()`。`AgentMemoryConfigTokenUsageTest` 的 `ApplicationContextRunner` 增加以下配置：

```java
@Configuration(proxyBeanMethods = false)
static class RedisConfig {
    @Bean
    RedissonClient redissonClient() {
        RedissonClient client = mock(RedissonClient.class);
        when(client.getScript(StringCodec.INSTANCE)).thenReturn(mock(RScript.class));
        return client;
    }
}
```

两个 runner 都加入 `RedisConfig.class`。运行：

`.\mvnw.cmd -Dtest=MemoryOrchestratorTest,OpenAiAgentChatServiceMemoryTest,OpenAiAgentChatServiceToolCallingTest,StreamingAgentChatServiceTest,StreamingAgentChatServiceToolCallingTest,AgentChatControllerTest,ChatWebSocketHandlerTest,AgentMemoryConfigTokenUsageTest test`

预期：聊天非流式、流式、工具调用、记忆降级和配置测试全部通过。

- [ ] **步骤 6：提交**

这些文件部分已有 Function Calling 改动，提交前按执行约束核对；无法分离时不提交重叠文件。

```powershell
git add -- src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java src/main/java/com/example/demoscope/service/memory/MemoryOrchestrator.java src/main/java/com/example/demoscope/service/chat/OpenAiAgentChatService.java src/main/java/com/example/demoscope/service/chat/StreamingAgentChatService.java src/main/java/com/example/demoscope/controller/chat/AgentChatController.java src/main/java/com/example/demoscope/controller/chat/ChatWebSocketHandler.java src/test/java/com/example/demoscope/service/memory/MemoryOrchestratorTest.java src/test/java/com/example/demoscope/service/chat src/test/java/com/example/demoscope/config/memory/AgentMemoryConfigTokenUsageTest.java
git diff --cached --check
git commit -m "feat: 聊天接入请求时间短期记忆"
```

### 任务 8：接入面试记忆并完成闭环验证

**文件：**

- 修改：`src/main/java/com/example/demoscope/controller/interview/InterviewController.java`
- 修改：`src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java`
- 修改：`src/main/java/com/example/demoscope/biz/memory/InterviewMemoryContextProvider.java`
- 修改：`src/main/java/com/example/demoscope/biz/memory/DefaultInterviewMemoryWriter.java`
- 修改：`src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`
- 修改：`src/test/java/com/example/demoscope/biz/memory/InterviewMemorySupportTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewControllerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/InterviewWebSocketHandlerTest.java`
- 修改：`src/test/java/com/example/demoscope/controller/interview/AgenticAuthenticatedInterviewFlowTest.java`

- [ ] **步骤 1：先写面试请求时间和匿名身份失败测试**

在入口设置固定元数据后执行面试生成/回答，断言短期记忆读取收到相同 `requestAt`，写入的每条 `MemoryTurn` 使用相同 `requestId` 和 `createdAt`。另增加无令牌匿名 HTTP 与 WebSocket 测试，断言 repository/service 使用固定匿名 `userId`。

- [ ] **步骤 2：运行测试确认失败**

运行：`.\mvnw.cmd -Dtest=InterviewMemorySupportTest,InterviewControllerTest,InterviewWebSocketHandlerTest,AgenticAuthenticatedInterviewFlowTest test`

预期：面试记忆仍调用旧 `recent` 签名，入口未建立请求上下文。

- [ ] **步骤 3：接入面试记忆读写**

`InterviewMemoryContextProvider` 构造器增加 `Clock` 和 `maxTurns`，读取时执行：

```java
RequestMetadata request = RequestMetadataContextHolder.currentOrCreate(clock);
return shortTermMemoryStore.recent(
        snapshot.session().userId(),
        interviewConversationId(snapshot),
        request.requestAt(),
        maxTurns);
```

`DefaultInterviewMemoryWriter` 写入时执行：

```java
RequestMetadata request = RequestMetadataContextHolder.currentOrCreate(clock);
shortTermMemoryStore.append(
        userId,
        conversationId,
        new MemoryTurn(
                request.requestId(),
                "interview-memory",
                write,
                request.requestAt()));
```

`InterviewConfig` 从 `ShortTermMemoryProperties` 读取 `maxTurns` 并传给 Provider。

- [ ] **步骤 4：在面试 HTTP 与 WebSocket 入口建立上下文**

两个入口注入 `Clock`。每个 HTTP 方法在校验前创建一次 `RequestMetadata`，所有 service 调用放入 `RequestMetadataContextHolder.callWithContext`；每条 WebSocket 消息同样只创建一次，并覆盖鉴权后的完整 action 调用、流式文本和最终记忆写入。

不得在 `InterviewQuestionGenerator`、`InterviewAnswerEvaluator`、`ScoreReviewBiz` 接口上新增时间参数；它们通过当前请求上下文间接共享入口时间，避免破坏评分复核闭环。

- [ ] **步骤 5：运行鉴权、记忆、工具和评分闭环回归**

运行：

```powershell
.\mvnw.cmd -Dtest=InterviewMemorySupportTest,InterviewControllerTest,InterviewWebSocketHandlerTest,InterviewWebSocketHandlerToolCallTest,AuthenticatedInterviewFlowTest,AgenticAuthenticatedInterviewFlowTest,ScoreReviewBizTest test
```

预期：面试 HTTP/WebSocket 双模式、记忆、工具调用、评分复核 loop 全部通过。

- [ ] **步骤 6：执行静态闭环检查**

```powershell
rg -n "AuthenticatedUserContext|RuoyiSaTokenUserContext|InMemoryShortTermMemoryStore|private String requireUserId|BEARER_PREFIX" src/main src/test
```

预期：没有旧身份类型、旧内存 Store 或 WebSocket 私有鉴权逻辑；`BEARER_PREFIX` 只允许出现在 `AuthConstants`/`BearerTokenExtractor`。

```powershell
rg -n "agentscope.auth.enabled|anonymous-user-id|short-term.ttl|authEnabled" src/main src/test
```

预期：配置类、默认配置、运行时响应和测试均存在对应引用。

- [ ] **步骤 7：运行完整测试套件**

运行：`.\mvnw.cmd test`

预期：全部测试通过；没有连接本机 Redis，真实 Redis 集成测试显示 skipped。

- [ ] **步骤 8：按需运行真实 Redis 验证**

仅在测试 Redis 可用时运行：

```powershell
$env:REDIS_INTEGRATION='true'
.\mvnw.cmd -Dtest=RedisShortTermMemoryStoreIntegrationTest test
Remove-Item Env:REDIS_INTEGRATION
```

预期：7 天边界、TTL、并发和读取上限全部通过，测试键被清理。

- [ ] **步骤 9：提交最终接入**

```powershell
git add -- src/main/java/com/example/demoscope/controller/interview/InterviewController.java src/main/java/com/example/demoscope/controller/interview/InterviewWebSocketHandler.java src/main/java/com/example/demoscope/biz/memory/InterviewMemoryContextProvider.java src/main/java/com/example/demoscope/biz/memory/DefaultInterviewMemoryWriter.java src/main/java/com/example/demoscope/config/interview/InterviewConfig.java src/test/java/com/example/demoscope/biz/memory/InterviewMemorySupportTest.java src/test/java/com/example/demoscope/controller/interview
git diff --cached --check
git commit -m "feat: 面试接入七天短期记忆"
```

## 完成标准

- `agentscope.auth.enabled=true` 时，聊天和面试的 HTTP/WebSocket 都直接从 RuoYi 令牌读取 `userId`。
- `agentscope.auth.enabled=false` 时，不创建 Sa-Token Bean，四类入口都使用服务端固定匿名用户且忽略客户端身份字段。
- 无效令牌为 401/`UNAUTHORIZED`，鉴权 Redis 故障为 503/`SERVICE_UNAVAILABLE`。
- 全应用只有一个公共 `RedissonClient`，启动时执行限时 PING。
- Redis Sorted Set 按入口 `requestAt` 精确保留 `[requestAt-7d, requestAt]`，物理 TTL 每次读写刷新为 7 天。
- 模型最多读取最新 `maxTurns` 轮，流式分片只在完整响应后写入一轮。
- Redis 记忆运行时异常降级为空记忆，不中断聊天或面试；日志不包含令牌或消息正文。
- Function Calling、数据库查询、RAG、令牌记录、WebSocket 流式输出和 `ScoreReviewBiz` loop 回归测试全部通过。
