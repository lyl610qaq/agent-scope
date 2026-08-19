# 本地用户管理 API

## 功能范围

本服务提供本地用户注册、登录和全设备注销，不与 RuoYi 或 Sa-Token 交互。
用户基础数据保存到 PostgreSQL，密码只保存带算法前缀的 bcrypt 散列；登录会话保存到 Redis，Redis 中只保存 Token 的 SHA-256 摘要，不保存 Token 原文。

当 `agentscope.auth.enabled=true` 时，聊天和面试接口必须携带本地登录 Token。每次成功鉴权都会把该会话的有效期重新延长为 7 天。当开关为 `false` 时，聊天和面试按匿名用户模式运行，但注册、登录和注销接口仍可用。

## 注册

`POST /api/auth/register`

请求：

```json
{
  "username": "zhangsan",
  "phone": "13800138000",
  "password": "secret123",
  "nickname": "张三"
}
```

规则：

- 用户名必填，去除首尾空格后转为小写，最长 64 个字符。
- 手机号必填，只接受中国大陆 11 位手机号格式。
- 密码必填，长度为 8 至 64 个字符，UTF-8 编码不能超过 72 字节。
- 昵称可选，最长 64 个字符。
- 用户名和手机号分别全局唯一。

成功返回 `201 Created`：

```json
{
  "userId": "56ac759b-b965-432f-852a-1cf21557c00c",
  "username": "zhangsan",
  "phone": "138****8000",
  "nickname": "张三",
  "status": "ACTIVE",
  "createdAt": "2026-08-19T02:00:00Z"
}
```

响应不会返回密码、密码散列或 Token。

## 登录

`POST /api/auth/login`

`account` 可以是用户名或手机号：

```json
{
  "account": "zhangsan",
  "password": "secret123"
}
```

成功返回 `200 OK`：

```json
{
  "tokenType": "Bearer",
  "accessToken": "仅在登录成功响应中返回的随机 Token",
  "expiresInSeconds": 604800,
  "user": {
    "userId": "56ac759b-b965-432f-852a-1cf21557c00c",
    "username": "zhangsan",
    "phone": "138****8000",
    "nickname": "张三",
    "status": "ACTIVE",
    "createdAt": "2026-08-19T02:00:00Z"
  }
}
```

后续请求使用 HTTP 请求头：

```text
Authorization: Bearer <accessToken>
```

用户名不存在、手机号不存在、密码错误或用户被禁用时，统一返回 `401 AUTH_INVALID_CREDENTIALS`，不会暴露账号是否存在。默认同一“账号 + 来源 IP”在 10 分钟内最多失败 5 次。

## 全设备注销

`POST /api/auth/logout`

请求体为空，请求头携带任一有效 Token：

```text
Authorization: Bearer <accessToken>
```

成功返回 `204 No Content`。该用户在所有设备上签发的 Token 会同时失效；再次使用任一旧 Token 会返回 `401 AUTH_INVALID_TOKEN`。

## 错误响应

所有用户 API 错误都返回稳定错误码和请求编号：

```json
{
  "code": "AUTH_INVALID_CREDENTIALS",
  "message": "invalid account or password",
  "requestId": "请求追踪编号"
}
```

常见状态码：

| HTTP 状态 | 错误码 | 含义 |
| --- | --- | --- |
| `400` | `USER_INVALID_REQUEST` | 参数缺失或格式不合法 |
| `401` | `AUTH_INVALID_CREDENTIALS` | 登录账号或密码错误 |
| `401` | `AUTH_INVALID_TOKEN` | Token 缺失、无效或已注销 |
| `409` | `USER_USERNAME_CONFLICT` | 用户名已存在 |
| `409` | `USER_PHONE_CONFLICT` | 手机号已存在 |
| `429` | `AUTH_LOGIN_RATE_LIMITED` | 登录失败次数达到限制 |
| `503` | `USER_SERVICE_UNAVAILABLE` | PostgreSQL 或 Redis 暂时不可用 |

响应头 `X-Request-Id` 与错误响应中的 `requestId` 一致，可用于查询服务日志。安全日志只记录动作、结果、用户 ID 和错误码，不记录密码或 Token。

## 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `AGENTSCOPE_USER_ENABLED` | `true` | 是否启用注册、登录和注销接口 |
| `AGENTSCOPE_AUTH_ENABLED` | `false` | 是否要求聊天和面试使用本地 Token |
| `AGENTSCOPE_AUTH_TOKEN_HEADER` | `Authorization` | Token 请求头名称 |
| `AGENTSCOPE_AUTH_SESSION_TTL` | `7d` | 会话滑动有效期 |
| `AGENTSCOPE_AUTH_REDIS_KEY_PREFIX` | `agentscope:auth` | 用户认证 Redis 键前缀 |
| `AGENTSCOPE_AUTH_LOGIN_MAX_FAILURES` | `5` | 登录失败次数上限 |
| `AGENTSCOPE_AUTH_LOGIN_FAILURE_WINDOW` | `10m` | 登录失败计数窗口 |
| `AGENTSCOPE_DATABASE_URL` | `jdbc:postgresql://127.0.0.1:5432/agentscope` | PostgreSQL 地址 |
| `AGENTSCOPE_DATABASE_USERNAME` | `postgres` | PostgreSQL 用户名 |
| `AGENTSCOPE_DATABASE_PASSWORD` | 空 | PostgreSQL 密码 |
| `AGENTSCOPE_REDIS_HOST` | `127.0.0.1` | Redis 地址 |
| `AGENTSCOPE_REDIS_PORT` | `6379` | Redis 端口 |
| `AGENTSCOPE_REDIS_DATABASE` | `0` | Redis 数据库编号 |
| `AGENTSCOPE_REDIS_USERNAME` | 空 | Redis ACL 用户名，可选 |
| `AGENTSCOPE_REDIS_PASSWORD` | 空 | Redis 密码，可选 |

`session-ttl`、登录失败窗口和失败次数必须为正数，Redis 键前缀和 Token 请求头不能为空；配置不合法时应用会拒绝启动。

## IDEA 启动配置

在 IDEA 的 Run/Debug Configuration 中选择应用主类 `com.example.demoscope.DemoScopeApplication`，将下面内容放入 `Environment variables`。Windows 环境变量使用分号分隔：

```text
AGENTSCOPE_USER_ENABLED=true;AGENTSCOPE_AUTH_ENABLED=true;AGENTSCOPE_DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/agentscope;AGENTSCOPE_DATABASE_USERNAME=postgres;AGENTSCOPE_DATABASE_PASSWORD=;AGENTSCOPE_REDIS_HOST=127.0.0.1;AGENTSCOPE_REDIS_PORT=6379;AGENTSCOPE_REDIS_DATABASE=0
```

启动前必须保证 PostgreSQL 已创建 `agentscope` 数据库，并且 PostgreSQL、Redis 均可连接。应用启动时会自动执行 `user-schema.sql` 创建 `app_user` 表；Redis 启动连通性检查失败时，应用会直接停止，避免运行到请求阶段才暴露会话不可用。
