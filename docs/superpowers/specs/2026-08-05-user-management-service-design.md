# 本地用户管理服务设计

## 1. 文档状态

- 日期：2026-08-05
- 状态：设计已确认，待编写实施计划
- 适用项目：`agent-scope`

## 2. 目标

在 `agent-scope` 内建设独立用户账号体系，提供注册、登录和注销能力，并让现有 HTTP、WebSocket、聊天、面试和记忆功能通过本地 Token 获得稳定的 `userId`。

该体系不调用 RuoYi，不使用 RuoYi Token，也不把 RuoYi 作为账号数据源。

## 3. 已确认范围

第一版包含：

- 用户名、手机号、密码和可选昵称注册；
- 使用“用户名或手机号 + 密码”登录；
- PostgreSQL 持久化用户主数据；
- Redis 保存可撤销的登录会话；
- 会话有效期为 7 天，并在每次鉴权成功后滑动续期；
- 注销当前用户的全部设备；
- HTTP 与 WebSocket 共用本地 Token 鉴权；
- 登录失败限流、敏感日志保护和统一错误响应。

第一版不包含：

- 重置密码、找回密码和修改密码；
- 短信验证码、图形验证码和邮件验证；
- 角色、权限和管理员用户管理接口；
- 第三方登录、Refresh Token 和单点登录；
- 用户管理后台页面。

## 4. 方案选择

采用“本地账号 + Redis 不透明会话 Token”方案。

未采用 JWT，因为全端注销仍需 Redis 黑名单或 Token 版本校验，不能发挥无状态 Token 的主要优势，反而增加撤销逻辑。未复用 Sa-Token，因为本项目只需要范围明确的本地会话能力，继续复用现有 RuoYi/Sa-Token 适配会模糊本地认证边界。

密码使用 Spring Security `PasswordEncoder` 单向散列。Spring Security 官方建议使用自适应单向函数，并通过 `DelegatingPasswordEncoder` 保留未来升级编码算法的能力：

- <https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html>

会话 Token 使用高熵随机值，服务端主动维护、续期和销毁会话；登录错误统一响应，避免暴露账号是否存在。参考：

- <https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html>
- <https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html>

## 5. 总体架构

遵循项目现有分层：

```text
controller/user
    -> service/user
        -> biz/user
            -> common/user
                -> PostgreSQL / Redis / PasswordEncoder / SecureRandom
```

各层职责如下：

- `controller/user`：接收 HTTP 参数、执行声明式校验、调用服务并映射响应；不包含账号查询、密码判断和 Redis 操作。
- `service/user`：编排注册、登录和注销用例；不直接访问外部组件。
- `biz/user`：实现账号规范化、唯一性判断、密码验证、会话创建、全端注销和登录限流规则。
- `common/user`：实现 PostgreSQL 用户仓储、Redis 会话仓储、密码散列器和安全 Token 生成器。
- `domain/user`：保存用户实体、命令、结果、会话信息、仓储接口和业务异常。
- `constant/user`：保存用户状态、错误码和固定约束。
- `config/user`：装配用户服务、认证实现和可配置项。

现有 `CurrentUserProvider` 继续作为控制器和 WebSocket 获取用户身份的统一边界。鉴权开启时，其实现替换为 `LocalCurrentUserProvider`；鉴权关闭时，继续使用 `AnonymousCurrentUserProvider`。

## 6. 包与组件规划

建议新增或调整以下组件：

```text
controller/user/
  UserAuthController
  UserAuthExceptionHandler
  UserAuthResponseMapper

service/user/
  UserAuthService

biz/user/
  UserRegistrationBiz
  UserLoginBiz
  UserLogoutBiz
  LoginFailureLimiter

biz/auth/
  CurrentUserProvider
  LocalCurrentUserProvider
  AnonymousCurrentUserProvider

common/user/
  JdbcUserAccountRepository
  RedissonUserSessionStore
  SpringPasswordHasher
  SecureSessionTokenGenerator

domain/user/
  UserAccount
  UserStatus
  RegisterUserCommand
  LoginUserCommand
  LoginResult
  UserAccountRepository
  UserSessionStore
  UserAuthException

constant/user/
  UserAuthErrorCode

config/user/
  UserManagementConfig
  UserManagementProperties

config/database/
  AgentDatabaseConfig
  AgentDatabaseProperties
```

具体类名可以在实施时按照现有代码风格微调，但分层职责不得倒置。

## 7. HTTP 接口契约

### 7.1 注册

```http
POST /api/auth/register
Content-Type: application/json
```

请求：

```json
{
  "username": "zhangsan",
  "phone": "13800138000",
  "password": "example-password",
  "nickname": "张三"
}
```

规则：

- `username`、`phone` 和 `password` 必填，`nickname` 可选；
- 用户名去除首尾空格并转换为小写；
- 手机号去除首尾空格，第一版仅接受中国大陆 11 位手机号；
- 用户名和手机号分别唯一；
- 密码第一版长度为 8 至 64 个字符；使用 BCrypt 时，UTF-8 编码结果还不得超过算法支持的 72 字节上限；
- 密码在进入日志或异常前完成敏感字段隔离；
- 注册成功不自动创建登录会话。

成功响应：`201 Created`

```json
{
  "userId": "56ac759b-b965-432f-852a-1cf21557c00c",
  "username": "zhangsan",
  "phone": "138****8000",
  "nickname": "张三",
  "status": "ACTIVE",
  "createdAt": "2026-08-05T10:00:00Z"
}
```

用户名或手机号冲突返回 `409 Conflict`。

### 7.2 登录

```http
POST /api/auth/login
Content-Type: application/json
```

请求：

```json
{
  "account": "zhangsan",
  "password": "example-password"
}
```

`account` 可以是规范化后的用户名或手机号。用户不存在、密码错误或账号不可登录时，对外统一返回 `401 Unauthorized` 和 `AUTH_INVALID_CREDENTIALS`，不暴露具体失败原因。

成功响应：`200 OK`

```json
{
  "tokenType": "Bearer",
  "accessToken": "仅在本次响应中返回的原始随机 Token",
  "expiresInSeconds": 604800,
  "user": {
    "userId": "56ac759b-b965-432f-852a-1cf21557c00c",
    "username": "zhangsan",
    "phone": "138****8000",
    "nickname": "张三",
    "status": "ACTIVE"
  }
}
```

### 7.3 注销全部设备

```http
POST /api/auth/logout
Authorization: Bearer <local-token>
```

注销接口必须独立校验本地 Token，即使 `agentscope.auth.enabled=false` 也不能把匿名身份当作已登录用户。校验成功后，根据会话中的 `userId` 删除该用户全部 Redis 会话，成功返回 `204 No Content`。

该操作按服务端状态设计为幂等清理，但缺少、无效或已过期 Token 的请求仍返回 `401 Unauthorized`。

## 8. PostgreSQL 数据模型

新增 `app_user` 表，避免使用数据库保留字 `user`：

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
    unique (username),
    unique (phone)
);
```

业务层在写入前完成用户名和手机号规范化，数据库唯一约束作为并发场景下的最终一致性保护。`id` 使用 UUID；转换为字符串后，可直接供现有聊天、面试和记忆模块的 `userId` 字段使用。

密码列只保存带算法标识的散列结果，例如 `{bcrypt}...`，任何查询响应均不得包含 `password_hash`。

## 9. Redis 会话模型

### 9.1 键结构

```text
agentscope:auth:session:<sha256(token)>
  -> { userId, createdAt }

agentscope:auth:user-sessions:<userId>
  -> 当前用户的 token 摘要集合及到期时间

agentscope:auth:user-lock:<userId>
  -> 登录与全端注销使用的短时分布式锁
```

原始 Token 使用 `SecureRandom` 生成 256 位随机值，并使用 Base64 URL 无填充格式返回。Redis 键和日志中仅出现 Token 的 SHA-256 摘要，不保存原始 Token。

### 9.2 创建会话

1. 登录业务完成账号和密码校验。
2. 以 `userId` 获取短时分布式锁。
3. 生成原始 Token 和摘要。
4. 写入会话键，并把摘要登记到用户会话索引。
5. 两类键均设置 7 天过期时间。
6. 只把原始 Token 返回给客户端。

如果 Redis 写入失败，登录返回 `503 Service Unavailable`，不得返回一个无法验证的 Token。

### 9.3 鉴权和滑动续期

1. 从配置的请求头提取 Bearer Token。
2. 计算 Token 摘要并查询会话键。
3. 会话不存在时返回 `401 Unauthorized`。
4. 会话存在时取得 `userId`。
5. 原子续期当前会话和用户会话索引，使其从本次请求开始继续保留 7 天。
6. 返回 `userId` 给调用方。

续期操作不得在并发注销已经删除会话后重新创建会话。实现应使用 Redis 原子命令或 Lua 脚本完成“存在性检查 + 续期”。

### 9.4 注销全部设备

1. 校验当前 Token 并取得 `userId`。
2. 以 `userId` 获取短时分布式锁。
3. 读取用户会话索引中的全部 Token 摘要。
4. 原子删除全部会话键和用户会话索引。
5. 释放锁并返回 `204 No Content`。

并发登录和注销必须串行化，确保注销开始前已经建立的会话全部失效。Redis 重启或数据清空会使所有用户重新登录，但不会影响 PostgreSQL 用户数据。

## 10. 现有认证链路迁移

本地用户服务启用后，认证链路为：

```text
Authorization: Bearer <local-token>
    -> BearerTokenExtractor
    -> LocalCurrentUserProvider
    -> UserSessionStore
    -> Redis 会话
    -> userId
```

需要完成以下迁移：

- 保留 `CurrentUserProvider` 接口及匿名实现；
- 用 `LocalCurrentUserProvider` 替换鉴权开启时的 RuoYi 实现；
- 删除 RuoYi 运行配置、`RuoyiCurrentUserProvider`、`SaTokenFacade` 及其仅服务于 RuoYi 的实现和测试；
- 若确认无其他用途，删除 `sa-token-core` Maven 依赖；
- 把 `RuoyiAuthConfig` 中通用的 Redisson 客户端装配迁移到通用 Redis 配置；
- 将带 `RUOYI` 命名的 Redis 环境变量改为本项目通用命名；
- 将当前挂在 `agentscope.pgvector.*` 下的 PostgreSQL 连接信息迁移为通用数据库配置；
- 用户、面试和 pgvector 功能复用同一个 `DataSource` 和 `JdbcOperations`，功能开关只控制各自仓储与表初始化；
- HTTP 控制器和 WebSocket 握手继续调用统一的 `CurrentUserProvider`，不各自实现 Token 解析。

鉴权开关行为：

- `agentscope.user.enabled=false`：不注册 `/api/auth/**` 用户接口；
- `agentscope.auth.enabled=false`：聊天、面试等业务接口继续使用匿名用户；
- `agentscope.auth.enabled=true`：HTTP 与 WebSocket 均验证本地 Token；
- `/api/auth/register` 和 `/api/auth/login` 始终免鉴权；
- `/api/auth/logout` 始终验证本地 Token。

## 11. 配置设计

```properties
agentscope.user.enabled=${AGENTSCOPE_USER_ENABLED:true}
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:false}
agentscope.auth.anonymous-user-id=${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}
agentscope.auth.token-header=${AGENTSCOPE_AUTH_TOKEN_HEADER:Authorization}
agentscope.auth.session-ttl=${AGENTSCOPE_AUTH_SESSION_TTL:7d}
agentscope.auth.redis-key-prefix=${AGENTSCOPE_AUTH_REDIS_KEY_PREFIX:agentscope:auth}
agentscope.auth.login-max-failures=${AGENTSCOPE_AUTH_LOGIN_MAX_FAILURES:5}
agentscope.auth.login-failure-window=${AGENTSCOPE_AUTH_LOGIN_FAILURE_WINDOW:10m}

agentscope.database.url=${AGENTSCOPE_DATABASE_URL:jdbc:postgresql://127.0.0.1:5432/agentscope}
agentscope.database.username=${AGENTSCOPE_DATABASE_USERNAME:postgres}
agentscope.database.password=${AGENTSCOPE_DATABASE_PASSWORD:}

spring.data.redis.host=${AGENTSCOPE_REDIS_HOST:127.0.0.1}
spring.data.redis.port=${AGENTSCOPE_REDIS_PORT:6379}
spring.data.redis.database=${AGENTSCOPE_REDIS_DATABASE:0}
```

`agentscope.pgvector.enabled` 继续只控制向量检索能力，不再拥有数据库连接参数。`agentscope.interview.enabled` 继续只控制面试功能。`agentscope.user.enabled=true` 时，通用数据源和 `app_user` 表初始化是启动必需条件；数据库不可连接时应用应明确启动失败，不以临时内存用户仓储降级。

配置对象启动时校验：数据库 URL 不得为空；会话时长必须为正数；登录失败次数必须大于零；失败窗口必须为正数；Redis 键前缀和 Token 请求头不得为空。

## 12. 登录失败限流

登录失败计数按“规范化账号摘要 + 来源 IP”组合存入 Redis：

- 默认 10 分钟内最多失败 5 次；
- 超出限制返回 `429 Too Many Requests`；
- 登录成功后删除对应失败计数；
- Redis 键不保存明文用户名或手机号；
- 限流结果不改变统一的登录失败文案。

限流组件属于 `biz/user` 规则，Redis 实现属于 `common/user`，控制器不直接读写限流键。

## 13. 异常与日志

统一错误响应：

```json
{
  "code": "AUTH_INVALID_CREDENTIALS",
  "message": "用户名、手机号或密码错误",
  "requestId": "请求追踪标识"
}
```

主要映射：

| 场景 | HTTP 状态 | 错误码 |
| --- | --- | --- |
| 请求字段不合法 | 400 | `USER_INVALID_REQUEST` |
| 用户名已存在 | 409 | `USER_USERNAME_CONFLICT` |
| 手机号已存在 | 409 | `USER_PHONE_CONFLICT` |
| 账号或密码错误 | 401 | `AUTH_INVALID_CREDENTIALS` |
| Token 缺失、无效或过期 | 401 | `AUTH_INVALID_TOKEN` |
| 登录频率受限 | 429 | `AUTH_LOGIN_RATE_LIMITED` |
| PostgreSQL 或 Redis 不可用 | 503 | `USER_SERVICE_UNAVAILABLE` |

日志允许记录：请求 ID、用户 ID、动作、结果、错误码和耗时。日志禁止记录：明文密码、密码散列、原始 Token、完整手机号和完整登录账号。注册冲突、登录失败、登录成功、会话过期和全端注销应记录结构化安全事件。

## 14. 核心流程与事务边界

### 14.1 注册

```text
请求校验
  -> 用户名和手机号规范化
  -> 密码散列
  -> PostgreSQL 事务插入
  -> 唯一约束异常映射
  -> 返回脱敏用户信息
```

注册事务只覆盖 PostgreSQL 写入，不依赖 Redis。

### 14.2 登录

```text
限流预检查
  -> 按用户名或手机号查询用户
  -> 状态检查
  -> PasswordEncoder.matches
  -> Redis 创建会话
  -> 清除失败计数
  -> 返回 Token
```

用户不存在时仍执行一次固定的伪密码散列校验，减少账号存在与否造成的明显响应时间差异。

### 14.3 注销

```text
本地 Token 鉴权
  -> userId 分布式锁
  -> 删除用户全部会话
  -> 返回 204
```

## 15. 测试策略

### 15.1 单元测试

- 注册参数规范化、手机号格式和密码长度；
- 用户名冲突与手机号冲突；
- 密码只以散列形式传给仓储；
- 用户名登录和手机号登录；
- 用户不存在、密码错误和禁用账号统一失败；
- 登录失败计数、成功清除和 `429` 限流；
- Token 生成、摘要、会话创建和 7 天有效期；
- 每次鉴权成功后滑动续期；
- 无效、过期 Token 返回 `401`；
- 全端注销删除同一用户全部 Token，不影响其他用户；
- Redis 异常映射为 `503`；
- 日志输出不包含密码、原始 Token 和完整手机号。

### 15.2 集成测试

- PostgreSQL 唯一约束和并发重复注册；
- Redis 会话创建、续期、过期和全端注销；
- 并发登录与注销不会遗留旧会话；
- `agentscope.auth.enabled` 的匿名和本地认证分支；
- HTTP Bearer Token 鉴权；
- WebSocket 使用同一 Token 后获得相同 `userId`；
- 注册、登录、注销端到端状态码与响应体。

### 15.3 回归测试

- 匿名模式下聊天、面试和 WebSocket 行为保持不变；
- 本地鉴权开启后，聊天、面试、短期记忆和长期记忆均按本地 `userId` 隔离；
- RuoYi 服务未启动时，项目仍可独立启动并完成本地注册、登录和注销。

## 16. 验收标准

满足以下条件即认为第一版闭环：

1. 新用户可以使用唯一用户名和手机号完成注册，数据库中不存在明文密码。
2. 用户可以使用用户名或手机号登录，并获得 7 天滑动有效的本地 Bearer Token。
3. 同一用户可以多端登录，执行一次注销后所有已有 Token 立即失效。
4. HTTP 与 WebSocket 使用同一身份来源，聊天、面试和记忆数据均关联本地 UUID 用户 ID。
5. 鉴权关闭时业务接口按配置使用匿名用户；鉴权开启时无效 Token 不会降级为匿名用户。
6. RuoYi 和 Sa-Token 服务均不是项目启动或认证运行的前置条件。
7. 认证错误、依赖不可用、重复注册和登录限流均有稳定的 HTTP 状态和业务错误码。
8. 自动化测试覆盖注册、登录、续期、全端注销、并发和异常路径。
