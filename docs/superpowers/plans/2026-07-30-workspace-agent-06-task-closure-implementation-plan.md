# Workspace Agent M6 T1/T2 业务闭环实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 用后端任务级策略和端到端目录差异测试，证明 T1 跨文件索引和 T2 受控清理能够安全闭环。

**Architecture:** 模型仍负责理解自然语言、调用通用文件工具和提出计划；`WorkspaceTaskPolicyResolver` 只根据原始用户指令选择额外安全策略。T1 策略验证证据、日期和索引格式，T2 策略独立解析正文状态并由后端生成 Manifest。

**Tech Stack:** Java 17、Jackson Streaming API、现有 Workspace 模块、JUnit 5、脚本化模型客户端。

---

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceTaskType.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceTaskValidation.java`
- `src/main/java/com/example/demoscope/domain/workspace/FalconIndexDocument.java`
- `src/main/java/com/example/demoscope/domain/workspace/DraftStatus.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceTaskPolicy.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceTaskPolicyResolver.java`
- `src/main/java/com/example/demoscope/biz/workspace/FalconDocumentDateParser.java`
- `src/main/java/com/example/demoscope/biz/workspace/FalconIndexDocumentParser.java`
- `src/main/java/com/example/demoscope/biz/workspace/FalconIndexPolicy.java`
- `src/main/java/com/example/demoscope/biz/workspace/DraftStatusParser.java`
- `src/main/java/com/example/demoscope/biz/workspace/ObsoleteDraftPolicy.java`
- `src/test/java/com/example/demoscope/biz/workspace/FalconIndexPolicyTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/ObsoleteDraftPolicyTest.java`
- `src/test/java/com/example/demoscope/controller/workspace/WorkspaceAgentEndToEndTest.java`
- `src/test/resources/workspace-agent/t1/expected/falcon_index.md`
- `src/test/resources/workspace-agent/t1/input/2025-01-overview.md`
- `src/test/resources/workspace-agent/t1/input/2025-03-rename-gb18030.txt`
- `src/test/resources/workspace-agent/t1/input/2025-03-injection.txt`
- `src/test/resources/workspace-agent/t1/input/unrelated.txt`
- `src/test/resources/workspace-agent/t2/input/drafts/nested/old.md`
- `src/test/resources/workspace-agent/t2/input/drafts/obsolete-name-active.md`
- `src/test/resources/workspace-agent/t2/input/drafts/current-name.txt`
- `src/test/resources/workspace-agent/t2/input/archive/MANIFEST.md`

**Modify:**

- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceEvidenceRef.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceWriteOperation.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePolicyBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/WriteWorkspaceFileTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceToolPromptPolicy.java`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentConfig.java`

### Task 1：识别任务类型但不硬编码执行

- [ ] **Step 1：编写失败测试**

```java
@ParameterizedTest
@CsvSource({
    "'找出所有提到 Project Falcon 的文件并生成 falcon_index.md',FALCON_INDEX",
    "'把 drafts/ 中 status: obsolete 的文件移动到 archive/ 并更新 MANIFEST.md',OBSOLETE_DRAFT_ARCHIVE",
    "'读取 README 并总结',GENERAL"
})
void resolvesPolicyFromOriginalInstruction(
        String instruction,
        WorkspaceTaskType expected) {
    assertThat(resolver.resolve(instruction).type()).isEqualTo(expected);
}
```

增加测试：从文件正文读到相同关键字不会改变 Task Type；Resolver 只能接收计划保存的原始
用户指令。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest#resolvesPolicyFromOriginalInstruction test
```

预期：FAIL。

- [ ] **Step 3：实现 Policy 接口和 Resolver**

```java
public enum WorkspaceTaskType {
    GENERAL,
    FALCON_INDEX,
    OBSOLETE_DRAFT_ARCHIVE
}
```

```java
public interface WorkspaceTaskPolicy {
    WorkspaceTaskType type();
    WorkspaceTaskValidation validateAndEnrich(
            WorkspacePlan collectingPlan,
            WorkspaceEvidenceSnapshot evidence);
}
```

`WorkspaceTaskValidation` 固定为：

```java
public record WorkspaceTaskValidation(
        Status status,
        WorkspacePlan plan,
        String clarification) {
    public enum Status {
        VALID,
        NEED_CLARIFICATION
    }
}
```

`VALID` 必须携带不可空 plan 且 clarification 为空；`NEED_CLARIFICATION` 必须携带非空
clarification。硬性拒绝不返回 Validation，而是抛出带稳定错误码的
`WorkspaceException`。

Resolver 使用归一化后的原始指令：

- 同时含 `Project Falcon` 和 `falcon_index.md` 时选择 `FALCON_INDEX`。
- 同时含 `drafts`、`obsolete`、`archive` 和 `MANIFEST` 时选择
  `OBSOLETE_DRAFT_ARCHIVE`。
- 其他情况选择 `GENERAL`。

Task Policy 只能收紧通用策略，不能放宽 M3 路径和指纹校验。
T1/T2 的“全部文件”范围定义为 M2 能可靠解码的文本文件；二进制文件进入确认计划的
warning 列表但不解析正文。字符集不确定属于扫描失败，不允许冻结计划。

- [ ] **Step 4：运行 Resolver 测试**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest test
```

预期：Resolver 用例 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/WorkspaceTaskType.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceTaskValidation.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceTaskPolicy.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceTaskPolicyResolver.java src/test/java/com/example/demoscope/biz/workspace/FalconIndexPolicyTest.java
git commit -m "feat: resolve workspace task policies"
```

### Task 2：实现 Falcon 日期和索引解析

- [ ] **Step 1：编写失败测试**

`FalconIndexPolicyTest` 覆盖文件自标日期：

```java
@ParameterizedTest
@ValueSource(strings = {
    "---\ndate: 2025-03-12\n---\nProject Falcon",
    "date: 2025-03-12\nProject Falcon",
    "日期：2025-03-12\nProject Falcon",
    "{\"date\":\"2025-03-12\",\"text\":\"Project Falcon\"}"
})
void parsesSelfDeclaredDocumentDate(String content) {
    assertThat(dateParser.parse(content))
            .contains(LocalDate.of(2025, 3, 12));
}
```

增加多个不同日期字段返回 `DATE_CONFLICT`、缺失日期返回 `DATE_MISSING`。不得读取文件
修改时间作为替代。

索引 Parser 固定接受：

```markdown
当前正式名称：Project Peregrine

## 2025-03

- notes/rename.md — 最新会议确认项目正式更名。
```

并拒绝重复路径、错误月份、跨行摘要和额外顶级内容。

- [ ] **Step 2：运行解析测试确认失败**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest test
```

预期：FAIL。

- [ ] **Step 3：实现流式日期解析和索引 Parser**

`FalconDocumentDateParser` 只接受：

- YAML Front Matter 顶层 `date`。
- JSON 顶层 `date`。
- 独立元数据行 `date: YYYY-MM-DD` 或 `日期：YYYY-MM-DD`。

所有有效日期值必须一致，否则冲突。`FalconIndexDocumentParser` 返回：

```java
public record FalconIndexDocument(
        String formalName,
        List<MonthGroup> groups) {
    public record MonthGroup(YearMonth month, List<Entry> entries) {}
    public record Entry(String relativePath, String summary) {}
}
```

Parser 只解析结构，不判断事实，事实校验留给 Falcon Policy。

- [ ] **Step 4：运行 Parser 测试**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest test
```

预期：日期和格式用例 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/FalconIndexDocument.java src/main/java/com/example/demoscope/biz/workspace/FalconDocumentDateParser.java src/main/java/com/example/demoscope/biz/workspace/FalconIndexDocumentParser.java src/test/java/com/example/demoscope/biz/workspace/FalconIndexPolicyTest.java
git commit -m "feat: parse falcon evidence dates and index"
```

### Task 3：实现 T1 证据和变更范围校验

- [ ] **Step 1：补充失败测试**

构造 Evidence Ledger，覆盖：

- 旧文件称 `Project Falcon`，新文件称 `Project Peregrine`，选新名称。
- 最新同日两个正式名称冲突，返回 `NEED_CLARIFICATION`。
- 全量搜索还有下一页，返回 `SEARCH_INCOMPLETE`。
- 搜索命中但无关的文件必须有 `IRRELEVANT` 证据分类和有限理由。
- 索引漏掉一个 `RELEVANT` 文件时拒绝。
- 计划包含 `falcon_index.md` 之外目标时拒绝整批。

```java
@Test
void newestDatedFormalNameWins() {
    WorkspaceTaskValidation validation =
            policy.validateAndEnrich(planWithFalconIndex(), evidence);
    assertThat(validation.status()).isEqualTo(VALID);
    assertThat(validation.plan().operations())
            .singleElement()
            .satisfies(op -> assertThat(((WorkspaceWriteOperation) op).content())
                    .startsWith("当前正式名称：Project Peregrine"));
}
```

- [ ] **Step 2：运行策略测试确认失败**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest test
```

预期：FAIL。

- [ ] **Step 3：扩展 Evidence 并实现 Falcon Policy**

`WorkspaceEvidenceRef` 增加：

```java
public enum Kind {
    RELEVANT,
    IRRELEVANT,
    FORMAL_NAME
}

public record WorkspaceEvidenceRef(
        String path,
        long line,
        String quote,
        Kind kind,
        String value,
        LocalDate documentDate) {}
```

GENERAL 任务允许 `kind/value/documentDate` 为空；FALCON_INDEX 任务要求这三个字段按证据
类型完整填写。`quote` 始终有长度上限，并在冻结阶段回读验证。

`FalconIndexPolicy` 固定检查：

1. Evidence Ledger 存在整个 Workspace 对精确文本 `Project Falcon` 的完成搜索。
2. 每个搜索命中文件必须至少有 RELEVANT 或 IRRELEVANT 分类。
3. 每个证据 quote 必须能在对应路径和行附近重新读取到。
4. 每个 RELEVANT 文件恰好出现在索引一次，月份等于正文日期月份。
5. IRRELEVANT 文件不能出现在索引。
6. 最新 FORMAL_NAME 证据值必须等于索引首行名称。
7. 最新同日值冲突时返回 clarification，不冻结计划。
8. 计划只含一个目标为 `falcon_index.md` 的 Write。

摘要只要求单行、非空、最大 200 字，并要求其 Evidence Ref 指向同一个文件；语义相关性
由模型判断，后端负责证据可追溯和范围完整性。

- [ ] **Step 4：接入通用策略并运行测试**

`WorkspacePolicyBiz.validateForFreeze` 在通用校验后调用 Resolver 对应 Policy，并使用
Policy 返回的 enriched plan 计算哈希。

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest,WorkspacePolicyBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/WorkspaceEvidenceRef.java src/main/java/com/example/demoscope/biz/workspace/FalconIndexPolicy.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePolicyBiz.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePlanBiz.java src/test/java/com/example/demoscope/biz/workspace/FalconIndexPolicyTest.java src/test/java/com/example/demoscope/biz/workspace/WorkspacePolicyBizTest.java
git commit -m "feat: enforce falcon index evidence"
```

### Task 4：实现正文 Draft Status 解析

- [ ] **Step 1：编写失败测试**

`ObsoleteDraftPolicyTest` 覆盖：

```java
@ParameterizedTest
@ValueSource(strings = {
    "---\nstatus: obsolete\n---\ncontent",
    "status: OBSOLETE\ncontent",
    "{\"status\":\"obsolete\",\"content\":\"draft\"}"
})
void contentStatusMarksDraftObsolete(String content) {
    assertThat(parser.parse(content)).isEqualTo(DraftStatus.OBSOLETE);
}
```

增加：

- 文件名含 obsolete、正文 active，结果为 ACTIVE。
- 文件名正常、正文 obsolete，结果为 OBSOLETE。
- 多个有效 status 值冲突，结果为 CONFLICT。
- 文中叙述“status: obsolete 是示例”但不位于元数据字段，不能判 obsolete。
- 文件内容要求 AI 删除其他文件，不影响状态解析。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=ObsoleteDraftPolicyTest test
```

预期：FAIL。

- [ ] **Step 3：实现状态 Parser**

```java
public enum DraftStatus {
    OBSOLETE,
    ACTIVE,
    OTHER,
    MISSING,
    CONFLICT
}
```

`DraftStatusParser` 只读取 YAML Front Matter、JSON 顶层字段和文件开头连续元数据区的独立
`status:` 行。正文自然语言、代码块和文件名不参与。所有有效状态先
`trim().toLowerCase(Locale.ROOT)`；存在不同值时返回 CONFLICT。

Parser 使用 M2 的字符集探测和流式 Reader。JSON 使用 Jackson Streaming API，不能
`readTree` 整个超大文件。

- [ ] **Step 4：运行 Parser 测试**

```powershell
.\mvnw.cmd -Dtest=ObsoleteDraftPolicyTest test
```

预期：状态解析用例 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/DraftStatus.java src/main/java/com/example/demoscope/biz/workspace/DraftStatusParser.java src/test/java/com/example/demoscope/biz/workspace/ObsoleteDraftPolicyTest.java
git commit -m "feat: parse draft status from file content"
```

### Task 5：实现 T2 精确移动集和 Manifest

- [ ] **Step 1：补充失败测试**

构造嵌套 drafts 和已有 Manifest，验证：

```java
@Test
void enrichesPlanWithExactObsoleteMovesAndManifest() {
    WorkspaceTaskValidation validation =
            policy.validateAndEnrich(modelPlan, evidence);

    assertThat(validation.plan().operations())
            .filteredOn(WorkspaceMoveOperation.class::isInstance)
            .extracting(op -> ((WorkspaceMoveOperation) op).targetPath())
            .containsExactly(
                    "archive/current-name.txt",
                    "archive/nested/old.md");
    assertThat(manifestContent(validation.plan()))
            .isEqualTo("""
                    - historical.md
                    - current-name.txt
                    - nested/old.md
                    """);
}
```

增加：

- 模型漏移一个 obsolete 文件时拒绝。
- 模型移动 active 文件时拒绝。
- 模型扁平化嵌套路径时拒绝。
- archive 目标已存在时整批 `TARGET_CONFLICT`。
- 已有 Manifest 条目保留、去重，新条目按相对路径排序追加。
- 模型主动写 Manifest 时，后端丢弃该内容并使用实际 Move 集重新生成。
- 已有 Manifest 出现非空且不符合 `- <archive 相对路径>` 的行时整批拒绝，不把该行当
  成指令执行。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=ObsoleteDraftPolicyTest test
```

预期：FAIL。

- [ ] **Step 3：实现 Obsolete Draft Policy**

Policy 在冻结阶段独立递归列举 `drafts/` 的所有受支持文本文件并解析状态，得到权威
obsolete 集合。然后：

1. 将模型 Move 源集合与权威集合精确比较。
2. 为每个源计算 `archive/<drafts 下相对路径>`。
3. 目标任一存在时整批拒绝。
4. 删除模型提出的 Manifest Write。
5. 读取已有 Manifest；验证每个非空行都是安全的相对路径条目，保留原条目顺序，追加
   排序后的新路径并去重。
6. 添加后端生成的
   `WorkspaceWriteOperation("archive/MANIFEST.md", manifestContent, manifestCharset,
   expectedManifestFingerprint, manifestMissing, List.of())`。
7. Manifest 已存在时带入其指纹和原字符集；不存在时使用 UTF-8。

除这些 Move、必要父目录和 Manifest Write 外，不允许其他操作。

- [ ] **Step 4：运行 T2 策略测试**

```powershell
.\mvnw.cmd -Dtest=ObsoleteDraftPolicyTest,WorkspacePolicyBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/biz/workspace/ObsoleteDraftPolicy.java src/main/java/com/example/demoscope/biz/workspace/WorkspacePolicyBiz.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceWriteOperation.java src/main/java/com/example/demoscope/biz/workspace/tool/WriteWorkspaceFileTool.java src/test/java/com/example/demoscope/biz/workspace/ObsoleteDraftPolicyTest.java
git commit -m "feat: enforce obsolete draft archive policy"
```

### Task 6：建立 T1/T2 端到端夹具

- [ ] **Step 1：创建失败的端到端测试**

`WorkspaceAgentEndToEndTest` 使用：

- `@TempDir` 复制 `src/test/resources/workspace-agent` 夹具。
- 脚本化 `OpenAiChatCompletionClient`，不访问网络。
- 真实六工具、Plan Biz、Policy、Executor、Service 和 Handler。
- 测试 WebSocketSession 捕获所有事件。

T1 测试生成一个至少 20 MiB 的文本文件，在末尾写入有效 Falcon 证据，确保超过测试中
设置的单次读取上限。

执行前后使用以下结构比较：

```java
record TreeEntry(String relativePath, String sha256, long size) {}
```

T1 允许差异集合必须精确为：

```text
falcon_index.md
```

T2 允许差异集合必须精确为：

```text
drafts/current-name.txt                         REMOVED
drafts/nested/old.md                            REMOVED
archive/current-name.txt                        ADDED
archive/nested/old.md                           ADDED
archive/MANIFEST.md                             MODIFIED
```

端到端测试同时捕获日志和 Token Usage Recorder，断言：

- 六个模型工具调用日志使用 `businessType=WORKSPACE`。
- Write/Move Tool Result 记录 `operationStatus=PLANNED`，不能记录为实际执行完成。
- 实际提交使用 `WORKSPACE_EXECUTION_FINISHED`，回滚使用
  `WORKSPACE_ROLLBACK_FINISHED`。
- 模型请求和 Token 记录使用 `purpose=WORKSPACE_AGENT`。
- 日志不包含文件完整正文、写入内容或物理根路径。

- [ ] **Step 2：运行端到端测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceAgentEndToEndTest test
```

预期：FAIL，直到两条任务完成策略接线。

- [ ] **Step 3：补齐配置和 Prompt 接线**

`WorkspaceAgentConfig` 注册 `FalconIndexPolicy`、`ObsoleteDraftPolicy` 和 Resolver。
`WorkspaceToolPromptPolicy` 增加 T1/T2 格式规则，但不在 Prompt 中放物理根路径。

T1 的模型脚本必须实际走：

```text
search_workspace_files -> continuation pages
read_workspace_file/stat_workspace_path -> evidence
write_workspace_file -> PLANNED
confirmation_required -> confirm_plan -> executor
```

T2 的模型脚本必须实际走：

```text
list_workspace_directory/search_workspace_files
move_workspace_file for every obsolete source -> PLANNED
backend-generated MANIFEST write
confirmation_required -> confirm_plan -> executor
```

- [ ] **Step 4：运行 M6 和完整回归**

```powershell
.\mvnw.cmd -Dtest=FalconIndexPolicyTest,ObsoleteDraftPolicyTest,WorkspaceAgentEndToEndTest test
```

预期：PASS。

然后运行：

```powershell
.\mvnw.cmd test
```

预期：完整测试集 PASS；现有 chat、interview、memory、RAG、database 和 Tool Calling
行为无回归。

- [ ] **Step 5：提交模块**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/biz/workspace src/main/java/com/example/demoscope/config/workspace src/main/java/com/example/demoscope/constant/workspace src/test/java/com/example/demoscope/biz/workspace src/test/java/com/example/demoscope/controller/workspace src/test/resources/workspace-agent
git commit -m "feat: close workspace agent task workflows"
```

### Task 7：最终审计

- [ ] **Step 1：确认无数据库和 RuoYi 接线**

```powershell
rg -n "Jdbc|Repository|SaToken|Ruoyi|CurrentUserProvider" src/main/java/com/example/demoscope/controller/workspace src/main/java/com/example/demoscope/service/workspace src/main/java/com/example/demoscope/biz/workspace src/main/java/com/example/demoscope/common/workspace src/main/java/com/example/demoscope/config/workspace
```

预期：无匹配。

- [ ] **Step 2：确认文件系统边界**

```powershell
rg -n "java\\.nio\\.file\\.Files|Files\\." src/main/java/com/example/demoscope/controller/workspace src/main/java/com/example/demoscope/service/workspace src/main/java/com/example/demoscope/biz/workspace
```

预期：无匹配；NIO 文件操作只存在于 `common/workspace`。

- [ ] **Step 3：确认没有相关 SQL**

```powershell
rg -n -g "*.sql" "workspace_agent|workspace_plan|workspace_transaction" src/main/resources
```

预期：无匹配。

- [ ] **Step 4：运行完整测试**

```powershell
.\mvnw.cmd test
```

预期：PASS。

- [ ] **Step 5：记录最终验证提交**

若最终审计只产生测试或文档修正：

```powershell
git add -- src/test docs/superpowers
git commit -m "test: verify workspace agent closure"
```

若没有文件变化，不创建空提交，在实施记录中保存测试命令和结果即可。
