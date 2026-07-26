# RuoYi Authentication Toggle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the existing AgentScope authentication switch control both backend token validation and Vue login routing.

**Architecture:** AgentScope remains the single source of truth through the public `/api/config` response. The Vue app loads that response before installing its route guard; an explicit `authEnabled=false` enables anonymous navigation, while a missing or failed response keeps authentication required.

**Tech Stack:** Java 21, Spring Boot, JUnit 5, Vue 3, TypeScript, Pinia, Vue Router, Vitest, Vue Test Utils.

---

## File Map

### AgentScope

- Modify: `src/main/resources/application.properties` - keep the local fallback authentication mode disabled.
- Modify: `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java` - lock the disabled fallback in a regression test.
- Existing verification: `src/test/java/com/example/demoscope/config/auth/AuthenticationConfigTest.java` - prove conditional RuoYi/anonymous bean selection.
- Existing verification: `src/test/java/com/example/demoscope/biz/auth/CurrentUserProviderTest.java` - prove fixed anonymous identity behavior.

### Vue frontend

- Modify: `C:/Users/13211/Desktop/myproject/front/src/types/runtime.ts` - expose `authEnabled`.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.ts` - accept authentication mode.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.test.ts` - cover enabled, disabled, and secure fallback navigation.
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/installAuthGuard.ts` - load runtime configuration before registering the guard.
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/installAuthGuard.test.ts` - verify startup ordering and fallback behavior.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/index.ts` - leave router construction independent from stores.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/main.ts` - initialize Pinia, load runtime configuration, install the guard, then mount.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.vue` - replace account controls with an anonymous-mode indicator when authentication is disabled.
- Create: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.test.ts` - verify enabled and disabled shell states.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/views/RuntimeView.vue` - display whether authentication is enabled.
- Modify: `C:/Users/13211/Desktop/myproject/front/src/styles/global.css` - style the anonymous indicator.
- Modify: `C:/Users/13211/Desktop/myproject/front/README.md` - document the shared switch and secure failure behavior.

## Task 1: Lock the Backend Authentication Fallback

**Files:**
- Modify: `src/main/resources/application.properties`
- Modify: `src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java`

- [ ] **Step 1: Run the existing property test and verify RED**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ApplicationPropertiesTest#ruoyiLoginIsDirectAndOnlyTokenIdentityConfigRemains' test
```

Expected: FAIL because the test expects `${AGENTSCOPE_AUTH_ENABLED:true}` while the requested local fallback is already `${AGENTSCOPE_AUTH_ENABLED:false}`.

- [ ] **Step 2: Update the expected fallback**

Change the authentication assertion in `ApplicationPropertiesTest` to:

```java
assertEquals(
        "${AGENTSCOPE_AUTH_ENABLED:false}",
        properties.getProperty("agentscope.auth.enabled"));
```

Keep the current application property:

```properties
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:false}
```

- [ ] **Step 3: Verify backend authentication modes**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ApplicationPropertiesTest,AuthenticationConfigTest,CurrentUserProviderTest' test
```

Expected: PASS. Enabled contexts use `RuoyiCurrentUserProvider`; disabled contexts use `AnonymousCurrentUserProvider` without Sa-Token beans.

- [ ] **Step 4: Commit only authentication files**

```powershell
git add -- src/main/resources/application.properties src/test/java/com/example/demoscope/config/auth/ApplicationPropertiesTest.java
git commit -m "config: disable RuoYi auth for local fallback"
```

Do not stage `.codegraph/daemon.pid` or unrelated tool-calling changes.

## Task 2: Make Route Decisions Authentication-Mode Aware

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/src/types/runtime.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/authGuard.test.ts`

- [ ] **Step 1: Add failing disabled-mode guard tests**

Add:

```ts
it('allows protected routes when authentication is disabled', () => {
  expect(resolveAuthNavigation({
    name: 'interview-home',
    fullPath: '/interview',
    meta: { requiresAuth: true },
  }, false, false)).toBe(true)
})

it('skips the login page when authentication is disabled', () => {
  expect(resolveAuthNavigation({
    name: 'login',
    fullPath: '/login',
    meta: { layout: 'auth' },
  }, false, false)).toEqual({ path: '/chat' })
})

it('requires authentication when mode is not supplied', () => {
  expect(resolveAuthNavigation({
    name: 'chat',
    fullPath: '/chat',
    meta: { requiresAuth: true },
  }, false)).toEqual({ name: 'login', query: { redirect: '/chat' } })
})
```

- [ ] **Step 2: Run the guard tests and verify RED**

```powershell
pnpm exec vitest run src/router/authGuard.test.ts
```

Expected: FAIL because `resolveAuthNavigation` does not accept or apply the third argument.

- [ ] **Step 3: Implement the minimal route decision**

Add `authEnabled` to `RuntimeConfig`:

```ts
export interface RuntimeConfig {
  modelName: string
  baseUrl: string
  apiKeyConfigured: boolean
  authEnabled: boolean
  knowledge: RetrievalConfig
  longTermMemory: RetrievalConfig
  ruoyiAuth: {
    tokenHeaderName: string
  }
}
```

Change the guard to:

```ts
export function resolveAuthNavigation(
  to: Pick<RouteLocationNormalized, 'name' | 'fullPath' | 'meta'>,
  hasToken: boolean,
  authRequired = true,
): true | RouteLocationRaw {
  if (!authRequired) {
    return to.name === 'login' ? { path: '/chat' } : true
  }
  if (to.name === 'login' && hasToken) return { path: '/chat' }
  if (to.meta.requiresAuth === true && !hasToken) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  return true
}
```

- [ ] **Step 4: Verify GREEN**

```powershell
pnpm exec vitest run src/router/authGuard.test.ts
```

Expected: all guard tests PASS.

- [ ] **Step 5: Commit the pure navigation change**

```powershell
git add -- src/types/runtime.ts src/router/authGuard.ts src/router/authGuard.test.ts
git commit -m "feat: make navigation respect backend auth mode"
```

## Task 3: Load Runtime Configuration Before Installing the Guard

**Files:**
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/installAuthGuard.ts`
- Create: `C:/Users/13211/Desktop/myproject/front/src/router/installAuthGuard.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/router/index.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/main.ts`

- [ ] **Step 1: Write failing installer tests**

Create tests around this public API:

```ts
export async function installAuthGuard(
  router: Pick<Router, 'beforeEach'>,
  loadRuntime: () => Promise<RuntimeConfig | null>,
  hasToken: () => boolean,
): Promise<void>
```

Use these helpers:

```ts
import type {
  NavigationGuard,
  RouteLocationNormalized,
  Router,
} from 'vue-router'
import type { RuntimeConfig } from '@/types/runtime'

function runtimeConfig(authEnabled: boolean): RuntimeConfig {
  const retrieval = { vectorTopK: 10, finalTopN: 3, minScore: 0.5 }
  return {
    modelName: 'test-model',
    baseUrl: 'http://localhost',
    apiKeyConfigured: false,
    authEnabled,
    knowledge: retrieval,
    longTermMemory: retrieval,
    ruoyiAuth: { tokenHeaderName: 'Authorization' },
  }
}

function protectedRoute(path: string): RouteLocationNormalized {
  return {
    name: 'chat',
    fullPath: path,
    meta: { requiresAuth: true },
  } as RouteLocationNormalized
}
```

The tests must assert:

```ts
it('waits for runtime config before registering the guard', async () => {
  let resolveRuntime!: (value: RuntimeConfig) => void
  const beforeEach = vi.fn()
  const installing = installAuthGuard(
    { beforeEach } as Pick<Router, 'beforeEach'>,
    () => new Promise((resolve) => { resolveRuntime = resolve }),
    () => false,
  )

  expect(beforeEach).not.toHaveBeenCalled()
  resolveRuntime(runtimeConfig({ authEnabled: false }))
  await installing
  expect(beforeEach).toHaveBeenCalledOnce()
})

it('fails closed when runtime config cannot be loaded', async () => {
  let guard!: NavigationGuard
  await installAuthGuard(
    {
      beforeEach: vi.fn((value) => {
        guard = value
        return () => undefined
      }),
    } as Pick<Router, 'beforeEach'>,
    async () => null,
    () => false,
  )

  expect(await guard(protectedRoute('/chat'), {} as RouteLocationNormalized))
    .toEqual({ name: 'login', query: { redirect: '/chat' } })
})
```

Include a disabled-mode case that captures the registered guard and expects a protected route to return `true`.

- [ ] **Step 2: Run the installer tests and verify RED**

```powershell
pnpm exec vitest run src/router/installAuthGuard.test.ts
```

Expected: FAIL because `installAuthGuard.ts` does not exist.

- [ ] **Step 3: Implement the installer**

```ts
import type { Router } from 'vue-router'
import type { RuntimeConfig } from '@/types/runtime'
import { resolveAuthNavigation } from './authGuard'

export async function installAuthGuard(
  router: Pick<Router, 'beforeEach'>,
  loadRuntime: () => Promise<RuntimeConfig | null>,
  hasToken: () => boolean,
): Promise<void> {
  const runtime = await loadRuntime()
  const authRequired = runtime?.authEnabled !== false
  router.beforeEach((to) =>
    resolveAuthNavigation(to, hasToken(), authRequired))
}
```

- [ ] **Step 4: Move guard installation into bootstrap**

Remove store imports and `router.beforeEach` from `src/router/index.ts`.

Use one Pinia instance and wait before installing Router:

```ts
const app = createApp(App)
const pinia = createPinia()

async function bootstrap() {
  app.use(pinia)
  const runtime = useRuntimeStore(pinia)
  const auth = useAuthStore(pinia)
  await installAuthGuard(router, () => runtime.load(), () => auth.hasToken)
  app.use(router)
  app.use(ElementPlus)
  app.mount('#app')
}

void bootstrap()
```

- [ ] **Step 5: Verify installer, guard, and type checking**

```powershell
pnpm exec vitest run src/router/installAuthGuard.test.ts src/router/authGuard.test.ts
pnpm typecheck
```

Expected: tests PASS and TypeScript exits 0.

- [ ] **Step 6: Commit bootstrap integration**

```powershell
git add -- src/router/installAuthGuard.ts src/router/installAuthGuard.test.ts src/router/index.ts src/main.ts
git commit -m "feat: bootstrap routing from backend auth config"
```

## Task 4: Present Anonymous Mode in the Workspace

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.vue`
- Create: `C:/Users/13211/Desktop/myproject/front/src/components/app/AppShell.test.ts`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/views/RuntimeView.vue`
- Modify: `C:/Users/13211/Desktop/myproject/front/src/styles/global.css`

- [ ] **Step 1: Write failing shell-state tests**

Create the test with explicit store and router mocks:

```ts
import { shallowMount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const state = vi.hoisted(() => ({
  authEnabled: true,
  load: vi.fn(),
  logout: vi.fn(),
  replace: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ meta: { title: '记忆聊天' } }),
  useRouter: () => ({ replace: state.replace }),
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({
    hasToken: false,
    username: '',
    logout: state.logout,
  }),
}))

vi.mock('@/stores/runtime', () => ({
  useRuntimeStore: () => ({
    loading: false,
    error: '',
    isReady: true,
    load: state.load,
    get config() {
      return {
        authEnabled: state.authEnabled,
        modelName: 'test-model',
      }
    },
  }),
}))

import AppShell from './AppShell.vue'

function mountShell() {
  return shallowMount(AppShell, {
    global: {
      renderStubDefaultSlot: true,
      stubs: {
        RouterLink: true,
        RouterView: true,
        ElDropdown: { template: '<div><slot /></div>' },
        ElDropdownMenu: { template: '<div><slot /></div>' },
        ElDropdownItem: { template: '<div><slot /></div>' },
      },
    },
  })
}

beforeEach(() => {
  state.authEnabled = true
  state.load.mockReset()
  state.logout.mockReset()
  state.replace.mockReset()
})

it('shows anonymous mode without logout controls when auth is disabled', () => {
  state.authEnabled = false
  const wrapper = mountShell()

  expect(wrapper.get('[data-test="anonymous-session"]').text())
    .toContain('匿名模式')
  expect(wrapper.find('[data-test="account-menu"]').exists()).toBe(false)
})

it('keeps the account menu when auth is enabled', () => {
  state.authEnabled = true
  const wrapper = mountShell()

  expect(wrapper.get('[data-test="account-menu"]').exists()).toBe(true)
  expect(wrapper.find('[data-test="anonymous-session"]').exists()).toBe(false)
})
```

- [ ] **Step 2: Run the shell test and verify RED**

```powershell
pnpm exec vitest run src/components/app/AppShell.test.ts
```

Expected: FAIL because neither stable selector nor anonymous state exists.

- [ ] **Step 3: Implement the shell state**

Add:

```ts
const authEnabled = computed(() => runtime.config?.authEnabled !== false)
```

Use:

```vue
<div
  v-if="!authEnabled"
  class="anonymous-session"
  data-test="anonymous-session"
>
  <ShieldOff :size="16" />
  <span>匿名模式</span>
</div>
<el-dropdown
  v-else
  data-test="account-menu"
  trigger="click"
  @command="handleAccountCommand"
>
  <!-- keep the existing account trigger and logout menu -->
</el-dropdown>
```

In `RuntimeView.vue`, render `鉴权已关闭` when
`runtime.config?.authEnabled === false`; otherwise preserve the current token
session status.

- [ ] **Step 4: Add restrained indicator styling**

```css
.anonymous-session {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 40px;
  padding: 0 11px;
  color: #7a4b10;
  background: #fff8e8;
  border: 1px solid #e7c879;
  border-radius: 6px;
  font-size: 13px;
  font-weight: 700;
}
```

- [ ] **Step 5: Verify GREEN**

```powershell
pnpm exec vitest run src/components/app/AppShell.test.ts
pnpm typecheck
```

Expected: shell tests PASS and TypeScript exits 0.

- [ ] **Step 6: Commit the workspace state**

```powershell
git add -- src/components/app/AppShell.vue src/components/app/AppShell.test.ts src/views/RuntimeView.vue src/styles/global.css
git commit -m "feat: show anonymous workspace mode"
```

## Task 5: Documentation and End-to-End Verification

**Files:**
- Modify: `C:/Users/13211/Desktop/myproject/front/README.md`

- [ ] **Step 1: Document the shared switch**

Add:

```markdown
## Authentication mode

AgentScope is the single source of truth:

- `AGENTSCOPE_AUTH_ENABLED=true` requires RuoYi login and Sa-Token validation.
- `AGENTSCOPE_AUTH_ENABLED=false` uses
  `AGENTSCOPE_AUTH_ANONYMOUS_USER_ID` and the Vue app skips `/login`.
- If `/api/config` cannot be loaded, the Vue app requires login by default.
```

- [ ] **Step 2: Run fresh frontend verification**

```powershell
pnpm test
pnpm typecheck
pnpm build
```

Expected: all tests PASS, type checking exits 0, and Vite writes `dist`.

- [ ] **Step 3: Run backend authentication verification**

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
& 'C:\computerSoftware\maven\apache-maven-3.9.12\bin\mvn.cmd' -B '-Dtest=ApplicationPropertiesTest,AuthenticationConfigTest,CurrentUserProviderTest,AgentChatRuoyiAuthTest' test
```

Expected: all selected authentication tests PASS.

- [ ] **Step 4: Verify both browser modes**

With `AGENTSCOPE_AUTH_ENABLED=false`, confirm:

- `/interview` opens without redirecting to `/login`;
- the top bar shows `匿名模式`;
- chat and interview requests succeed without `Authorization`.

With `AGENTSCOPE_AUTH_ENABLED=true`, confirm:

- `/interview` redirects to `/login?redirect=/interview`;
- successful RuoYi login restores the protected route;
- logout returns to `/login`.

At desktop and `390x844`, confirm no overflow or control overlap.

- [ ] **Step 5: Commit documentation**

```powershell
git add -- README.md
git commit -m "docs: explain shared authentication mode"
```

## Completion Criteria

- Backend `authEnabled=false` uses the configured anonymous user ID and does not create Sa-Token authentication beans.
- Frontend consumes `authEnabled` from `/api/config` before route navigation.
- Disabled authentication skips login and removes logout controls.
- Missing runtime configuration fails closed and keeps login required.
- Enabled authentication preserves the current direct RuoYi login flow.
- Backend targeted tests, frontend tests, type checking, production build, and desktop/mobile browser checks pass.
