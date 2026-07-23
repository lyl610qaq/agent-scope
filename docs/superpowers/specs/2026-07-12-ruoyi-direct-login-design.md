# AgentScope 前端直连 RuoYi 登录设计

## 目标

为 `C:\Users\13211\Desktop\myproject\front` 增加独立登录页，直接使用
`C:\Users\13211\Desktop\myproject\RuoYi-Cloud-Plus` 提供的认证接口获取 Sa-Token，
并将该 Token 用于 AgentScope 的聊天和 Java 面试接口。

本次不在 AgentScope 后端新增登录代理接口，也不修改 RuoYi 的认证业务代码。

## 已确认决策

- 登录方式：用户名和密码。
- 认证来源：RuoYi-Cloud-Plus 真实认证中心。
- 调用方式：前端通过开发代理或生产反向代理调用 RuoYi 网关。
- 租户和客户端参数：不在登录页展示，使用固定配置。
- RuoYi 网关端口：`8080`。
- AgentScope 后端端口：`8081`。
- 验证码：遵循 RuoYi 当前配置，登录页展示验证码。
- 接口加密：遵循 RuoYi 当前 `api-decrypt.enabled=true` 配置。

## 真实接口契约

### 获取验证码

前端调用：

```http
GET /ruoyi-api/auth/code
```

开发代理移除 `/ruoyi-api` 前缀后转发到：

```http
GET http://localhost:8080/auth/code
```

成功响应使用 RuoYi 的 `R<CaptchaVo>` 格式：

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "captchaEnabled": true,
    "uuid": "captcha-uuid",
    "img": "base64-image"
  }
}
```

当 `captchaEnabled` 为 `false` 时隐藏验证码输入区域。

### 登录

前端调用：

```http
POST /ruoyi-api/auth/login
```

解密后的业务请求体为：

```json
{
  "tenantId": "000000",
  "clientId": "e5cd7e4891bf95d1d19206ce24a7b32e",
  "grantType": "password",
  "username": "admin",
  "password": "password",
  "code": "2",
  "uuid": "captcha-uuid"
}
```

成功响应使用 `R<LoginVo>` 格式，前端读取：

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "access_token": "token-value",
    "refresh_token": null,
    "expire_in": 1800,
    "refresh_expire_in": null,
    "client_id": "e5cd7e4891bf95d1d19206ce24a7b32e",
    "scope": null,
    "openid": null
  }
}
```

前端只把 `access_token` 作为 AgentScope 访问 Token；`refresh_token` 暂不实现。

### 退出登录

```http
POST /ruoyi-api/auth/logout
Authorization: Bearer <access_token>
```

无论 RuoYi 退出请求是否成功，前端都清理本地 Token 和当前会话状态并跳转 `/login`。

## 登录请求加密

RuoYi 的 `/auth/login` 最终映射到带 `@ApiEncrypt` 的认证控制器，当前 Nacos
示例配置启用了接口加密，Header 名称为 `encrypt-key`。

前端使用与 RuoYi 官方前端一致的混合加密协议：

1. 每次请求生成一个 16 字节随机 AES 密钥。
2. 使用该 AES 密钥加密 JSON 请求体，输出 Base64 字符串作为 HTTP Body。
3. 先对 AES 密钥执行 Base64 编码，再使用 RuoYi 配置中“请求解密私钥”对应的前端 RSA 公钥加密。
4. 将 RSA 加密结果写入 `encrypt-key` 请求头。
5. 请求使用 `Content-Type: application/json`。

前端公钥从环境变量读取，不硬编码在业务组件中：

```dotenv
VITE_RUOYI_REQUEST_PUBLIC_KEY=MFww...
```

加密模块保持独立，只暴露 `encryptRequest(payload)`，便于单元测试和未来密钥轮换。

## 端口与代理

开发环境：

```text
Vue Vite             http://localhost:5173
RuoYi Gateway        http://localhost:8080
AgentScope Backend   http://localhost:8081
```

Vite 代理规则：

- `/ruoyi-api/**` -> `http://localhost:8080/**`，移除 `/ruoyi-api` 前缀。
- `/api/**` -> `http://localhost:8081/api/**`，保留 `/api` 前缀。

环境变量：

```dotenv
VITE_RUOYI_API_TARGET=http://localhost:8080
VITE_AGENT_API_TARGET=http://localhost:8081
VITE_RUOYI_TENANT_ID=000000
VITE_RUOYI_CLIENT_ID=e5cd7e4891bf95d1d19206ce24a7b32e
VITE_RUOYI_GRANT_TYPE=password
```

生产环境必须由同源反向代理提供 `/ruoyi-api` 和 `/api`，避免浏览器 CORS
以及直接暴露内部服务拓扑。

## 前端页面设计

### `/login`

登录页独立于 `AppShell`。桌面端使用深色品牌侧栏和紧凑登录表单；移动端隐藏
品牌侧栏，表单占满可用宽度。

表单包含：

- 用户名。
- 密码及显示/隐藏按钮。
- 验证码输入框和可点击刷新图片。
- 记住账号复选框，只保存用户名，不保存密码。
- 登录按钮。
- 后端连接或认证错误提示。

登录按钮在字段无效或提交期间禁用。验证码错误、失效或登录失败后自动刷新验证码。

### 工作台

- 登录成功后优先返回 `redirect` 指定的原目标页面，否则进入 `/chat`。
- 顶部“配置凭证”按钮替换为账号菜单。
- 账号菜单提供退出登录。
- 运行配置页不再允许手工编辑 Token，仅展示当前认证状态和运行参数。
- 保留已有 Token 存储键，避免破坏聊天和面试请求注入逻辑。

## 路由与会话

- `/login` 标记为公开路由。
- `/chat`、`/interview/**`、`/runtime` 标记 `requiresAuth: true`。
- 未登录访问受保护路由时跳转 `/login?redirect=<原路径>`。
- 已登录访问 `/login` 时跳转 `/chat`。
- API 返回 `401` 时清除 Token，并跳转登录页。
- Token 继续存储在 `localStorage`；“记住账号”使用独立键保存用户名。

## 错误处理

- RuoYi `R.code !== 200` 时，以 `msg` 作为用户可见错误基础文本。
- 验证码错误或过期后刷新验证码。
- 网络不可达显示“认证服务暂时不可用”。
- 请求超时显示“登录请求超时，请稍后重试”。
- 密码、AES 密钥和 Token 不进入日志、错误详情或持久化调试输出。
- 重复提交在 UI 和 Store 两层阻止。

## 测试

### 单元测试

- RSA/AES 混合加密输出可被测试向量解密。
- Captcha 响应解析和关闭验证码分支。
- 登录成功提取 `access_token`。
- `R.code !== 200`、网络错误和无效响应处理。
- Auth Store 登录、记住账号和退出登录。
- 路由守卫的未登录跳转、登录后回跳和已登录访问登录页。

### 组件测试

- 必填校验。
- 密码显隐。
- 验证码加载和刷新。
- 登录中禁用提交。
- 登录成功跳转和失败提示。

### 验证

- `pnpm test`。
- `pnpm typecheck`。
- `pnpm build`。
- 浏览器桌面和 390px 移动端截图与水平溢出检查。
- RuoYi 网关、认证服务及 AgentScope 同时启动后的真实登录联调。

## 不在本次范围

- 注册、找回密码、短信、邮件和第三方登录。
- 租户选择器。
- Refresh Token 自动续期。
- 修改 RuoYi 用户、客户端或租户数据。
- 在 AgentScope 后端新增认证代理。
