# RuoYi Direct Login Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a production-shaped login entry to the Vue frontend that directly authenticates against the local RuoYi-Cloud-Plus gateway, then reuses the returned Sa-Token for AgentScope chat and interview APIs.

**Architecture:** The Vue app uses two same-origin development proxies: `/ruoyi-api` targets the RuoYi gateway on port 8080 and `/api` targets AgentScope on port 8081. A focused RuoYi auth client handles captcha, hybrid RSA/AES request encryption, login response normalization, and logout. Pinia owns session state, Vue Router enforces authentication, and the standalone `/login` view is the only public application route.

**Tech Stack:** Vue 3, TypeScript, Pinia, Vue Router, Element Plus, Vite, Vitest, Vue Test Utils, `crypto-js`, `jsencrypt`, Spring Boot properties.

---

## File Map

### AgentScope backend

- Modify: `src/main/resources/application.properties` - move the default AgentScope HTTP port to 8081.
- Test: `src/test/java/com/example/demoscope/AgentScopePortConfigTest.java` - verify the default port and `${SERVER_PORT:8081}` override expression.

### Vue frontend

- Modify: `C:/Users/13211/Desktop/myproject/front/package.json` - add crypto dependencies.
- Modify: `C:/Users/13211/Desktop/myproject/front/vite.config.ts` - configure AgentScope and RuoYi proxies.
- Modify: `C:/Users/13211/Desktop/myproject/front/.env.example` - document both services and RuoYi public configuration.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/env.d.ts` - type the new Vite variables.
- Create: `C:/Users/13211/Desktop/myproject/front/src/types/auth.ts` - RuoYi envelope, captcha, login, and normalized session types.
- Create: `C:/Users/13211/Desktop/myproject/front/src/core/ruoyiEncryption.ts` - hybrid AES/RSA request encryption.
- Create: `C:/Users/13211/Desktop/myproject/front/src/core/ruoyiEncryption.test.ts` - decryption-backed crypto tests.
- Create: `C:/Users/13211/Desktop/myproject/front/src/api/auth.ts` - captcha, login, and logout HTTP client.
- Create: `C:/Users/13211/Desktop/myproject/front/src/api/auth.test.ts` - RuoYi envelope and error behavior tests.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/stores/auth.ts` - login lifecycle, remembered username, and logout.
- Create: `C:/Users/13211/Desktop/myproject/front/src/stores/auth.test.ts` - Pinia auth behavior tests.
- Create: `C:/Users/13211/Desktop/myproject/front/src/views/LoginView.vue` - standalone login experience.
- Create: `C:/Users/13211/Desktop/myproject/front/src/views/LoginView.test.ts` - component behavior tests.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/App.vue` - render the login route outside `AppShell`.
- Create: `C:/Users/13211/Desktop/myproject/front/src/App.test.ts` - verify auth and workspace layouts.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/routes.ts` - add login route and auth metadata.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/index.ts` - add route guard.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/routes.test.ts` - route metadata tests.
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.test.ts` - guard decision tests.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.vue` - account menu and logout.
- Delete: `C:/Users/13211/Desktop/myproject/front/src/components/app/TokenDialog.vue` - remove the manual token path.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/views/RuntimeView.vue` - make authentication status read-only.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/core/http.ts` - expose a 401 callback.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/core/http.test.ts` - verify the callback.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/api/client.ts` - clear expired sessions and redirect to login.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/styles/global.css` - login, account menu, and responsive styles.
- Modify: `C:/Users/13211/Desktop/myproject/front/README.md` - startup order, ports, and login configuration.

## Task 1: Establish Version-Control and Port Baselines

**Files:**
- Modify: `src/main/resources/application.properties`
- Create: `src/test/java/com/example/demoscope/AgentScopePortConfigTest.java`
- Modify: `C:/Users/13211/Desktop/myproject/front/.env.example`
- Modify: `C:/Users/13211/Desktop/myproject/front/vite.config.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/env.d.ts`

- [ ] **Step 1: Initialize the standalone frontend repository**

Run in `C:/Users/13211/Desktop/myproject/front`:

```powershell
git init -b main
git add -- .
git commit -m "chore: baseline AgentScope frontend"
git switch -c codex/ruoyi-login
```

Expected: a clean `codex/ruoyi-login` branch with the existing frontend as its baseline.

- [ ] **Step 2: Write the failing AgentScope port test**

Create `src/test/java/com/example/demoscope/AgentScopePortConfigTest.java`:

```java
package com.example.demoscope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class AgentScopePortConfigTest {

    @Test
    void defaultsToPort8081AndAllowsServerPortOverride() throws IOException {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application.properties")) {
            properties.load(input);
        }

        assertThat(properties.getProperty("server.port")).isEqualTo("${SERVER_PORT:8081}");
    }
}
```

- [ ] **Step 3: Run the port test and verify RED**

Run in `C:/Users/13211/Desktop/myproject/agent-scope`:

```powershell
.\mvnw.cmd -Dtest=AgentScopePortConfigTest test
```

Expected: FAIL because `server.port` is not defined.

- [ ] **Step 4: Add the backend port property**

Add at the top of `src/main/resources/application.properties`:

```properties
server.port=${SERVER_PORT:8081}
```

- [ ] **Step 5: Configure typed dual proxies**

Replace the `server.proxy` block in `front/vite.config.ts` with:

```ts
server: {
  proxy: {
    '/api': {
      target: env.VITE_AGENT_API_TARGET || env.VITE_API_PROXY_TARGET || 'http://localhost:8081',
      changeOrigin: true,
    },
    '/ruoyi-api': {
      target: env.VITE_RUOYI_API_TARGET || 'http://localhost:8080',
      changeOrigin: true,
      rewrite: (path) => path.replace(/^\/ruoyi-api/, ''),
    },
  },
},
```

Replace `.env.example` with:

```dotenv
VITE_AGENT_API_TARGET=http://localhost:8081
VITE_RUOYI_API_TARGET=http://localhost:8080
VITE_RUOYI_TENANT_ID=000000
VITE_RUOYI_CLIENT_ID=e5cd7e4891bf95d1d19206ce24a7b32e
VITE_RUOYI_GRANT_TYPE=password
VITE_RUOYI_REQUEST_PUBLIC_KEY=MFwwDQYJKoZIhvcNAQEBBQADSwAwSAJBAKoR8mX0rGKLqzcWmOzbfj64K8ZIgOdHnzkXSOVOZbFu/TJhZ7rFAN+eaGkl3C4buccQd/EjEsj9ir7ijT7h96MCAwEAAQ==
```

Add to `src/env.d.ts`:

```ts
interface ImportMetaEnv {
  readonly VITE_AGENT_API_TARGET?: string
  readonly VITE_RUOYI_API_TARGET?: string
  readonly VITE_RUOYI_TENANT_ID?: string
  readonly VITE_RUOYI_CLIENT_ID?: string
  readonly VITE_RUOYI_GRANT_TYPE?: string
  readonly VITE_RUOYI_REQUEST_PUBLIC_KEY?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
```

- [ ] **Step 6: Verify and commit both baselines**

Run:

```powershell
.\mvnw.cmd -Dtest=AgentScopePortConfigTest test
```

Expected: PASS.

Commit in `agent-scope`:

```powershell
git add -- src/main/resources/application.properties src/test/java/com/example/demoscope/AgentScopePortConfigTest.java
git commit -m "config: move AgentScope backend to port 8081"
```

Commit in `front`:

```powershell
git add -- vite.config.ts .env.example src/env.d.ts
git commit -m "config: add AgentScope and RuoYi development proxies"
```

## Task 2: Implement RuoYi Request Encryption

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/package.json`
- Create: `C:/Users/13211/Desktop/myproject/front/src/core/ruoyiEncryption.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/core/ruoyiEncryption.test.ts`

- [ ] **Step 1: Install crypto dependencies**

Run in `front`:

```powershell
pnpm add crypto-js jsencrypt
pnpm add -D @types/crypto-js
```

- [ ] **Step 2: Write the failing round-trip tests**

Create tests that inject the fixed AES key `0123456789abcdef`, call
`encryptRuoyiRequest`, decrypt `encryptedKey` with the RuoYi sample request private key,
Base64-decode it to the AES key, and AES/ECB/PKCS7-decrypt the body back to the original JSON.
The public production API must be:

```ts
export interface EncryptedRuoyiRequest {
  body: string
  encryptedKey: string
}

export function encryptRuoyiRequest(
  payload: unknown,
  publicKey: string,
  aesKey?: string,
): EncryptedRuoyiRequest
```

Also assert that an empty public key and an AES key whose length is not 16, 24, or 32 throw descriptive errors.

- [ ] **Step 3: Run the test and verify RED**

```powershell
pnpm test -- src/core/ruoyiEncryption.test.ts
```

Expected: FAIL because `ruoyiEncryption.ts` does not exist.

- [ ] **Step 4: Implement the minimal encryption module**

Use `CryptoJS.AES.encrypt` with `mode: CryptoJS.mode.ECB` and
`padding: CryptoJS.pad.Pkcs7`. RSA-encrypt the Base64 representation of the AES key
with `JSEncrypt`. Generate a random 16-character alphanumeric key when `aesKey` is omitted.

The key lines are:

```ts
const key = CryptoJS.enc.Utf8.parse(resolvedAesKey)
const body = CryptoJS.AES.encrypt(JSON.stringify(payload), key, {
  mode: CryptoJS.mode.ECB,
  padding: CryptoJS.pad.Pkcs7,
}).toString()
const encodedKey = CryptoJS.enc.Base64.stringify(key)
const rsa = new JSEncrypt()
rsa.setPublicKey(publicKey)
const encryptedKey = rsa.encrypt(encodedKey)
if (!encryptedKey) throw new Error('RuoYi 请求密钥加密失败')
```

- [ ] **Step 5: Verify GREEN and commit**

```powershell
pnpm test -- src/core/ruoyiEncryption.test.ts
git add -- package.json pnpm-lock.yaml src/core/ruoyiEncryption.ts src/core/ruoyiEncryption.test.ts
git commit -m "feat: add RuoYi request encryption"
```

Expected: encryption tests PASS with no warnings.

## Task 3: Build the RuoYi Authentication Client

**Files:**
- Create: `C:/Users/13211/Desktop/myproject/front/src/types/auth.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/api/auth.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/api/auth.test.ts`

- [ ] **Step 1: Define the failing API behavior tests**

Use an injected `fetcher` and assert:

1. `getCaptcha()` calls `GET /ruoyi-api/auth/code` and returns `captchaEnabled`, `uuid`, and `img` from `R.data`.
2. `login()` sends an encrypted string body, sets `encrypt-key`, and normalizes `data.access_token` plus the submitted username to `{ token, username, expiresIn }`.
3. `R.code !== 200` throws `RuoyiAuthError` with `msg`.
4. Missing `access_token` throws `RuoyiAuthError('RuoYi 登录响应缺少 access_token')`.
5. `logout()` sends `Authorization: Bearer <token>` to `/ruoyi-api/auth/logout`.

- [ ] **Step 2: Run the auth API tests and verify RED**

```powershell
pnpm test -- src/api/auth.test.ts
```

Expected: FAIL because `src/api/auth.ts` does not exist.

- [ ] **Step 3: Implement focused types**

Define in `src/types/auth.ts`:

```ts
export interface RuoyiEnvelope<T> { code: number; msg: string; data: T }
export interface CaptchaData { captchaEnabled: boolean; uuid?: string; img?: string }
export interface LoginCredentials { username: string; password: string; code?: string; uuid?: string }
export interface LoginTokenData {
  access_token: string
  refresh_token?: string | null
  expire_in: number
  refresh_expire_in?: number | null
  client_id: string
}
export interface AuthSession { token: string; username: string; expiresIn: number }
```

- [ ] **Step 4: Implement an injectable auth client**

Export `createRuoyiAuthClient({ fetcher, publicKey, tenantId, clientId, grantType })`.
The default `ruoyiAuthApi` uses `import.meta.env` values and `/ruoyi-api` paths.
For login, build the exact request payload from the design spec, call
`encryptRuoyiRequest`, and send the encrypted body and `encrypt-key` header.

- [ ] **Step 5: Verify GREEN and commit**

```powershell
pnpm test -- src/api/auth.test.ts
git add -- src/types/auth.ts src/api/auth.ts src/api/auth.test.ts
git commit -m "feat: add RuoYi authentication client"
```

## Task 4: Extend the Pinia Authentication Store

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/src/stores/auth.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/stores/auth.test.ts`

- [ ] **Step 1: Write failing store tests**

With a fresh Pinia and mocked `ruoyiAuthApi`, verify:

- `login(credentials, true)` stores the access token, username, and remembered username.
- `login(credentials, false)` removes the remembered username but keeps the active username.
- failed login exposes the RuoYi message and does not retain a token.
- `logout()` clears local session state even when the remote logout request rejects.
- simultaneous calls are blocked while `loggingIn` is true.

- [ ] **Step 2: Run the tests and verify RED**

```powershell
pnpm test -- src/stores/auth.test.ts
```

Expected: FAIL because login lifecycle members are missing.

- [ ] **Step 3: Implement the store lifecycle**

Preserve the existing token and header storage keys. Add:

```ts
const AUTH_USERNAME_STORAGE_KEY = 'agent-scope.auth.username'
const REMEMBERED_USERNAME_STORAGE_KEY = 'agent-scope.auth.remembered-username'
const username = ref(localStorage.getItem(AUTH_USERNAME_STORAGE_KEY) ?? '')
const rememberedUsername = ref(localStorage.getItem(REMEMBERED_USERNAME_STORAGE_KEY) ?? '')
const loggingIn = ref(false)
const loginError = ref('')

async function login(credentials: LoginCredentials, rememberUsername: boolean): Promise<boolean>
async function logout(): Promise<void>
function clearSession(): void
```

`logout()` captures the current token, tries `ruoyiAuthApi.logout(token)`, and calls
`clearSession()` in `finally`.

- [ ] **Step 4: Verify GREEN and commit**

```powershell
pnpm test -- src/stores/auth.test.ts
git add -- src/stores/auth.ts src/stores/auth.test.ts
git commit -m "feat: manage RuoYi login sessions in Pinia"
```

## Task 5: Add Pure Authentication Guard Logic

**Files:**
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.test.ts`

- [ ] **Step 1: Write failing guard tests**

Assert that the pure guard decision function returns:

```ts
{ name: 'login', query: { redirect: '/interview' } }
```

for an unauthenticated protected route; `/chat` for an authenticated visit to `/login`; and
`true` for allowed navigation. The function signature is:

```ts
export function resolveAuthNavigation(
  to: Pick<RouteLocationNormalized, 'name' | 'fullPath' | 'meta'>,
  hasToken: boolean,
): true | RouteLocationRaw
```

- [ ] **Step 2: Run and verify RED**

```powershell
pnpm test -- src/router/authGuard.test.ts
```

- [ ] **Step 3: Implement the pure guard**

Use only the passed route data and `hasToken`. Treat `/login` as the login route by name, and
only redirect when `to.meta.requiresAuth === true`.

- [ ] **Step 4: Verify GREEN and commit**

```powershell
pnpm test -- src/router/authGuard.test.ts
git add -- src/router/authGuard.ts src/router/authGuard.test.ts
git commit -m "feat: define authenticated navigation rules"
```

## Task 6: Build the Login Page

**Files:**
- Create: `C:/Users/13211/Desktop/myproject/front/src/views/LoginView.vue`
- Create: `C:/Users/13211/Desktop/myproject/front/src/views/LoginView.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/App.vue`
- Create: `C:/Users/13211/Desktop/myproject/front/src/App.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/routes.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/index.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/routes.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/styles/global.css`

- [ ] **Step 1: Write failing component tests**

Mock the auth store and router. Verify:

- captcha loads on mount;
- empty username/password/code do not call login;
- password visibility toggle changes the input type;
- clicking the captcha image refreshes it;
- successful login routes to the safe string `route.query.redirect` or `/chat`;
- a redirect beginning with `//` or containing an absolute URL falls back to `/chat`;
- failed login leaves the form visible and refreshes captcha;
- the submit button is disabled while `auth.loggingIn` is true.

Extend `routes.test.ts` to assert `/login` has `meta.layout === 'auth'` and is public, while all
workspace routes have `requiresAuth === true`. In `App.test.ts`, mock the route and assert the
auth layout renders a direct `RouterView` without `AppShell`, while a workspace route renders
`AppShell`.

- [ ] **Step 2: Run and verify RED**

```powershell
pnpm test -- src/views/LoginView.test.ts
```

- [ ] **Step 3: Implement the page**

Use a standalone `.login-page` root with two siblings: `.login-brand-panel` and
`.login-form-panel`. Use Element Plus form controls and Lucide icons. Derive the captcha image
as `data:image/png;base64,${captcha.img}` when no data URL prefix is present. Store only the
username when “记住账号” is checked.

The submit handler must call `formRef.validate()`, then `auth.login`, then `router.replace`.
Use a `safeRedirect` helper that accepts only strings beginning with one `/` and not `//`.

Add `/login` to `routes.ts` with `meta: { title: '登录', layout: 'auth' }`; mark all workspace
routes `requiresAuth: true`. Register `router.beforeEach` with `resolveAuthNavigation` and
`useAuthStore().hasToken`.

Update `App.vue` to select the layout:

```vue
<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AppShell from '@/components/app/AppShell.vue'

const route = useRoute()
const isAuthLayout = computed(() => route.meta.layout === 'auth')
</script>

<template>
  <RouterView v-if="isAuthLayout" />
  <AppShell v-else />
</template>
```

- [ ] **Step 4: Implement responsive styling**

At desktop widths, use a 320px dark brand rail and a centered form with maximum width 420px.
At `max-width: 760px`, hide the rail, remove card-like outer decoration, and keep all fields at
least 44px high. Use existing neutral, green, blue, and amber tokens; do not add gradients or
decorative blobs.

- [ ] **Step 5: Verify GREEN and commit**

```powershell
pnpm test -- src/views/LoginView.test.ts src/router/routes.test.ts src/router/authGuard.test.ts src/App.test.ts
git add -- src/views/LoginView.vue src/views/LoginView.test.ts src/App.vue src/App.test.ts src/router src/styles/global.css
git commit -m "feat: add guarded responsive RuoYi login page"
```

## Task 7: Replace Manual Tokens with Account Session Controls

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.vue`
- Delete: `C:/Users/13211/Desktop/myproject/front/src/components/app/TokenDialog.vue`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/views/RuntimeView.vue`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/core/http.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/core/http.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/api/client.ts`

- [ ] **Step 1: Write the failing 401 callback test**

Extend `createApiClient` tests with an `onUnauthorized` spy. Return a 401 response and assert the
callback runs once before `ApiError` is thrown. Assert 403 and 500 do not invoke it.

- [ ] **Step 2: Run and verify RED**

```powershell
pnpm test -- src/core/http.test.ts
```

- [ ] **Step 3: Implement unauthorized handling**

Add `onUnauthorized?: () => void` to `ApiClientOptions`; call it when `response.status === 401`.
In `api/client.ts`, clear the auth session and redirect to `/login` with the current route as the
redirect query, unless already on login.

- [ ] **Step 4: Replace shell controls**

In `AppShell.vue`, remove `TokenDialog` and the “配置凭证” button. Add an Element Plus dropdown
showing `auth.username || '已登录用户'` and a logout item. Logout awaits `auth.logout()` and then
routes to `/login`.

In `RuntimeView.vue`, delete editable Token fields and save action. Replace them with read-only
rows for login user, token header, and session state.

- [ ] **Step 5: Verify and commit**

```powershell
pnpm test
pnpm typecheck
git add -- src/components/app src/views/RuntimeView.vue src/core/http.ts src/core/http.test.ts src/api/client.ts
git commit -m "feat: replace manual tokens with account sessions"
```

## Task 8: Documentation, Full Build, and Browser Verification

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/README.md`

- [ ] **Step 1: Update startup documentation**

Document this order:

1. Redis, Nacos, RuoYi system services, RuoYi auth, and RuoYi gateway on 8080.
2. AgentScope with `SERVER_PORT=8081` and the same RuoYi Redis settings.
3. Vue with `pnpm dev` on 5173.

Include the two proxy targets, captcha/encryption requirements, default tenant/client values,
and the instruction to rotate the sample RSA key pair outside local development.

- [ ] **Step 2: Run fresh automated verification**

In `front`:

```powershell
pnpm test
pnpm typecheck
pnpm build
```

Expected: all tests PASS, typecheck exits 0, and Vite creates `dist`.

In `agent-scope`:

```powershell
.\mvnw.cmd test
```

Expected: Maven exits 0 with no failed tests.

- [ ] **Step 3: Start services and verify the real flow**

Use the actual RuoYi gateway URL and a valid local account. Confirm:

- `/login` renders captcha and refreshes it.
- wrong captcha shows the RuoYi message and fetches a new captcha.
- valid login stores `access_token` and reaches `/chat`.
- `/api/chat` and `/api/interviews/current` receive `Authorization: Bearer <token>`.
- logout clears the browser session and returns to `/login`.
- a protected URL entered directly returns to itself after login.

- [ ] **Step 4: Verify responsive layout**

Use browser checks at desktop and 390x844. Confirm no horizontal overflow, no overlapping form
controls, captcha remains legible, and the mobile submit button fits within the viewport.

- [ ] **Step 5: Commit documentation**

```powershell
git add -- README.md
git commit -m "docs: document RuoYi login development flow"
```

## Completion Criteria

- RuoYi gateway remains on 8080 and AgentScope defaults to 8081.
- Frontend login calls `/auth/code`, encrypted `/auth/login`, and `/auth/logout` through the
  `/ruoyi-api` proxy.
- The returned `access_token` authorizes AgentScope chat and interview endpoints.
- No manual Token entry remains in the normal UI.
- Protected routes redirect through `/login` and preserve safe return paths.
- Automated tests, typecheck, production build, Maven tests, and desktop/mobile browser checks
  all pass with fresh evidence.
