# 本地用户管理服务实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `agent-scope` 内实现独立于 RuoYi 的注册、用户名或手机号登录、Redis 7 天滑动会话和全设备注销服务，并让 HTTP、WebSocket、聊天、面试和记忆统一使用本地 `userId`。

**Architecture:** 保持项目既有 `controller -> service -> biz -> common/domain` 分层。PostgreSQL 保存用户主数据，Redis 保存不可预测且可立即撤销的不透明会话 Token；`CurrentUserProvider` 继续作为 HTTP 和 WebSocket 的统一身份入口，本地认证开启时使用 `LocalCurrentUserProvider`，关闭时使用匿名实现。

**Tech Stack:** Java 17、Spring Boot 4、Spring MVC、Spring JDBC、Spring Security Crypto、Redisson、PostgreSQL、JUnit 5、Mockito、MockMvc

---

## 文件结构

新增的核心文件：

```text
src/main/java/com/example/demoscope/
  biz/auth/LocalCurrentUserProvider.java
  biz/user/LoginFailureLimiter.java
  biz/user/UserInputNormalizer.java
  biz/user/UserLoginBiz.java
  biz/user/UserLogoutBiz.java
  biz/user/UserRegistrationBiz.java
  common/user/JdbcUserAccountRepository.java
  common/user/RedisLoginFailureStore.java
  common/user/RedisUserSessionScripts.java
  common/user/RedissonUserSessionStore.java
  common/user/SecureSessionTokenService.java
  common/user/Slf4jUserSecurityEventRecorder.java
  common/user/SpringPasswordHasher.java
  config/database/AgentDatabaseConfig.java
  config/database/AgentDatabaseProperties.java
  config/request/RequestMetadataFilter.java
  config/user/UserManagementConfig.java
  config/user/UserManagementProperties.java
  constant/user/UserAuthErrorCode.java
  controller/user/UserAuthController.java
  controller/user/UserAuthExceptionHandler.java
  controller/user/UserAuthResponseMapper.java
  domain/user/LoginFailureStore.java
  domain/user/LoginResult.java
  domain/user/PasswordHasher.java
  domain/user/SessionToken.java
  domain/user/SessionTokenService.java
  domain/user/UserSecurityEventRecorder.java
  domain/user/UserAccount.java
  domain/user/UserAccountRepository.java
  domain/user/UserAuthException.java
  domain/user/UserSessionStore.java
  domain/user/UserStatus.java
  service/user/UserAuthService.java
src/main/resources/user-schema.sql
```

删除的 RuoYi 专用文件：

```text
src/main/java/com/example/demoscope/biz/auth/RuoyiCurrentUserProvider.java
src/main/java/com/example/demoscope/common/ruoyi/DefaultSaTokenFacade.java
src/main/java/com/example/demoscope/common/ruoyi/RedissonSaTokenDao.java
src/main/java/com/example/demoscope/common/ruoyi/SaTokenFacade.java
src/main/java/com/example/demoscope/config/auth/RuoyiAuthConfig.java
src/test/java/com/example/demoscope/common/ruoyi/DefaultSaTokenFacadeTest.java
src/test/java/com/example/demoscope/common/ruoyi/RedissonSaTokenDaoTest.java
src/test/java/com/example/demoscope/config/auth/RuoyiAuthConfigTest.java
```

## Task 1：建立共享 PostgreSQL 配置

**Files:**
- Modify: `pom.xml`
- Create: `src/main/java/com/example/demoscope/config/database/AgentDatabaseProperties.java`
- Create: `src/main/java/com/example/demoscope/config/database/AgentDatabaseConfig.java`
- Create: `src/test/java/com/example/demoscope/config/database/AgentDatabaseConfigTest.java`
- Modify: `src/main/java/com/example/demoscope/config/interview/InterviewDatabaseConfig.java`
- Modify: `src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java`
- Modify: `src/test/java/com/example/demoscope/config/interview/InterviewDatabaseConfigTest.java`
- Modify: `src/main/resources/application.properties`
- Modify: `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`

- [ ] **Step 1：编写共享数据源失败测试**

新增 `AgentDatabaseConfigTest`，使用 `ApplicationContextRunner` 验证：任一数据库功能开启时只有一个 `DataSource`、一个 `JdbcOperations` 和一个 `TransactionOperations`；URL 为空时上下文启动失败。

```java
private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(AgentDatabaseConfig.class)
        .withPropertyValues(
                "agentscope.user.enabled=true",
                "agentscope.database.url=jdbc:postgresql://localhost:5432/agentscope",
                "agentscope.database.username=postgres",
                "agentscope.database.password=");

@Test
void createsOneSharedJdbcStack() {
    runner.run(context -> {
        assertThat(context).hasSingleBean(DataSource.class);
        assertThat(context).hasSingleBean(JdbcOperations.class);
        assertThat(context).hasSingleBean(TransactionOperations.class);
    });
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=AgentDatabaseConfigTest test`

Expected: FAIL，提示 `AgentDatabaseConfig` 或 `AgentDatabaseProperties` 不存在。

- [ ] **Step 3：增加依赖和共享数据源实现**

在 `pom.xml` 增加：

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-validation</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-crypto</artifactId>
</dependency>
```

`AgentDatabaseProperties` 使用 `@ConfigurationProperties("agentscope.database")`，字段为 `url`、`username`、`password`；`url` 通过 `requireText` 校验。

`AgentDatabaseConfig` 使用以下条件和 Bean 契约：

```java
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentDatabaseProperties.class)
@ConditionalOnExpression(
        "${agentscope.user.enabled:true} || "
                + "${agentscope.interview.enabled:false} || "
                + "${agentscope.pgvector.enabled:false}")
public class AgentDatabaseConfig {

    @Bean("agentPostgresDataSource")
    DataSource agentPostgresDataSource(AgentDatabaseProperties properties) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setUrl(properties.getUrl());
        dataSource.setUsername(properties.getUsername());
        dataSource.setPassword(properties.getPassword());
        return dataSource;
    }

    @Bean
    @ConditionalOnMissingBean(JdbcOperations.class)
    JdbcOperations agentJdbcOperations(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    @ConditionalOnMissingBean(TransactionOperations.class)
    TransactionOperations agentTransactions(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }
}
```

从 `InterviewDatabaseConfig` 删除数据源、`JdbcTemplate` 和事务 Bean，只保留面试表初始化；从 `AgentMemoryConfig` 删除 `pgVectorJdbcOperations` 和私有 `dataSource` 方法，统一注入共享 `JdbcOperations`。

将数据库配置改为：

```properties
agentscope.database.url=${AGENTSCOPE_DATABASE_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}
agentscope.database.username=${AGENTSCOPE_DATABASE_USERNAME:postgres}
agentscope.database.password=${AGENTSCOPE_DATABASE_PASSWORD:}
```

删除旧的 `agentscope.pgvector.url/username/password`，保留 `agentscope.pgvector.enabled`。

- [ ] **Step 4：运行数据库配置回归测试**

Run: `./mvnw.cmd -Dtest=AgentDatabaseConfigTest,InterviewDatabaseConfigTest,ApplicationPropertiesTest,AgentMemoryConfigTokenUsageTest test`

Expected: PASS；测试上下文中不出现重复 `JdbcOperations` Bean。

- [ ] **Step 5：提交共享数据库配置**

```bash
git add pom.xml src/main/java/com/example/demoscope/config/database src/main/java/com/example/demoscope/config/interview/InterviewDatabaseConfig.java src/main/java/com/example/demoscope/config/memory/AgentMemoryConfig.java src/main/resources/application.properties src/test/java/com/example/demoscope/config/database src/test/java/com/example/demoscope/config/interview/InterviewDatabaseConfigTest.java src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java
git commit -m "refactor: share postgres configuration"
```

## Task 2：定义用户领域模型和输入规则

**Files:**
- Create: `src/main/java/com/example/demoscope/constant/user/UserAuthErrorCode.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserStatus.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserAccount.java`
- Create: `src/main/java/com/example/demoscope/domain/user/LoginResult.java`
- Create: `src/main/java/com/example/demoscope/domain/user/SessionToken.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserAuthException.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserAccountRepository.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserSessionStore.java`
- Create: `src/main/java/com/example/demoscope/domain/user/LoginFailureStore.java`
- Create: `src/main/java/com/example/demoscope/domain/user/PasswordHasher.java`
- Create: `src/main/java/com/example/demoscope/domain/user/SessionTokenService.java`
- Create: `src/main/java/com/example/demoscope/domain/user/UserSecurityEventRecorder.java`
- Create: `src/main/java/com/example/demoscope/biz/user/UserInputNormalizer.java`
- Create: `src/test/java/com/example/demoscope/biz/user/UserInputNormalizerTest.java`

- [ ] **Step 1：编写规范化和边界失败测试**

测试必须覆盖用户名小写和去空格、手机号格式、昵称去空格、密码字符数、BCrypt 72 UTF-8 字节上限，以及空字段。

```java
@Test
void normalizesUsernamePhoneAndNickname() {
    UserInputNormalizer normalizer = new UserInputNormalizer();
    assertEquals("zhangsan", normalizer.username(" ZhangSan "));
    assertEquals("13800138000", normalizer.phone(" 13800138000 "));
    assertEquals("张三", normalizer.nickname(" 张三 "));
}

@Test
void rejectsPasswordOverBcryptByteLimit() {
    UserAuthException exception = assertThrows(
            UserAuthException.class,
            () -> new UserInputNormalizer().password("密".repeat(25)));
    assertEquals(UserAuthErrorCode.USER_INVALID_REQUEST, exception.code());
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=UserInputNormalizerTest test`

Expected: FAIL，提示用户领域类型尚不存在。

- [ ] **Step 3：实现领域契约和规范化规则**

领域记录使用以下稳定签名：

```java
public record UserAccount(
        UUID id,
        String username,
        String phone,
        String passwordHash,
        String nickname,
        UserStatus status,
        Instant createdAt,
        Instant updatedAt) {
}

public record SessionToken(String rawToken, String digest) {
}

public record LoginResult(
        SessionToken token,
        Duration ttl,
        UserAccount user) {
}
```

领域端口使用以下签名：

```java
public interface UserAccountRepository {
    Optional<UserAccount> findByAccount(String normalizedAccount);
    boolean existsByUsername(String username);
    boolean existsByPhone(String phone);
    Optional<UserAccount> insert(UserAccount user);
}

public interface UserSessionStore {
    void create(String userId, String tokenDigest, Instant createdAt, Duration ttl);
    Optional<String> findUserIdAndRefresh(String tokenDigest, Duration ttl);
    void revokeAll(String userId);
}

public interface LoginFailureStore {
    int failures(String key);
    int increment(String key, Duration window);
    void clear(String key);
}

public interface PasswordHasher {
    String hash(String rawPassword);
    boolean matches(String rawPassword, String passwordHash);
}

public interface SessionTokenService {
    SessionToken generate();
    String digest(String rawToken);
}

public interface UserSecurityEventRecorder {
    void record(
            String action,
            String result,
            String userId,
            UserAuthErrorCode errorCode);
}
```

安全事件端口刻意不接收密码、密码散列、原始 Token、手机号或登录账号，阻止业务层误把敏感值传入日志。

`UserAuthException` 保存 `UserAuthErrorCode code`，错误码至少包含：`USER_INVALID_REQUEST`、`USER_USERNAME_CONFLICT`、`USER_PHONE_CONFLICT`、`AUTH_INVALID_CREDENTIALS`、`AUTH_INVALID_TOKEN`、`AUTH_LOGIN_RATE_LIMITED`、`USER_SERVICE_UNAVAILABLE`。

- [ ] **Step 4：运行用户领域测试**

Run: `./mvnw.cmd -Dtest=UserInputNormalizerTest test`

Expected: PASS。

- [ ] **Step 5：提交领域模型**

```bash
git add src/main/java/com/example/demoscope/constant/user src/main/java/com/example/demoscope/domain/user src/main/java/com/example/demoscope/biz/user/UserInputNormalizer.java src/test/java/com/example/demoscope/biz/user/UserInputNormalizerTest.java
git commit -m "feat: define local user domain"
```

## Task 3：实现 PostgreSQL 用户仓储

**Files:**
- Create: `src/main/resources/user-schema.sql`
- Create: `src/main/java/com/example/demoscope/common/user/JdbcUserAccountRepository.java`
- Create: `src/test/java/com/example/demoscope/common/user/JdbcUserAccountRepositoryTest.java`
- Create: `src/main/java/com/example/demoscope/config/user/UserManagementConfig.java`

- [ ] **Step 1：编写 SQL 和映射失败测试**

测试 `findByAccount` 同时按用户名和手机号查询，`insert` 使用 `on conflict do nothing returning`，并验证密码散列不出现在对外模型映射之外。

```java
@Test
void accountLookupMatchesUsernameOrPhone() {
    repository.findByAccount("13800138000");
    verify(jdbc).query(
            contains("where username = ? or phone = ?"),
            any(RowMapper.class),
            eq("13800138000"),
            eq("13800138000"));
}

@Test
void insertUsesDatabaseConflictAsFinalGuard() {
    repository.insert(user());
    verify(jdbc).query(
            contains("on conflict do nothing"),
            any(RowMapper.class),
            any(Object[].class));
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=JdbcUserAccountRepositoryTest test`

Expected: FAIL，提示 `JdbcUserAccountRepository` 不存在。

- [ ] **Step 3：实现表结构、仓储和初始化器**

`user-schema.sql` 使用显式约束名：

```sql
create table if not exists app_user (
    id uuid primary key,
    username varchar(64) not null,
    phone varchar(20) not null,
    password_hash varchar(255) not null,
    nickname varchar(64),
    status varchar(16) not null default 'ACTIVE'
        check (status in ('ACTIVE', 'DISABLED')),
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint app_user_username_uk unique (username),
    constraint app_user_phone_uk unique (phone)
);
```

`JdbcUserAccountRepository` 通过构造器接收 `JdbcOperations`，使用一个静态 `RowMapper<UserAccount>`。`insert` 在冲突时返回 `Optional.empty()`，由注册业务再次查询用户名和手机号确定稳定错误码。

除 `on conflict do nothing` 的预期冲突外，所有 `DataAccessException` 都包装为 `UserAuthException(USER_SERVICE_UNAVAILABLE, "user service unavailable", cause)`，不得把 SQL、连接串或参数写入对外错误消息。

在 `UserManagementConfig` 中增加仅当 `agentscope.user.enabled=true` 时启用的 `DataSourceInitializer`，其资源固定为 `classpath:user-schema.sql`。

- [ ] **Step 4：运行仓储测试**

Run: `./mvnw.cmd -Dtest=JdbcUserAccountRepositoryTest test`

Expected: PASS。

- [ ] **Step 5：提交 JDBC 用户仓储**

```bash
git add src/main/resources/user-schema.sql src/main/java/com/example/demoscope/common/user/JdbcUserAccountRepository.java src/main/java/com/example/demoscope/config/user/UserManagementConfig.java src/test/java/com/example/demoscope/common/user/JdbcUserAccountRepositoryTest.java
git commit -m "feat: persist local users in postgres"
```

## Task 4：实现密码散列和安全会话 Token

**Files:**
- Create: `src/main/java/com/example/demoscope/common/user/SpringPasswordHasher.java`
- Create: `src/main/java/com/example/demoscope/common/user/SecureSessionTokenService.java`
- Create: `src/test/java/com/example/demoscope/common/user/SpringPasswordHasherTest.java`
- Create: `src/test/java/com/example/demoscope/common/user/SecureSessionTokenServiceTest.java`

- [ ] **Step 1：编写安全适配器失败测试**

```java
@Test
void hashesAndMatchesWithoutRetainingRawPassword() {
    PasswordHasher hasher = new SpringPasswordHasher(
            PasswordEncoderFactories.createDelegatingPasswordEncoder());
    String hash = hasher.hash("correct horse battery staple");
    assertNotEquals("correct horse battery staple", hash);
    assertTrue(hash.startsWith("{bcrypt}"));
    assertTrue(hasher.matches("correct horse battery staple", hash));
}

@Test
void generatesUrlSafe256BitTokenAndStableDigest() {
    SecureSessionTokenService service = new SecureSessionTokenService();
    SessionToken first = service.generate();
    SessionToken second = service.generate();
    assertNotEquals(first.rawToken(), second.rawToken());
    assertFalse(first.rawToken().contains("="));
    assertEquals(first.digest(), service.digest(first.rawToken()));
    assertEquals(64, first.digest().length());
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=SpringPasswordHasherTest,SecureSessionTokenServiceTest test`

Expected: FAIL，提示两个实现类不存在。

- [ ] **Step 3：实现安全适配器**

`SpringPasswordHasher` 只委托 `PasswordEncoder.encode/matches`。`SecureSessionTokenService` 每次使用 `SecureRandom` 填充 32 字节数组，以 `Base64.getUrlEncoder().withoutPadding()` 生成原始 Token，以 SHA-256 和 `HexFormat` 生成小写 64 位摘要。

```java
public SessionToken generate() {
    byte[] bytes = new byte[32];
    secureRandom.nextBytes(bytes);
    String rawToken = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(bytes);
    return new SessionToken(rawToken, digest(rawToken));
}

public String digest(String rawToken) {
    byte[] hash = sha256.digest(rawToken.getBytes(StandardCharsets.UTF_8));
    return HexFormat.of().formatHex(hash);
}
```

每次 `digest` 创建新的 `MessageDigest`，不要把非线程安全实例存为共享字段。

- [ ] **Step 4：运行安全适配器测试**

Run: `./mvnw.cmd -Dtest=SpringPasswordHasherTest,SecureSessionTokenServiceTest test`

Expected: PASS。

- [ ] **Step 5：提交安全适配器**

```bash
git add src/main/java/com/example/demoscope/common/user/SpringPasswordHasher.java src/main/java/com/example/demoscope/common/user/SecureSessionTokenService.java src/test/java/com/example/demoscope/common/user/SpringPasswordHasherTest.java src/test/java/com/example/demoscope/common/user/SecureSessionTokenServiceTest.java
git commit -m "feat: secure user passwords and session tokens"
```

## Task 5：实现 Redis 会话、滑动续期和登录失败计数

**Files:**
- Create: `src/main/java/com/example/demoscope/common/user/RedisUserSessionScripts.java`
- Create: `src/main/java/com/example/demoscope/common/user/RedissonUserSessionStore.java`
- Create: `src/main/java/com/example/demoscope/common/user/RedisLoginFailureStore.java`
- Create: `src/main/java/com/example/demoscope/biz/user/LoginFailureLimiter.java`
- Create: `src/test/java/com/example/demoscope/common/user/RedissonUserSessionStoreTest.java`
- Create: `src/test/java/com/example/demoscope/common/user/RedisLoginFailureStoreTest.java`
- Create: `src/test/java/com/example/demoscope/biz/user/LoginFailureLimiterTest.java`
- Create: `src/test/java/com/example/demoscope/common/user/RedissonUserSessionStoreIntegrationTest.java`

- [ ] **Step 1：编写会话和限流失败测试**

单元测试验证 Lua 调用参数不含原始 Token、续期脚本只在会话存在时续期、注销删除用户全部摘要；集成测试使用现有 `REDIS_INTEGRATION=true` 开关验证真实 TTL 和全端注销。

```java
@Test
void missingSessionIsNotRecreatedByRefresh() {
    doReturn(null).when(script).eval(
            eq(RScript.Mode.READ_WRITE),
            eq(RedisUserSessionScripts.REFRESH),
            eq(RScript.ReturnType.VALUE),
            anyList(), any(), any());
    assertEquals(Optional.empty(), store.findUserIdAndRefresh("digest", TTL));
}

@Test
void sixthFailureInsideWindowIsRateLimited() {
    when(store.failures(anyString())).thenReturn(5);
    UserAuthException exception = assertThrows(
            UserAuthException.class,
            () -> limiter.check("zhangsan", "127.0.0.1"));
    assertEquals(UserAuthErrorCode.AUTH_LOGIN_RATE_LIMITED, exception.code());
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=RedissonUserSessionStoreTest,RedisLoginFailureStoreTest,LoginFailureLimiterTest test`

Expected: FAIL，提示 Redis 用户会话组件不存在。

- [ ] **Step 3：实现原子 Lua 脚本和 Redisson 适配器**

`RedisUserSessionScripts` 固定包含三个脚本：

```java
static final String CREATE = """
        redis.call('set', KEYS[1], ARGV[1], 'PX', ARGV[2])
        redis.call('sadd', KEYS[2], ARGV[3])
        redis.call('pexpire', KEYS[2], ARGV[2])
        return 1
        """;

static final String REFRESH = """
        local userId = redis.call('get', KEYS[1])
        if not userId then return nil end
        redis.call('pexpire', KEYS[1], ARGV[1])
        redis.call('pexpire', ARGV[2] .. userId, ARGV[1])
        return userId
        """;

static final String REVOKE_ALL = """
        local digests = redis.call('smembers', KEYS[1])
        for _, digest in ipairs(digests) do
            redis.call('del', ARGV[1] .. digest)
        end
        redis.call('del', KEYS[1])
        return #digests
        """;
```

键名固定为：

```text
<prefix>:session:<digest>
<prefix>:user-sessions:<userId>
<prefix>:user-lock:<userId>
<prefix>:login-failure:<sha256(account + NUL + ip)>
```

`create` 和 `revokeAll` 使用同一 `userId` 分布式锁，`tryLock(5, 10, TimeUnit.SECONDS)` 失败时抛出 `AuthenticationServiceUnavailableException`。`findUserIdAndRefresh` 直接使用原子 `REFRESH` 脚本，绝不通过先读后写重新创建已注销会话。

`RedisLoginFailureStore.increment` 使用 `RAtomicLong`；首次增加后设置窗口 TTL。`LoginFailureLimiter` 在登录前执行 `check`，失败时执行 `recordFailure`，成功时执行 `clear`。账号和 IP 组合键进入 Redis 前必须 SHA-256 摘要化。

- [ ] **Step 4：运行 Redis 单元与可选集成测试**

Run: `./mvnw.cmd -Dtest=RedissonUserSessionStoreTest,RedisLoginFailureStoreTest,LoginFailureLimiterTest test`

Expected: PASS。

Run when local Redis is available: `$env:REDIS_INTEGRATION='true'; ./mvnw.cmd -Dtest=RedissonUserSessionStoreIntegrationTest test`

Expected: PASS；两枚同用户 Token 在 `revokeAll` 后均无法刷新，其他用户 Token 仍有效。

- [ ] **Step 5：提交 Redis 会话实现**

```bash
git add src/main/java/com/example/demoscope/common/user/RedisUserSessionScripts.java src/main/java/com/example/demoscope/common/user/RedissonUserSessionStore.java src/main/java/com/example/demoscope/common/user/RedisLoginFailureStore.java src/main/java/com/example/demoscope/biz/user/LoginFailureLimiter.java src/test/java/com/example/demoscope/common/user/RedissonUserSessionStoreTest.java src/test/java/com/example/demoscope/common/user/RedisLoginFailureStoreTest.java src/test/java/com/example/demoscope/biz/user/LoginFailureLimiterTest.java src/test/java/com/example/demoscope/common/user/RedissonUserSessionStoreIntegrationTest.java
git commit -m "feat: store revocable user sessions in redis"
```

## Task 6：实现注册、登录、全设备注销业务

**Files:**
- Create: `src/main/java/com/example/demoscope/biz/user/UserRegistrationBiz.java`
- Create: `src/main/java/com/example/demoscope/biz/user/UserLoginBiz.java`
- Create: `src/main/java/com/example/demoscope/biz/user/UserLogoutBiz.java`
- Create: `src/main/java/com/example/demoscope/service/user/UserAuthService.java`
- Create: `src/main/java/com/example/demoscope/common/user/Slf4jUserSecurityEventRecorder.java`
- Create: `src/test/java/com/example/demoscope/biz/user/UserRegistrationBizTest.java`
- Create: `src/test/java/com/example/demoscope/biz/user/UserLoginBizTest.java`
- Create: `src/test/java/com/example/demoscope/biz/user/UserLogoutBizTest.java`
- Create: `src/test/java/com/example/demoscope/service/user/UserAuthServiceTest.java`
- Create: `src/test/java/com/example/demoscope/common/user/Slf4jUserSecurityEventRecorderTest.java`

- [ ] **Step 1：编写三类业务失败测试**

注册测试覆盖规范化、散列后写库、用户名和手机号冲突；登录测试覆盖两种账号、禁用状态、统一凭据错误、伪散列校验、会话创建和限流；注销测试覆盖按当前 Token 查出 `userId` 后全端删除。

```java
@Test
void loginCreatesSessionAfterPasswordMatches() {
    when(repository.findByAccount("zhangsan")).thenReturn(Optional.of(activeUser()));
    when(passwordHasher.matches("secret123", activeUser().passwordHash())).thenReturn(true);
    when(tokenService.generate()).thenReturn(new SessionToken("raw-token", "digest"));

    LoginResult result = biz.login("zhangsan", "secret123", "127.0.0.1");

    verify(sessionStore).create(
            activeUser().id().toString(), "digest", NOW, Duration.ofDays(7));
    assertEquals("raw-token", result.token().rawToken());
}

@Test
void logoutRevokesEverySessionForResolvedUser() {
    when(sessionStore.findUserIdAndRefresh("digest", TTL))
            .thenReturn(Optional.of("user-42"));
    biz.logout("raw-token");
    verify(sessionStore).revokeAll("user-42");
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=UserRegistrationBizTest,UserLoginBizTest,UserLogoutBizTest,UserAuthServiceTest,Slf4jUserSecurityEventRecorderTest test`

Expected: FAIL，提示业务类和服务类不存在。

- [ ] **Step 3：实现业务和服务编排**

业务签名固定为：

```java
public UserAccount register(
        String username, String phone, String password, String nickname);

public LoginResult login(
        String account, String password, String sourceIp);

public void logout(String rawToken);
```

`UserRegistrationBiz` 先查用户名和手机号，再散列密码并插入；`insert` 返回空时再次检查两个唯一字段，保证并发冲突映射稳定。新用户状态固定为 `ACTIVE`，ID 使用注入的 `Supplier<UUID>`，时间使用注入的 `Clock`。

`UserLoginBiz` 在查询用户前执行限流检查。找不到用户时仍调用一次 `passwordHasher.matches(rawPassword, dummyHash)`；找到用户但状态非 `ACTIVE` 或密码错误时统一记录失败并抛出 `AUTH_INVALID_CREDENTIALS`。成功后生成 Token、创建 7 天会话并清除失败计数。

`UserLogoutBiz` 先摘要原始 Token，通过 `findUserIdAndRefresh` 验证会话，再调用 `revokeAll`。不存在时抛出 `UnauthenticatedUserException("invalid authentication token")`。

`UserAuthService` 通过构造器组合三个 Biz；注册调用包在 `TransactionOperations.execute` 内，登录和注销直接委托，避免跨 PostgreSQL 与 Redis 的伪分布式事务。

`UserLoginBiz` 构造时接收一个由同一 `PasswordHasher` 预生成的固定伪散列。该值不对应任何真实账号，只用于用户不存在时执行等价的密码校验工作量。

三个 Biz 通过 `UserSecurityEventRecorder` 记录 `REGISTER`、`LOGIN`、`LOGOUT_ALL` 的动作、结果、`userId` 和错误码。`Slf4jUserSecurityEventRecorder` 从 `RequestMetadataContextHolder.current()` 获取请求 ID，并使用参数化日志；它的公开方法签名不允许传入账号、手机号、密码或 Token。

- [ ] **Step 4：运行业务测试**

Run: `./mvnw.cmd -Dtest=UserRegistrationBizTest,UserLoginBizTest,UserLogoutBizTest,UserAuthServiceTest,Slf4jUserSecurityEventRecorderTest test`

Expected: PASS。

- [ ] **Step 5：提交用户业务层**

```bash
git add src/main/java/com/example/demoscope/biz/user src/main/java/com/example/demoscope/service/user src/main/java/com/example/demoscope/common/user/Slf4jUserSecurityEventRecorder.java src/test/java/com/example/demoscope/biz/user src/test/java/com/example/demoscope/service/user src/test/java/com/example/demoscope/common/user/Slf4jUserSecurityEventRecorderTest.java
git commit -m "feat: add registration login and logout use cases"
```

## Task 7：提供 HTTP 接口、错误响应和请求 ID

**Files:**
- Create: `src/main/java/com/example/demoscope/config/request/RequestMetadataFilter.java`
- Create: `src/main/java/com/example/demoscope/controller/user/UserAuthController.java`
- Create: `src/main/java/com/example/demoscope/controller/user/UserAuthResponseMapper.java`
- Create: `src/main/java/com/example/demoscope/controller/user/UserAuthExceptionHandler.java`
- Create: `src/test/java/com/example/demoscope/config/request/RequestMetadataFilterTest.java`
- Create: `src/test/java/com/example/demoscope/controller/user/UserAuthControllerTest.java`
- Delete: `src/main/java/com/example/demoscope/controller/auth/AuthenticationExceptionHandler.java`
- Modify: tests importing `AuthenticationExceptionHandler`

- [ ] **Step 1：编写 MockMvc 失败测试**

覆盖 `201` 注册、`200` 用户名或手机号登录、`204` 全端注销、`400/401/409/429/503` JSON 错误、手机号脱敏、Token 仅在登录成功响应出现，以及 `X-Request-Id` 与错误体 `requestId` 一致。

```java
mockMvc.perform(post("/api/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("""
                {"account":"13800138000","password":"secret123"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.accessToken").value("raw-token"))
        .andExpect(jsonPath("$.user.phone").value("138****8000"));

mockMvc.perform(post("/api/auth/logout")
        .header("Authorization", "Bearer raw-token"))
        .andExpect(status().isNoContent());
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=RequestMetadataFilterTest,UserAuthControllerTest test`

Expected: FAIL，提示控制器、过滤器或异常处理器不存在。

- [ ] **Step 3：实现薄控制器和统一错误映射**

控制器端点：

```java
@RestController
@RequestMapping("/api/auth")
@ConditionalOnProperty(
        name = "agentscope.user.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class UserAuthController {

    @PostMapping("/register")
    ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request);

    @PostMapping("/login")
    LoginResponse login(
            HttpServletRequest servletRequest,
            @Valid @RequestBody LoginRequest request);

    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest servletRequest);
}
```

`RegisterRequest` 使用 `@NotBlank` 和 `@Size`；手机号、BCrypt 字节上限等领域规则仍由 Biz 最终校验。登录来源 IP 使用 `HttpServletRequest.getRemoteAddr()`，第一版不信任未配置代理链的 `X-Forwarded-For`。

注销方法通过 `BearerTokenExtractor.extract(servletRequest)` 取得已去掉 Bearer 前缀的 Token，再调用 `UserAuthService.logout`；控制器不得自行解析 Header 字符串。

`RequestMetadataFilter` 继承 `OncePerRequestFilter`，为每个 HTTP 请求创建 `RequestMetadata`，将 ID 写入请求属性和 `X-Request-Id` 响应头，并在 `RequestMetadataContextHolder.callWithContext` 内继续过滤器链。

`UserAuthExceptionHandler` 返回：

```java
public record ErrorResponse(
        String code,
        String message,
        String requestId) {
}
```

删除返回空响应的旧 `AuthenticationExceptionHandler`。`UnauthenticatedUserException` 映射 `AUTH_INVALID_TOKEN/401`，`AuthenticationServiceUnavailableException` 映射 `USER_SERVICE_UNAVAILABLE/503`，校验异常映射 `USER_INVALID_REQUEST/400`。

- [ ] **Step 4：运行控制器测试**

Run: `./mvnw.cmd -Dtest=RequestMetadataFilterTest,UserAuthControllerTest,AgentChatControllerTest,InterviewControllerTest test`

Expected: PASS；旧控制器认证测试已改用新异常处理器。

- [ ] **Step 5：提交 HTTP 接口**

```bash
git add src/main/java/com/example/demoscope/config/request src/main/java/com/example/demoscope/controller/user src/main/java/com/example/demoscope/controller/auth src/test/java/com/example/demoscope/config/request src/test/java/com/example/demoscope/controller/user src/test/java/com/example/demoscope/controller/chat src/test/java/com/example/demoscope/controller/interview
git commit -m "feat: expose local user auth endpoints"
```

## Task 8：迁移本地身份解析并删除 RuoYi/Sa-Token

**Files:**
- Create: `src/main/java/com/example/demoscope/biz/auth/LocalCurrentUserProvider.java`
- Modify: `src/main/java/com/example/demoscope/config/auth/AuthProperties.java`
- Modify: `src/main/java/com/example/demoscope/config/auth/AuthenticationConfig.java`
- Modify: `src/main/java/com/example/demoscope/constant/auth/AuthConstants.java`
- Modify: `src/main/java/com/example/demoscope/config/user/UserManagementConfig.java`
- Modify: `src/main/java/com/example/demoscope/config/redis/CommonRedisConfig.java`
- Modify: `src/main/java/com/example/demoscope/config/interview/InterviewConfig.java`
- Modify: `src/main/java/com/example/demoscope/biz/interview/DefaultInterviewUserProvider.java`
- Modify: `src/main/java/com/example/demoscope/service/runtime/AgentRuntimeConfigService.java`
- Modify: `src/main/resources/application.properties`
- Modify: `src/main/resources/static/index.html`
- Modify: `src/test/java/com/example/demoscope/biz/auth/CurrentUserProviderTest.java`
- Modify: `src/test/java/com/example/demoscope/config/auth/AuthenticationConfigTest.java`
- Modify: `src/test/java/com/example/demoscope/config/redis/CommonRedisConfigTest.java`
- Modify: `src/test/java/com/example/demoscope/biz/interview/DefaultInterviewUserProviderTest.java`
- Modify: `src/test/java/com/example/demoscope/controller/runtime/AgentRuntimeConfigControllerTest.java`
- Modify: `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`
- Rename: `src/test/java/com/example/demoscope/controller/chat/AgentChatRuoyiAuthTest.java` to `AgentChatLocalAuthTest.java`
- Delete: all RuoYi files listed in the file structure section
- Modify: `pom.xml`

- [ ] **Step 1：把旧认证测试改成预期本地行为并确认失败**

测试鉴权开启时创建 `LocalCurrentUserProvider`，关闭时创建匿名实现；本地 Provider 对 HTTP 和 WebSocket 原始 Token 使用同一摘要和会话查询；面试在鉴权开启时缺 Token 必须 `401`，关闭时继续保留匿名会话 ID 隔离。

```java
@Test
void localProviderRefreshesSessionAndReturnsUserId() {
    when(tokenService.digest("token-1")).thenReturn("digest-1");
    when(sessionStore.findUserIdAndRefresh("digest-1", Duration.ofDays(7)))
            .thenReturn(Optional.of("user-1"));
    assertEquals("user-1", provider.requireUserId("Bearer token-1"));
}

@Test
void authenticationEnabledInterviewDoesNotDowngradeMissingToken() {
    DefaultInterviewUserProvider provider = new DefaultInterviewUserProvider(
            rejectingDelegate(), "anonymous", "Authorization", true);
    assertThrows(
            UnauthenticatedUserException.class,
            () -> provider.requireUserId((String) null, "session-1"));
}
```

Run: `./mvnw.cmd -Dtest=CurrentUserProviderTest,AuthenticationConfigTest,DefaultInterviewUserProviderTest,AgentChatLocalAuthTest test`

Expected: FAIL，旧实现仍依赖 RuoYi 或会在面试缺 Token 时降级匿名。

- [ ] **Step 2：实现本地 Provider 和配置装配**

`LocalCurrentUserProvider` 使用以下核心逻辑：

```java
public String requireUserId(String rawToken) {
    String token = tokenExtractor.normalize(rawToken);
    try {
        String digest = tokenService.digest(token);
        return sessionStore.findUserIdAndRefresh(digest, sessionTtl)
                .orElseThrow(() -> new UnauthenticatedUserException(
                        "invalid authentication token"));
    } catch (UnauthenticatedUserException exception) {
        throw exception;
    } catch (RuntimeException exception) {
        throw new AuthenticationServiceUnavailableException(
                "authentication service unavailable", exception);
    }
}
```

`AuthProperties` 删除内部 `Ruoyi` 类型，改为 `tokenHeader`、`sessionTtl`、`redisKeyPrefix`、`loginMaxFailures` 和 `loginFailureWindow`。`AuthenticationConfig` 保留匿名 Bean；`UserManagementConfig` 在用户服务开启时始终创建注销接口所需的 `BearerTokenExtractor`，只在 `agentscope.auth.enabled=true` 时创建 `LocalCurrentUserProvider`。

运行配置替换为：

```properties
agentscope.user.enabled=${AGENTSCOPE_USER_ENABLED:true}
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:false}
agentscope.auth.anonymous-user-id=${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}
agentscope.auth.token-header=${AGENTSCOPE_AUTH_TOKEN_HEADER:Authorization}
agentscope.auth.session-ttl=${AGENTSCOPE_AUTH_SESSION_TTL:7d}
agentscope.auth.redis-key-prefix=${AGENTSCOPE_AUTH_REDIS_KEY_PREFIX:agentscope:auth}
agentscope.auth.login-max-failures=${AGENTSCOPE_AUTH_LOGIN_MAX_FAILURES:5}
agentscope.auth.login-failure-window=${AGENTSCOPE_AUTH_LOGIN_FAILURE_WINDOW:10m}
```

`DefaultInterviewUserProvider` 新增 `authEnabled` 参数：开启时无条件委托 `CurrentUserProvider`；关闭时才允许现有 `anonymousSessionId` 逻辑。这样无效 Token 和缺 Token 都不会在鉴权开启时降级匿名。

- [ ] **Step 3：删除 RuoYi 运行代码和更新兼容表面**

删除 `RuoyiAuthConfig`、`RuoyiCurrentUserProvider`、`common/ruoyi` 及对应测试，从 `pom.xml` 删除 `sa-token-core`。保留 Redisson，因为用户会话和短期记忆仍使用 Redis。

将 `CommonRedisConfig.ruoyiCodec()` 改名为 `redisCodec()`，测试名改为 `createsApplicationSingleServerConfig`。把 Redis 环境变量统一为 `AGENTSCOPE_REDIS_*`。

运行时配置响应把 `ruoyiAuth` 改为：

```java
public record AuthConfigResponse(
        String tokenHeaderName,
        long sessionTtlSeconds) {
}
```

JSON 字段名为 `auth`。同步修改 `static/index.html`：读取 `config.auth`，把“RuoYi Token”改为“登录 Token”，把存储键改为 `agentscope.authToken`，移除所有“由 RuoYi 登录”的说明；页面仍只作为 Token 调试页，不扩展注册登录表单。

- [ ] **Step 4：运行身份迁移回归测试**

Run: `./mvnw.cmd -Dtest=CurrentUserProviderTest,AuthenticationConfigTest,CommonRedisConfigTest,DefaultInterviewUserProviderTest,AgentChatLocalAuthTest,AgentRuntimeConfigControllerTest,ChatWebSocketHandlerTest,InterviewWebSocketHandlerTest test`

Expected: PASS；代码和测试中不再导入 `cn.dev33.satoken` 或 `com.example.demoscope.common.ruoyi`。

Run: `rg -n "RuoYi|ruoyi|SaToken|sa-token" pom.xml src/main src/test`

Expected: 无结果；历史设计文档不在本次扫描范围。

- [ ] **Step 5：提交认证迁移**

```bash
git add pom.xml src/main src/test
git commit -m "refactor: replace ruoyi authentication with local sessions"
```

## Task 9：完成装配、端到端回归和运行文档

**Files:**
- Create: `src/main/java/com/example/demoscope/config/user/UserManagementProperties.java`
- Complete: `src/main/java/com/example/demoscope/config/user/UserManagementConfig.java`
- Create: `src/test/java/com/example/demoscope/controller/user/UserAuthFlowTest.java`
- Create: `src/test/java/com/example/demoscope/controller/user/AuthenticatedUserIsolationTest.java`
- Modify: `src/test/java/com/example/demoscope/DemoScopeApplicationTests.java`
- Modify: `src/test/java/com/example/demoscope/testsupport/TestRedissonConfig.java`
- Create: `docs/user-management-api.md`

- [ ] **Step 1：编写装配和全链路失败测试**

`UserAuthFlowTest` 使用 MockMvc、内存假仓储和假会话存储验证注册、两种登录、两个设备 Token、全端注销。`AuthenticatedUserIsolationTest` 验证两个本地用户调用聊天或面试时传入不同 UUID `userId`。Spring 上下文测试显式关闭真实用户数据库，或用 `@MockitoBean` 替换用户端口，避免普通单元测试连接本机服务。

```java
@Test
void logoutInvalidatesBothDeviceTokens() throws Exception {
    String first = loginAndGetToken("zhangsan", "secret123");
    String second = loginAndGetToken("13800138000", "secret123");

    mockMvc.perform(post("/api/auth/logout")
            .header("Authorization", "Bearer " + first))
            .andExpect(status().isNoContent());

    assertUnauthorized(first);
    assertUnauthorized(second);
}
```

- [ ] **Step 2：运行测试确认失败**

Run: `./mvnw.cmd -Dtest=UserAuthFlowTest,AuthenticatedUserIsolationTest,DemoScopeApplicationTests test`

Expected: FAIL，提示剩余装配、测试替身或配置行为未闭环。

- [ ] **Step 3：完成配置装配和中文 API 文档**

`UserManagementProperties` 只负责用户服务开关：

```java
private boolean enabled = true;
```

该类使用 `@ConfigurationProperties("agentscope.user")`。会话 TTL、Redis 前缀和登录失败窗口继续由 Task 8 定义的 `AuthProperties` 统一持有，避免两个配置对象绑定同一语义。

`UserManagementConfig` 必须装配仓储、密码散列器、Token 服务、Redis 会话、失败计数、三个 Biz、`UserAuthService` 和用户表初始化器；每个外部端口使用 `@ConditionalOnMissingBean` 便于测试替换。配置校验拒绝非正 TTL、非正失败次数和空 Redis 前缀。

`docs/user-management-api.md` 用中文记录三个端点、请求响应、环境变量、PostgreSQL/Redis 启动要求、`401/409/429/503` 错误以及以下 IDEA 启动环境变量示例：

```text
AGENTSCOPE_USER_ENABLED=true
AGENTSCOPE_AUTH_ENABLED=true
AGENTSCOPE_DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/agentscope
AGENTSCOPE_DATABASE_USERNAME=postgres
AGENTSCOPE_DATABASE_PASSWORD=
AGENTSCOPE_REDIS_HOST=127.0.0.1
AGENTSCOPE_REDIS_PORT=6379
AGENTSCOPE_REDIS_DATABASE=0
```

- [ ] **Step 4：执行全量验证**

Run: `./mvnw.cmd test`

Expected: `BUILD SUCCESS`，所有单元和 MockMvc 测试通过；只有带 `REDIS_INTEGRATION=true` 的真实 Redis 测试默认跳过。

Run when PostgreSQL and Redis are available:

```powershell
$env:REDIS_INTEGRATION='true'
./mvnw.cmd -Dtest=RedissonUserSessionStoreIntegrationTest test
```

Expected: PASS。

Run: `git diff --check`

Expected: 无空白错误。

Run: `rg -n "passwordHash|rawToken|accessToken" src/main/java/com/example/demoscope`

Expected: 结果只出现在领域、安全适配器、登录成功响应和明确禁止敏感日志的代码路径；日志调用参数中不得出现这些值。

- [ ] **Step 5：提交闭环验证和文档**

```bash
git add src/main/java/com/example/demoscope/config/user src/test/java/com/example/demoscope/controller/user src/test/java/com/example/demoscope/DemoScopeApplicationTests.java src/test/java/com/example/demoscope/testsupport/TestRedissonConfig.java docs/user-management-api.md
git commit -m "test: close local user management flow"
```

## 实施完成检查

- [ ] `POST /api/auth/register` 返回 `201`，数据库只保存 `{bcrypt}` 散列。
- [ ] 用户名和手机号都能登录，错误凭据使用同一 `401` 文案。
- [ ] Token 原文不进入 Redis 键、Redis 值或日志。
- [ ] 每次成功鉴权把会话有效期续到 7 天。
- [ ] 注销一次后，同一用户全部设备 Token 立即失效。
- [ ] `agentscope.auth.enabled=false` 时业务接口使用匿名身份。
- [ ] `agentscope.auth.enabled=true` 时 HTTP 和 WebSocket 缺 Token 或无效 Token 都不会降级匿名。
- [ ] RuoYi、Sa-Token 和带 `RUOYI` 的运行配置已删除。
- [ ] 聊天、面试、短期记忆和长期记忆继续接收字符串形式的本地 UUID `userId`。
- [ ] 全量 Maven 测试通过，真实 Redis 集成测试在显式开启时通过。
