# Workspace Agent M1 配置与路径安全实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立只由 YAML 控制的 Workspace 白名单、统一文件系统边界和不可绕过的路径安全校验。

**Architecture:** 配置层绑定 `workspaceId -> root`，`WorkspaceResolver` 只返回启动时已经验证的描述对象。所有路径先经过 `WorkspacePathGuard`，再交给 `WorkspaceFileSystemGateway`；后续模块不直接使用 `Files`。

**Tech Stack:** Java 17、Spring Boot Configuration Properties、Java NIO、JUnit 5、`@TempDir`。

---

## 文件结构

**Create:**

- `src/main/resources/application-workspace.yml`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentProperties.java`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceFoundationConfig.java`
- `src/main/java/com/example/demoscope/constant/workspace/WorkspaceErrorCode.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceDescriptor.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceFileFingerprint.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceException.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceResolver.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspacePathGuard.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceFileSystemGateway.java`
- `src/test/java/com/example/demoscope/config/workspace/WorkspaceAgentPropertiesTest.java`
- `src/test/java/com/example/demoscope/common/workspace/WorkspaceResolverTest.java`
- `src/test/java/com/example/demoscope/common/workspace/WorkspacePathGuardTest.java`

**Modify:**

- `src/main/resources/application.properties`

### Task 1：绑定 YAML 配置

- [ ] **Step 1：编写失败测试**

在 `WorkspaceAgentPropertiesTest` 使用 `ApplicationContextRunner` 绑定：

```java
@Test
void bindsEnabledWorkspaceAndLimits() {
    contextRunner
            .withPropertyValues(
                    "demo-scope.workspace-agent.enabled=true",
                    "demo-scope.workspace-agent.plan-ttl=10m",
                    "demo-scope.workspace-agent.workspaces.demo.enabled=true",
                    "demo-scope.workspace-agent.workspaces.demo.root=C:/workspace",
                    "demo-scope.workspace-agent.limits.max-tool-rounds=30")
            .run(context -> {
                WorkspaceAgentProperties properties =
                        context.getBean(WorkspaceAgentProperties.class);
                assertThat(properties.isEnabled()).isTrue();
                assertThat(properties.getWorkspaces().get("demo").getRoot())
                        .isEqualTo(Path.of("C:/workspace"));
                assertThat(properties.getLimits().getMaxToolRounds()).isEqualTo(30);
            });
}
```

同时覆盖空 Workspace ID、非正数限制、空 Origin 和非正 TTL，预期上下文启动失败。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentPropertiesTest test
```

预期：FAIL，原因是配置类尚不存在。

- [ ] **Step 3：实现配置类和 YAML**

`WorkspaceAgentProperties` 使用以下公开结构：

```java
@ConfigurationProperties("demo-scope.workspace-agent")
public class WorkspaceAgentProperties {
    private boolean enabled;
    private Duration planTtl = Duration.ofMinutes(10);
    private Path transactionDir =
            Path.of(System.getProperty("java.io.tmpdir"), "demo-scope-workspace-agent");
    private List<String> allowedOrigins = List.of("http://localhost:5173");
    private Map<String, WorkspaceDefinition> workspaces = new LinkedHashMap<>();
    private Limits limits = new Limits();

    public static class WorkspaceDefinition {
        private boolean enabled;
        private Path root;
        // 标准 getter/setter；setRoot 拒绝 null。
    }

    public static class Limits {
        private int maxToolRounds = 30;
        private int searchPageSize = 100;
        private int readChunkBytes = 65_536;
        private int maxPlanOperations = 500;
        private Duration executionTimeout = Duration.ofMinutes(5);
        // setter 对所有数值执行正数校验。
    }
}
```

`application.properties` 增加：

```properties
spring.config.import=optional:classpath:application-workspace.yml
```

`application-workspace.yml` 提供关闭默认值和一个环境变量驱动的 `default` Workspace：

```yaml
demo-scope:
  workspace-agent:
    enabled: ${WORKSPACE_AGENT_ENABLED:false}
    plan-ttl: ${WORKSPACE_AGENT_PLAN_TTL:10m}
    transaction-dir: ${WORKSPACE_AGENT_TRANSACTION_DIR:${java.io.tmpdir}/demo-scope-workspace-agent}
    allowed-origins:
      - ${WORKSPACE_AGENT_ALLOWED_ORIGIN:http://localhost:5173}
    workspaces:
      default:
        enabled: ${WORKSPACE_AGENT_DEFAULT_ENABLED:false}
        root: ${WORKSPACE_AGENT_DEFAULT_ROOT:.}
    limits:
      max-tool-rounds: ${WORKSPACE_AGENT_MAX_TOOL_ROUNDS:30}
      search-page-size: ${WORKSPACE_AGENT_SEARCH_PAGE_SIZE:100}
      read-chunk-bytes: ${WORKSPACE_AGENT_READ_CHUNK_BYTES:65536}
      max-plan-operations: ${WORKSPACE_AGENT_MAX_PLAN_OPERATIONS:500}
      execution-timeout: ${WORKSPACE_AGENT_EXECUTION_TIMEOUT:5m}
```

- [ ] **Step 4：运行配置测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentPropertiesTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/resources/application.properties src/main/resources/application-workspace.yml src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentProperties.java src/test/java/com/example/demoscope/config/workspace/WorkspaceAgentPropertiesTest.java
git commit -m "feat: add workspace agent yaml configuration"
```

### Task 2：建立领域错误和 Workspace 解析

- [ ] **Step 1：编写失败测试**

`WorkspaceResolverTest` 覆盖：

```java
@Test
void resolvesOnlyConfiguredEnabledWorkspace() {
    WorkspaceDescriptor descriptor = resolver.resolve("demo");
    assertThat(descriptor.id()).isEqualTo("demo");
    assertThat(descriptor.root()).isEqualTo(root.toAbsolutePath().normalize());
    assertThat(descriptor.realRoot()).isEqualTo(root.toRealPath());
}

@Test
void rejectsUnknownOrDisabledWorkspace() {
    assertCode("missing", WorkspaceErrorCode.WORKSPACE_NOT_FOUND);
    assertCode("disabled", WorkspaceErrorCode.WORKSPACE_DISABLED);
}
```

增加测试：根目录不存在、根目录不是目录、事务目录与根目录不在同一 `FileStore` 时构造
Resolver 失败。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceResolverTest test
```

预期：FAIL，原因是领域类型和 Resolver 尚不存在。

- [ ] **Step 3：实现最小领域接口**

```java
public enum WorkspaceErrorCode {
    WORKSPACE_NOT_FOUND,
    WORKSPACE_DISABLED,
    WORKSPACE_ROOT_INVALID,
    TRANSACTION_FILE_STORE_MISMATCH,
    PATH_REJECTED,
    FILE_NOT_FOUND,
    FILE_CHANGED,
    BINARY_FILE_SKIPPED,
    CHARSET_UNDETERMINED,
    CHARSET_DECODE_FAILED,
    INVALID_CURSOR,
    REGEX_SCOPE_EXCEEDED,
    SEARCH_INCOMPLETE,
    PLAN_NOT_FOUND,
    PLAN_EXPIRED,
    PLAN_STATE_INVALID,
    PLAN_VERSION_MISMATCH,
    PLAN_HASH_MISMATCH,
    PLAN_POLICY_REJECTED,
    STALE_PLAN,
    TARGET_CONFLICT,
    DATE_MISSING,
    DATE_CONFLICT,
    STATUS_CONFLICT,
    ATOMIC_MOVE_UNSUPPORTED,
    ROLLBACK_FAILED
}
```

```java
public record WorkspaceDescriptor(String id, Path root, Path realRoot) {
    public WorkspaceDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(realRoot, "realRoot");
    }
}
```

```java
public final class WorkspaceException extends RuntimeException {
    private final WorkspaceErrorCode code;

    public WorkspaceException(WorkspaceErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public WorkspaceErrorCode code() {
        return code;
    }
}
```

`WorkspaceResolver` 在构造时生成不可变 Map；`resolve` 不接受空 ID，不读取客户端路径。

- [ ] **Step 4：运行 Resolver 测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceResolverTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/constant/workspace/WorkspaceErrorCode.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceDescriptor.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceException.java src/main/java/com/example/demoscope/common/workspace/WorkspaceResolver.java src/test/java/com/example/demoscope/common/workspace/WorkspaceResolverTest.java
git commit -m "feat: resolve configured workspaces"
```

### Task 3：实现路径防护

- [ ] **Step 1：编写失败测试**

`WorkspacePathGuardTest` 使用 `@TempDir` 覆盖：

```java
@ParameterizedTest
@ValueSource(strings = {"../outside.txt", "/absolute.txt", "C:\\outside.txt", "a/../../b"})
void rejectsEscapingPaths(String candidate) {
    assertThatThrownBy(() -> guard.resolveTarget(workspace, candidate))
            .isInstanceOfSatisfying(
                    WorkspaceException.class,
                    ex -> assertThat(ex.code()).isEqualTo(WorkspaceErrorCode.PATH_REJECTED));
}
```

增加以下测试：

- `"."` 只允许用于列根目录，不允许作为写入目标。
- 文件符号链接、目录符号链接和 Windows Junction 均拒绝。
- 即使链接目标仍在 Workspace 内也拒绝。
- 不存在的目标允许解析，但其最近现有父目录必须安全。
- 大小写和分隔符规范化后仍不能越过根目录。

Windows Junction 测试在 Windows 上执行 `mklink /J` 测试夹具；无创建权限时使用
Assumption 跳过，CI 必须至少有一个 Windows 作业执行该用例。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePathGuardTest test
```

预期：FAIL，原因是 `WorkspacePathGuard` 尚不存在。

- [ ] **Step 3：实现路径算法**

公开方法固定为
`Path resolveExisting(WorkspaceDescriptor workspace, String relativePath)`、
`Path resolveTarget(WorkspaceDescriptor workspace, String relativePath)` 和
`Path resolveDirectory(WorkspaceDescriptor workspace, String relativePath)`。

三个方法共享以下顺序：

1. `Path.of(relativePath)` 后拒绝绝对路径和任何 `..` 段。
2. 使用 `workspace.root().resolve(relative).normalize()`。
3. 检查规范化结果以根目录开头。
4. 从根目录到最近现有节点逐段读取 `BasicFileAttributes`，使用
   `NOFOLLOW_LINKS`；`isSymbolicLink()` 或 `isOther()` 均拒绝。
5. 对现有节点调用 `toRealPath(NOFOLLOW_LINKS)`，检查仍位于
   `workspace.realRoot()`。
6. `resolveExisting` 还要求目标存在；`resolveTarget` 允许最后若干段不存在。

- [ ] **Step 4：运行路径测试**

```powershell
.\mvnw.cmd -Dtest=WorkspacePathGuardTest test
```

预期：PASS；Windows 环境 Junction 用例不得跳过。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/common/workspace/WorkspacePathGuard.java src/test/java/com/example/demoscope/common/workspace/WorkspacePathGuardTest.java
git commit -m "feat: reject workspace path escapes and links"
```

### Task 4：建立文件系统 Gateway

- [ ] **Step 1：编写失败测试**

在 `WorkspacePathGuardTest` 旁新增 Gateway 用例：

```java
@Test
void fingerprintsFileWithStableShaSizeAndTimestamp() throws IOException {
    Path file = Files.writeString(root.resolve("note.txt"), "falcon");
    WorkspaceFileFingerprint fingerprint = gateway.fingerprint(file);
    assertThat(fingerprint.sha256())
            .isEqualTo("A84571394B5E99FE70AAE39ECE25F844ACBAF83479E27F39A30732E092B19677");
    assertThat(fingerprint.size()).isEqualTo(6);
}
```

该常量是 UTF-8 字节串 `falcon` 的固定 SHA-256。断言中不得调用被测实现生成期望值。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspacePathGuardTest test
```

预期：FAIL，原因是 Gateway 和 Fingerprint 尚不存在。

- [ ] **Step 3：实现 Gateway**

```java
public interface WorkspaceFileSystemGateway {
    Path resolveExisting(WorkspaceDescriptor workspace, String relativePath);
    Path resolveTarget(WorkspaceDescriptor workspace, String relativePath);
    WorkspaceFileFingerprint fingerprint(Path path);
}
```

默认实现使用 64 KiB 缓冲区流式计算 SHA-256，十六进制统一大写；指纹时间转换为
`Instant`。所有 `IOException` 统一转换为带错误码的 `WorkspaceException`。

- [ ] **Step 4：注册 Bean 并运行 M1 测试**

`WorkspaceFoundationConfig` 使用：

```java
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WorkspaceAgentProperties.class)
@ConditionalOnProperty(
        name = "demo-scope.workspace-agent.enabled",
        havingValue = "true")
public class WorkspaceFoundationConfig {
    // 注册 WorkspaceResolver、WorkspacePathGuard 和 Gateway。
}
```

运行：

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentPropertiesTest,WorkspaceResolverTest,WorkspacePathGuardTest test
```

预期：PASS。

- [ ] **Step 5：提交模块**

```powershell
git add -- src/main/java/com/example/demoscope/config/workspace src/main/java/com/example/demoscope/common/workspace src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/constant/workspace src/test/java/com/example/demoscope/config/workspace src/test/java/com/example/demoscope/common/workspace
git commit -m "feat: add workspace configuration and path guard"
```
