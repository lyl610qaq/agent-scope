# WebSocket 回答逐字渲染实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在不改变后端 WebSocket 和 Ollama 流式协议的前提下，让聊天页面以自适应速度逐字展示模型回答。

**Architecture:** 新增一个无框架依赖的 `TypewriterRenderer` 浏览器组件，把 WebSocket 增量拆成 Unicode 字符并通过可注入调度器消费队列。`index.html` 只负责请求代次、WebSocket 生命周期和页面状态，收到 `done` 后等待渲染队列清空再关闭连接。

**Tech Stack:** 原生 JavaScript、WebSocket、Node.js 22 内置 `node:test`、Spring Boot 静态资源、Maven、浏览器自动化验证。

**Design:** `docs/superpowers/specs/2026-07-26-websocket-typewriter-rendering-design.md`

---

## 文件结构

- Create: `src/main/resources/static/typewriter-renderer.js`
  - 独立维护字符队列、25 毫秒调度、自适应批量、完成通知和取消状态。
- Create: `src/test/js/typewriter-renderer.test.cjs`
  - 使用假调度器验证逐字输出、Unicode、自适应批量、完成等待和重置。
- Create: `src/test/js/chat-page-typewriter-integration.test.cjs`
  - 验证页面加载渲染器，并把 `delta/done/error` 接到正确方法。
- Modify: `src/main/resources/static/index.html:262-395`
  - 加载渲染器，接入 WebSocket 消息，维护请求代次和最终状态。

除以上文件外，不修改当前工作区中的认证、工具配置、应用配置和后端流式实现。

### Task 1: 实现可测试的逐字渲染器

**Files:**
- Create: `src/test/js/typewriter-renderer.test.cjs`
- Create: `src/main/resources/static/typewriter-renderer.js`

- [ ] **Step 1: 编写渲染器失败测试**

创建 `src/test/js/typewriter-renderer.test.cjs`：

```javascript
const test = require("node:test");
const assert = require("node:assert/strict");
const {
    TypewriterRenderer
} = require("../../main/resources/static/typewriter-renderer.js");

function harness() {
    const callbacks = [];
    const appended = [];
    let finished = 0;

    const renderer = new TypewriterRenderer({
        append: (text) => appended.push(text),
        schedule: (callback) => {
            callbacks.push(callback);
            return callback;
        },
        cancelSchedule: (handle) => {
            const index = callbacks.indexOf(handle);
            if (index >= 0) {
                callbacks.splice(index, 1);
            }
        },
        intervalMs: 25
    });

    return {
        renderer,
        appended,
        finish: () => renderer.finish(() => finished++),
        finished: () => finished,
        pending: () => callbacks.length,
        runNext: () => {
            assert.ok(callbacks.length > 0, "expected a scheduled callback");
            callbacks.shift()();
        }
    };
}

test("renders a small Unicode delta one character per tick", () => {
    const state = harness();

    state.renderer.enqueue("你🙂好");
    state.runNext();
    assert.equal(state.appended.join(""), "你");
    state.runNext();
    assert.equal(state.appended.join(""), "你🙂");
    state.runNext();

    assert.equal(state.appended.join(""), "你🙂好");
    assert.equal(state.pending(), 0);
});

test("accelerates rendering when the queue is backlogged", () => {
    const medium = harness();

    medium.renderer.enqueue("a".repeat(21));
    medium.runNext();

    assert.equal(medium.appended.join(""), "aa");
    assert.equal(medium.pending(), 1);

    const large = harness();
    large.renderer.enqueue("b".repeat(81));
    large.runNext();

    assert.equal(large.appended.join(""), "bbbb");
    assert.equal(large.pending(), 1);
});

test("waits for the queue to drain before finishing", () => {
    const state = harness();

    state.renderer.enqueue("完成");
    state.finish();
    assert.equal(state.finished(), 0);
    state.runNext();
    assert.equal(state.finished(), 0);
    state.runNext();

    assert.equal(state.finished(), 1);
    assert.equal(state.pending(), 0);
});

test("reset cancels queued output from the previous request", () => {
    const state = harness();

    state.renderer.enqueue("旧回答");
    state.finish();
    state.renderer.reset();
    assert.equal(state.pending(), 0);
    assert.equal(state.finished(), 0);
    state.renderer.enqueue("新");
    state.runNext();

    assert.equal(state.appended.join(""), "新");
});
```

- [ ] **Step 2: 运行测试并确认因模块缺失而失败**

Run:

```powershell
node --test src/test/js/typewriter-renderer.test.cjs
```

Expected: FAIL，错误包含 `Cannot find module`，证明测试在生产实现创建前能够捕获缺失功能。

- [ ] **Step 3: 编写最小渲染器实现**

创建 `src/main/resources/static/typewriter-renderer.js`：

```javascript
(function (root, factory) {
    const api = factory();
    if (typeof module === "object" && module.exports) {
        module.exports = api;
    }
    if (root) {
        root.TypewriterRenderer = api.TypewriterRenderer;
    }
})(typeof window !== "undefined" ? window : globalThis, function () {
    class TypewriterRenderer {
        constructor(options) {
            if (!options || typeof options.append !== "function") {
                throw new TypeError("append must be a function");
            }
            this.append = options.append;
            this.schedule = options.schedule
                || ((callback, delay) => setTimeout(callback, delay));
            this.cancelSchedule = options.cancelSchedule
                || ((handle) => clearTimeout(handle));
            this.intervalMs = options.intervalMs || 25;
            this.queue = [];
            this.timer = null;
            this.onFinished = null;
            this.version = 0;
        }

        enqueue(content) {
            if (content == null || content === "") {
                return;
            }
            this.queue.push(...Array.from(String(content)));
            this.ensureScheduled();
        }

        finish(onFinished) {
            if (typeof onFinished !== "function") {
                throw new TypeError("onFinished must be a function");
            }
            this.onFinished = onFinished;
            if (this.queue.length === 0) {
                this.notifyFinished();
                return;
            }
            this.ensureScheduled();
        }

        reset() {
            this.version++;
            if (this.timer !== null) {
                this.cancelSchedule(this.timer);
            }
            this.timer = null;
            this.queue = [];
            this.onFinished = null;
        }

        ensureScheduled() {
            if (this.timer !== null || this.queue.length === 0) {
                return;
            }
            const scheduledVersion = this.version;
            this.timer = this.schedule(
                () => this.tick(scheduledVersion),
                this.intervalMs);
        }

        tick(scheduledVersion) {
            if (scheduledVersion !== this.version) {
                return;
            }
            this.timer = null;
            const batchSize = this.batchSize();
            const text = this.queue.splice(0, batchSize).join("");
            if (text) {
                this.append(text);
            }
            if (this.queue.length > 0) {
                this.ensureScheduled();
                return;
            }
            this.notifyFinished();
        }

        batchSize() {
            if (this.queue.length > 80) {
                return 4;
            }
            if (this.queue.length > 20) {
                return 2;
            }
            return 1;
        }

        notifyFinished() {
            if (this.onFinished === null) {
                return;
            }
            const callback = this.onFinished;
            this.onFinished = null;
            callback();
        }
    }

    return {TypewriterRenderer};
});
```

- [ ] **Step 4: 运行渲染器测试并确认通过**

Run:

```powershell
node --test src/test/js/typewriter-renderer.test.cjs
```

Expected: 4 tests PASS，0 tests FAIL。

- [ ] **Step 5: 提交渲染器及单元测试**

```powershell
git add -- src/main/resources/static/typewriter-renderer.js src/test/js/typewriter-renderer.test.cjs
git commit -m "feat: 增加前端逐字渲染器"
```

### Task 2: 接入聊天页面 WebSocket 生命周期

**Files:**
- Create: `src/test/js/chat-page-typewriter-integration.test.cjs`
- Modify: `src/main/resources/static/index.html:262-395`

- [ ] **Step 1: 编写页面接入失败测试**

创建 `src/test/js/chat-page-typewriter-integration.test.cjs`：

```javascript
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const html = fs.readFileSync(
    path.resolve(__dirname, "../../main/resources/static/index.html"),
    "utf8");

test("loads the typewriter renderer before the page script", () => {
    const rendererScript = html.indexOf(
        '<script src="/typewriter-renderer.js"></script>');
    const inlineScript = html.indexOf("<script>", rendererScript);

    assert.ok(rendererScript >= 0);
    assert.ok(inlineScript > rendererScript);
});

test("routes WebSocket lifecycle messages through the renderer", () => {
    assert.match(
        html,
        /typewriterRenderer\.enqueue\(payload\.content \|\| ""\)/);
    assert.match(html, /typewriterRenderer\.finish\(\(\) =>/);
    assert.match(html, /typewriterRenderer\.reset\(\)/);
    assert.doesNotMatch(
        html,
        /answerBox\.textContent \+= payload\.content/);
});
```

- [ ] **Step 2: 运行页面接入测试并确认失败**

Run:

```powershell
node --test src/test/js/chat-page-typewriter-integration.test.cjs
```

Expected: 2 tests FAIL，原因是页面尚未加载或调用 `TypewriterRenderer`。

- [ ] **Step 3: 在页面中加载和初始化渲染器**

在 `index.html` 原有内联 `<script>` 前增加：

```html
<script src="/typewriter-renderer.js"></script>
<script>
```

在 DOM 元素变量后增加：

```javascript
    const typewriterRenderer = new TypewriterRenderer({
        append: (content) => {
            answerBox.textContent += content;
        },
        intervalMs: 25
    });
```

在活动连接变量后增加请求代次：

```javascript
    let activeSocket = null;
    let requestGeneration = 0;
```

- [ ] **Step 4: 用渲染队列替换直接追加逻辑**

在 `sendPrompt()` 开始新请求时，关闭旧连接后执行：

```javascript
        const generation = ++requestGeneration;
        typewriterRenderer.reset();
```

创建 `socket` 后增加当前请求状态：

```javascript
        let serverDone = false;
        let requestFailed = false;
        const isCurrentRequest = () =>
            activeSocket === socket && requestGeneration === generation;
```

将 `socket.onmessage` 替换为：

```javascript
        socket.onmessage = (event) => {
            if (!isCurrentRequest()) {
                return;
            }
            const payload = JSON.parse(event.data);
            if (payload.type === "start") {
                answerBox.textContent = "";
                return;
            }
            if (payload.type === "delta") {
                typewriterRenderer.enqueue(payload.content || "");
                return;
            }
            if (payload.type === "error") {
                requestFailed = true;
                typewriterRenderer.reset();
                answerBox.textContent =
                    "请求失败：" + (payload.message || "未知错误");
                statusText.textContent = "失败";
                socket.close();
                return;
            }
            if (payload.type === "done") {
                serverDone = true;
                statusText.textContent = "正在完成...";
                typewriterRenderer.finish(() => {
                    if (!isCurrentRequest()) {
                        return;
                    }
                    statusText.textContent = "已完成";
                    socket.close();
                });
            }
        };
```

- [ ] **Step 5: 让错误和断线取消旧队列**

将 `socket.onerror` 和 `socket.onclose` 替换为：

```javascript
        socket.onerror = () => {
            if (!isCurrentRequest()) {
                return;
            }
            requestFailed = true;
            typewriterRenderer.reset();
            answerBox.textContent =
                "WebSocket 连接失败，请检查服务是否已启动。";
            statusText.textContent = "失败";
        };

        socket.onclose = () => {
            if (!isCurrentRequest()) {
                return;
            }
            if (!serverDone && !requestFailed) {
                typewriterRenderer.reset();
                statusText.textContent = "连接已断开";
            }
            sendButton.disabled = false;
            activeSocket = null;
        };
```

- [ ] **Step 6: 运行全部前端测试并确认通过**

Run:

```powershell
node --test `
  src/test/js/typewriter-renderer.test.cjs `
  src/test/js/chat-page-typewriter-integration.test.cjs
```

Expected: 6 tests PASS，0 tests FAIL。

- [ ] **Step 7: 提交页面接入和测试**

```powershell
git add -- src/main/resources/static/index.html src/test/js/chat-page-typewriter-integration.test.cjs
git commit -m "feat: 聊天页面逐字展示流式回答"
```

### Task 3: 回归与浏览器验收

**Files:**
- Verify: `src/main/resources/static/index.html`
- Verify: `src/main/resources/static/typewriter-renderer.js`
- Verify: `src/test/js/*.test.cjs`

- [ ] **Step 1: 运行前端测试**

Run:

```powershell
node --test `
  src/test/js/typewriter-renderer.test.cjs `
  src/test/js/chat-page-typewriter-integration.test.cjs
```

Expected: 6 tests PASS，0 tests FAIL。

- [ ] **Step 2: 运行聊天和 WebSocket 聚焦测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B `
  '-Dtest=ChatWebSocketHandlerTest,ChatWebSocketHandlerToolCallTest,StreamingAgentChatServiceTest,StreamingAgentChatServiceToolCallingTest' `
  test
```

Expected: Maven BUILD SUCCESS，相关测试全部通过。

- [ ] **Step 3: 运行完整 Maven 测试**

Run:

```powershell
$env:JAVA_HOME='C:\computerSoftware\jdk21'
.\mvnw.cmd -B test
```

Expected: Maven BUILD SUCCESS；需要外部 Redis 的集成测试可以按既有条件跳过，但不得出现失败。

- [ ] **Step 4: 启动并重新加载页面**

确保只运行一个应用实例，且 Redis 和 Ollama 已启动。使用当前 IDEA 配置启动后访问：

```text
http://127.0.0.1:8081/
```

浏览器重新加载页面，确认 `/api/config` 显示 `qwen3:8b`，鉴权状态与 IDEA 环境变量一致。

- [ ] **Step 5: 验证真实逐字输出**

在聊天输入框发送：

```text
请分三句话介绍 Java 虚拟机，并在每句话之间换行。
```

观察并确认：

- 回答区域在模型生成过程中连续增长，而不是等待完成后一次性出现。
- 小队列时能看到单字符追加。
- 大块响应积压时会加速，但字符顺序不变。
- 服务端发送 `done` 后，状态先显示“正在完成...”，队列清空后才显示“已完成”。
- 完整回答没有丢字、重字或乱码。
- 浏览器控制台没有 JavaScript 错误。

- [ ] **Step 6: 验证失败和重新请求状态**

在一次回答结束后再次发送不同问题，确认旧回答停止、回答区域清空且只显示新回答。停止应用后刷新并发送消息，确认页面显示 WebSocket 连接失败，发送按钮恢复可用，后台不再追加旧字符。

- [ ] **Step 7: 检查工作区范围**

Run:

```powershell
git status --short
git diff --stat
```

Expected: 本功能只涉及计划列出的四个文件；用户已有的 `application.properties`、工具配置和 `.codegraph/daemon.pid` 改动保持原样，未被暂存或覆盖。
