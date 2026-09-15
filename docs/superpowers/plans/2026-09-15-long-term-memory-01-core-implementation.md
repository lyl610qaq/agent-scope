# 长期记忆更新模块 01：领域、策略、配置与加密实施计划

> **执行要求：** 逐 任务 使用 `superpowers:subagent-driven-development` 或 `superpowers:executing-plans`；先写失败测试、观察失败、实现最小行为、复测并提交。

**目标：** 建立不依赖 PostgreSQL、HTTP 或 WebSocket 的记忆身份、白名单、风险、来源优先级、冲突裁决和加密契约。

**架构：** `domain.memory` 只定义不可变数据与端口；`biz.memory` 用确定性规则决定键、来源、风险和动作；`config.memory` 绑定 YAML 并在启动时拒绝非法配置；`common.crypto` 加密任务与敏感状态。后续 JDBC/Worker 模块直接消费这些类型。

**技术栈：** Java 21、Spring Boot ConfigurationProperties、Jackson、JDK `Cipher`/`Mac`、JUnit 5。

---

## 模块边界与文件图

| 职责 | 文件 |
| --- | --- |
| 记忆身份和枚举 | 新建 `src/main/java/com/example/demoscope/domain/memory/MemoryIdentity.java`、`MemoryScopeType.java`、`MemoryStatus.java`、`MemorySourceLevel.java`、`MemoryRiskLevel.java`、`MemoryOperation.java`、`MemoryUpdateAction.java`。 |
| 提交与候选契约 | 新建 `src/main/java/com/example/demoscope/domain/memory/MemoryUpdateRequest.java`、`MemoryCandidate.java`、`MemoryCurrentState.java`、`MemoryDecision.java`、`MemoryKeyDefinition.java`。 |
| 白名单、来源与裁决 | 新建 `src/main/java/com/example/demoscope/biz/memory/MemoryKeyRegistryBiz.java`、`MemorySourceVerifierBiz.java`、`MemoryConflictResolverBiz.java`。 |
| 风险 | 新建 `src/main/java/com/example/demoscope/biz/memory/MemoryRiskClassifierBiz.java`；保留既有 `LongTermMemoryPolicy` 到模块 03 删除旧链路。 |
| 加密 | 新建 `src/main/java/com/example/demoscope/common/crypto/MemoryPayloadCipher.java`。 |
| 配置 | 新建 `src/main/java/com/example/demoscope/config/memory/LongTermMemoryProperties.java`，新建 `src/main/resources/application.yml`；不修改知识库 pgvector 开关。 |
| 测试 | 新建同包 `MemoryDomainTest`、`MemoryKeyRegistryBizTest`、`MemorySourceVerifierBizTest`、`MemoryConflictResolverBizTest`、`MemoryRiskClassifierBizTest`、`MemoryPayloadCipherTest`、`LongTermMemoryPropertiesTest`。 |

## 任务 1：固定领域契约和身份校验

**文件：** 新建上述 `domain/memory/Memory*.java` 与 `src/test/java/com/example/demoscope/domain/memory/MemoryDomainTest.java`。

- [ ] **步骤 1：写失败测试。** 断言身份字段不能为空、来源级别有固定顺序、候选置信度只能在 `0..1`。关键断言：

```java
assertThrows(IllegalArgumentException.class,
        () -> new MemoryIdentity("u1", MemoryScopeType.PROJECT, "", "project.java_version"));
assertEquals(3, MemorySourceLevel.USER_CORRECTION.priority());
assertEquals(2, MemorySourceLevel.USER_STATEMENT.priority());
assertEquals(1, MemorySourceLevel.MODEL_INFERENCE.priority());
assertThrows(IllegalArgumentException.class,
        () -> new MemoryCandidate("project.java_version", MemoryOperation.UPSERT,
                "21", "USER", "现在用 21", 1.2, "明确升级"));
```

- [ ] **步骤 2：运行失败测试。** PowerShell 设置 `$env:JAVA_HOME='C:\computerSoftware\jdk21'` 后执行 `.\mvnw.cmd -B "-Dtest=MemoryDomainTest" test`。预期编译失败，提示新类型不存在。
- [ ] **步骤 3：实现不可变类型。** 各 enum 单独文件；record 构造器执行非空、非空白和范围校验，但 `MemoryCandidate.value` 对 `FORGET` 必须为 `null`，对 `UPSERT` 必须非空白。公共签名固定如下，后续模块不得另建同义类型：

```java
public enum MemoryScopeType { USER, BUSINESS, PROFILE, PROJECT }
public enum MemoryStatus { ACTIVE, INACTIVE }
public enum MemorySourceLevel {
    MODEL_INFERENCE(1), USER_STATEMENT(2), USER_CORRECTION(3);
    private final int priority;
    MemorySourceLevel(int priority) { this.priority = priority; }
    public int priority() { return priority; }
}
public enum MemoryRiskLevel { NORMAL, HIGH_RISK, FORBIDDEN }
public enum MemoryOperation { UPSERT, FORGET }
public enum MemoryUpdateAction {
    CREATE, REPLACE, NO_CHANGE, REJECT, DEACTIVATE, REACTIVATE, PENDING_CONFIRMATION
}
public record MemoryIdentity(String userId, MemoryScopeType scopeType,
                             String scopeId, String memoryKey) { }
public record MemoryCandidate(String memoryKey, MemoryOperation operation,
                              String value, String evidenceOrigin, String evidenceText,
                              double confidence, String reason) { }
public record MemoryCurrentState(MemoryStatus status, String normalizedValue,
                                 String normalizedHash, MemorySourceLevel sourceLevel,
                                 java.time.Instant sourceRequestAt,
                                 long versionNo, long observationCount) { }
public record MemoryDecision(MemoryUpdateAction action, String reason) { }
```

`MemoryUpdateRequest` 依次记录 `requestId/requestAt/userId/businessType/businessId/eventType/conversationId/userText/assistantText/direction/projectId`，其中 `eventType` 对聊天固定为 `CHAT_RESPONSE`，面试使用业务步骤事件；`MemoryKeyDefinition` 记录 `key/category/scopes/valueType/normalizer/riskLevel`。`userId` 只从服务端身份注入，不能由模型输出。
- [ ] **步骤 4：复测并提交。** 同一命令预期 `BUILD SUCCESS`；仅暂存本 任务 类型与测试，提交 `feat: define memory update domain`。

## 任务 2：YAML 白名单与身份解析

**文件：** 新建 `LongTermMemoryProperties.java`、`MemoryKeyRegistryBiz.java`、`src/main/resources/application.yml`，测试 `LongTermMemoryPropertiesTest.java`、`MemoryKeyRegistryBizTest.java`。

- [ ] **步骤 1：写失败测试。** YAML 绑定四个示例键；重复键、未知 normalizer、空 scope 必须拒绝。注册表对 `preference.response_language` 生成 `USER/_`，对 `project.java_version` 在缺少项目 ID 时拒绝。

```java
assertEquals(new MemoryIdentity("u1", MemoryScopeType.USER, "_",
        "preference.response_language"),
        registry.resolve("u1", "CHAT", null, null, "preference.response_language"));
assertThrows(IllegalArgumentException.class,
        () -> registry.resolve("u1", "CHAT", null, null, "project.java_version"));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=LongTermMemoryPropertiesTest,MemoryKeyRegistryBizTest" test`，预期编译失败。
- [ ] **步骤 3：实现配置和注册表。** `@ConfigurationProperties("agentscope.memory.long-term")` 暴露 `enabled/worker/confirmation/limits/keys`；启动时校验键唯一、作用域非空、normalizer 在 `TRIM/TRIM_LOWERCASE` 内、Worker 正数、最多候选和字符上限正数。身份解析不使用模型产生的作用域：

```java
return switch (definition.scopes().get(0)) {
    case USER -> new MemoryIdentity(userId, MemoryScopeType.USER, "_", key);
    case BUSINESS -> new MemoryIdentity(userId, MemoryScopeType.BUSINESS,
            businessType, key);
    case PROFILE -> new MemoryIdentity(userId, MemoryScopeType.PROFILE,
            requireText(direction, "direction").trim().toLowerCase(java.util.Locale.ROOT), key);
    case PROJECT -> new MemoryIdentity(userId, MemoryScopeType.PROJECT,
            requireText(projectId, "projectId"), key);
};
```

第一版每个键只定义一个作用域；配置若含多个作用域就启动失败，避免同一候选映射到两个身份。`application.yml` 定义已批准的四个键和默认 `enabled: ${AGENTSCOPE_MEMORY_LONG_TERM_ENABLED:false}`，加密密钥不写 YAML。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: configure memory key registry`。

## 任务 3：证据来源、风险和冲突裁决

**文件：** 新建 `MemorySourceVerifierBiz.java`、`MemoryRiskClassifierBiz.java`、`MemoryConflictResolverBiz.java` 与三个同名测试。

- [ ] **步骤 1：写失败测试。** 用户直接说“现在是 Java 21”映射 `USER_STATEMENT`；明确“以前 17，现在改 21”映射 `USER_CORRECTION`；Assistant 自报不能升为用户来源。中文密码、JWT、私钥、验证码为 `FORBIDDEN`；身份证、银行卡、健康和财务为 `HIGH_RISK`。冲突矩阵测试旧 `USER_STATEMENT/17`、新 `MODEL_INFERENCE/21` 为 `REJECT`；旧 `MODEL_INFERENCE/17`、新 `USER_STATEMENT/21` 为 `REPLACE`；同级同时间为 `REJECT`；`INACTIVE` 上的模型推断为 `REJECT`。

```java
MemoryCurrentState existingUserFact = new MemoryCurrentState(
        MemoryStatus.ACTIVE, "17", "00".repeat(32), MemorySourceLevel.USER_STATEMENT,
        java.time.Instant.parse("2026-09-14T00:00:00Z"), 1, 1);
java.time.Instant later = java.time.Instant.parse("2026-09-15T00:00:00Z");
assertEquals(MemoryUpdateAction.REJECT,
        resolver.decide(java.util.Optional.of(existingUserFact), MemoryOperation.UPSERT,
                "21", "01".repeat(32),
                MemorySourceLevel.MODEL_INFERENCE, later).action());
assertEquals(MemoryUpdateAction.DEACTIVATE,
        resolver.decide(java.util.Optional.of(existingUserFact), MemoryOperation.FORGET,
                null, null,
                MemorySourceLevel.USER_STATEMENT, later).action());
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemorySourceVerifierBizTest,MemoryRiskClassifierBizTest,MemoryConflictResolverBizTest" test`，预期编译失败。
- [ ] **步骤 3：实现确定性规则。** 来源校验以原始请求/业务证据的包含关系为准，无法判定纠正时降到 `USER_STATEMENT`；纯 Assistant 技术事实拒绝。风险等级取内置识别和 YAML 最低等级的较高者；内置机密规则不可配置关闭。裁决使用以下完整顺序：

```java
if (operation == MemoryOperation.FORGET) {
    boolean active = current.isPresent()
            && current.get().status() == MemoryStatus.ACTIVE;
    return new MemoryDecision(active
            ? MemoryUpdateAction.DEACTIVATE : MemoryUpdateAction.REJECT,
            active ? "explicit user forget" : "already inactive or absent");
}
if (current.isEmpty()) {
    return new MemoryDecision(MemoryUpdateAction.CREATE, "new memory key");
}
MemoryCurrentState old = current.get();
if (old.status() == MemoryStatus.INACTIVE) {
    return new MemoryDecision(source == MemorySourceLevel.MODEL_INFERENCE
            ? MemoryUpdateAction.REJECT : MemoryUpdateAction.REACTIVATE,
            source == MemorySourceLevel.MODEL_INFERENCE
                    ? "forget tombstone" : "explicit user restatement");
}
if (java.security.MessageDigest.isEqual(
        java.util.HexFormat.of().parseHex(old.normalizedHash()),
        java.util.HexFormat.of().parseHex(normalizedHash))) {
    return new MemoryDecision(MemoryUpdateAction.NO_CHANGE, "same normalized value");
}
int priority = Integer.compare(source.priority(), old.sourceLevel().priority());
if (priority > 0 || (priority == 0 && requestAt.isAfter(old.sourceRequestAt()))) {
    return new MemoryDecision(MemoryUpdateAction.REPLACE, "source priority or later request");
}
return new MemoryDecision(MemoryUpdateAction.REJECT,
        priority < 0 ? "lower source priority" : "same or older request");
```

`current` 参数是 `Optional<MemoryCurrentState>`，`normalizedValue` 是普通记忆已规范化的新值，敏感候选为 `null`；`normalizedHash` 是 HMAC 指纹。裁决方法固定为 `decide(current, operation, normalizedValue, normalizedHash, source, requestAt)`；相等比较先用 HMAC 的常量时间比较，不能对敏感状态访问明文 `normalizedValue`。`FORGET` 必须有用户原文中的明确意图并指向白名单键；模型不能从 Assistant 文字推断遗忘。模型推断最低置信度 `0.7`，用户原文 `0.5`。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: classify and resolve memory updates`。

## 任务 4：AES-GCM/HMAC 与启用校验

**文件：** 新建 `common/crypto/MemoryPayloadCipher.java`、`MemoryPayloadCipherTest.java`，修改 `LongTermMemoryProperties.java`，测试 `LongTermMemoryPropertiesTest.java`。

- [ ] **步骤 1：写失败测试。** 固定 32 字节测试密钥，`seal("用户偏好中文")` 后密文不含原文，`open()` 恢复原文；同值两次 nonce 不同；篡改任意字节解密失败；`fingerprint()` 为稳定 HMAC；启用但环境密钥为空/不足 32 字节时启动失败。

```java
String first = cipher.seal("用户偏好中文");
String second = cipher.seal("用户偏好中文");
assertNotEquals(first, second);
assertEquals("用户偏好中文", cipher.open(first));
assertFalse(first.contains("用户偏好中文"));
```

- [ ] **步骤 2：运行失败测试。** `.\mvnw.cmd -B "-Dtest=MemoryPayloadCipherTest,LongTermMemoryPropertiesTest" test`，预期编译失败或断言失败。
- [ ] **步骤 3：实现加密。** 从环境变量 `AGENTSCOPE_MEMORY_ENCRYPTION_KEY` 解码 32 字节 Base64；格式 `v1:<Base64 12-byte nonce>:<Base64 ciphertext+tag>`，每次使用 `SecureRandom` 新 nonce、`AES/GCM/NoPadding`、128-bit tag。`fingerprint(value)` 使用由根密钥和固定用途标签派生的 HMAC-SHA256 子密钥，返回 64 位小写十六进制字符串；比较 HMAC 使用常量时间比较。公开方法固定：

```java
public String seal(String plaintext);
public String open(String sealed);
public String fingerprint(String value);
```

不得记录密钥、明文、密文载荷或解密异常原始数据。配置关闭时不创建 Cipher Bean；开启时无有效密钥立即抛出配置异常。
- [ ] **步骤 4：复测并提交。** 同一命令预期通过；提交 `feat: encrypt memory payloads`。

## 模块验收

- [ ] 运行 `.\mvnw.cmd -B "-Dtest=MemoryDomainTest,MemoryKeyRegistryBizTest,MemorySourceVerifierBizTest,MemoryConflictResolverBizTest,MemoryRiskClassifierBizTest,MemoryPayloadCipherTest,LongTermMemoryPropertiesTest" test`，预期 `BUILD SUCCESS`。
- [ ] 检查配置中没有明文密钥和重复记忆键，`git diff --check` 无空白错误。
- [ ] 阅读 [模块 02](2026-09-15-long-term-memory-02-persistence-implementation.md) 的端口签名，确认不需要在 JDBC 层重新定义身份、来源、风险和动作。
