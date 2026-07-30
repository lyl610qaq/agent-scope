# Workspace Agent M2 流式读取与只读工具实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 提供不整文件加载、可分页续查、字符集不按扩展名限制的四个 Workspace 只读工具。

**Architecture:** `WorkspaceReadBiz` 通过 M1 的 Gateway 访问文件。读取和搜索会话保存在有 TTL 的内存 Cursor Store 中，随机 UUID 游标只代表服务端状态，客户端不能伪造路径或偏移。所有正文结果带 `UNTRUSTED_FILE_DATA` 标记。

**Tech Stack:** Java NIO、ICU4J 78.3、Jackson、现有 `FunctionTool` API、JUnit 5。

---

## 文件结构

**Create:**

- `src/main/java/com/example/demoscope/constant/workspace/WorkspaceToolNames.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceTextMetadata.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceDirectoryPage.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceSearchPage.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceSearchMatch.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceReadChunk.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspacePathStat.java`
- `src/main/java/com/example/demoscope/domain/workspace/WorkspaceReadRequests.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceCharsetDetector.java`
- `src/main/java/com/example/demoscope/common/workspace/WorkspaceStreamingSearch.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceCursorStore.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadOperations.java`
- `src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadBiz.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/ListWorkspaceDirectoryTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/SearchWorkspaceFilesTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/ReadWorkspaceFileTool.java`
- `src/main/java/com/example/demoscope/biz/workspace/tool/StatWorkspacePathTool.java`
- `src/test/java/com/example/demoscope/common/workspace/WorkspaceCharsetDetectorTest.java`
- `src/test/java/com/example/demoscope/common/workspace/WorkspaceStreamingSearchTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/WorkspaceReadBizTest.java`
- `src/test/java/com/example/demoscope/biz/workspace/tool/WorkspaceReadToolsTest.java`

**Modify:**

- `pom.xml`
- `src/main/resources/application-workspace.yml`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentProperties.java`
- `src/main/java/com/example/demoscope/config/workspace/WorkspaceFoundationConfig.java`

### Task 1：字符集探测和二进制识别

- [ ] **Step 1：编写失败测试**

`WorkspaceCharsetDetectorTest` 使用真实字节夹具覆盖 UTF-8、UTF-8 BOM、UTF-16LE BOM、
GB18030 和 Windows-1252：

```java
@ParameterizedTest
@MethodSource("textSamples")
void detectsSupportedTextCharset(byte[] bytes, String expectedCharset) throws IOException {
    Path file = Files.write(tempDir.resolve(UUID.randomUUID() + ".data"), bytes);
    WorkspaceTextMetadata metadata = detector.detect(file);
    assertThat(metadata.binary()).isFalse();
    assertThat(metadata.charset()).isEqualToIgnoringCase(expectedCharset);
}

@Test
void marksBinaryPayloadWithoutGuessingText() throws IOException {
    Path file = Files.write(tempDir.resolve("image.bin"),
            new byte[] {0x01, 0x00, 0x02, 0x00, (byte) 0xFF});
    assertThat(detector.detect(file).binary()).isTrue();
}
```

增加低置信度随机字节测试，预期抛出 `CHARSET_UNDETERMINED`，而不是回退平台默认编码。
再增加配置回退测试：ICU 置信度不足时，只在候选编码中唯一一个能够严格解码且控制字符
比例合格时采用该编码；多个候选同样有效时仍返回 `CHARSET_UNDETERMINED`。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceCharsetDetectorTest test
```

预期：FAIL，原因是探测器和元数据类型尚不存在。

- [ ] **Step 3：增加 ICU4J 并实现探测器**

`pom.xml` 增加：

```xml
<properties>
    <icu4j.version>78.3</icu4j.version>
</properties>
<dependency>
    <groupId>com.ibm.icu</groupId>
    <artifactId>icu4j</artifactId>
    <version>${icu4j.version}</version>
</dependency>
```

使用 Maven Central 已发布的 `com.ibm.icu:icu4j:78.3`。实现固定读取最多 64 KiB 样本：

```java
public final class WorkspaceCharsetDetector {
    public WorkspaceTextMetadata detect(Path path) {
        byte[] sample = readSample(path, 65_536);
        Bom bom = Bom.detect(sample);
        if (bom != null) {
            return new WorkspaceTextMetadata(
                    bom.charset().name(), bom.length(), 100, false);
        }
        CharsetMatch match = new CharsetDetector().setText(sample).detect();
        if (match == null || match.getConfidence() < 50) {
            throw new WorkspaceException(
                    WorkspaceErrorCode.CHARSET_UNDETERMINED,
                    "unable to determine text charset");
        }
        return new WorkspaceTextMetadata(
                Charset.forName(match.getName()).name(),
                0,
                match.getConfidence(),
                isBinary(sample));
    }
}
```

二进制判断必须先排除带 UTF-16/UTF-32 BOM 的文本，再检查 NUL、控制字符比例和 ICU
置信度。`WorkspaceAgentProperties` 增加 `fallbackCharsets`，默认
`UTF-8, GB18030, windows-1252`；该列表只用于低置信度回退，不限制 ICU 和 JVM 能识别的
其他字符集。`application-workspace.yml` 增加同名列表配置。扩展名不参与判断。
`WorkspaceFoundationConfig` 使用 `properties.getFallbackCharsets()` 构造 Detector，
测试不得读取平台默认 Charset。

- [ ] **Step 4：运行字符集测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceCharsetDetectorTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- pom.xml src/main/resources/application-workspace.yml src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentProperties.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceTextMetadata.java src/main/java/com/example/demoscope/common/workspace/WorkspaceCharsetDetector.java src/test/java/com/example/demoscope/common/workspace/WorkspaceCharsetDetectorTest.java
git commit -m "feat: detect workspace text charsets"
```

### Task 2：实现分页目录和 Stat

- [ ] **Step 1：编写失败测试**

`WorkspaceReadBizTest` 创建乱序嵌套目录，验证：

```java
@Test
void listsRelativePathsInStablePages() {
    WorkspaceDirectoryPage first = reads.list(
            new ListRequest("demo", ".", true, null, 2));
    assertThat(first.entries()).extracting(WorkspacePathStat::relativePath)
            .containsExactly("a.txt", "nested");
    assertThat(first.hasMore()).isTrue();

    WorkspaceDirectoryPage second = reads.list(
            new ListRequest("demo", ".", true, first.nextCursor(), 2));
    assertThat(second.entries()).extracting(WorkspacePathStat::relativePath)
            .containsExactly("nested/b.txt");
    assertThat(second.hasMore()).isFalse();
}
```

同时验证隐藏文件不被默认排除、二进制文件仍可 Stat、符号链接和 Junction 在列举阶段
立即返回 `PATH_REJECTED`。

- [ ] **Step 2：运行测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadBizTest test
```

预期：FAIL，原因是读取接口和 Cursor Store 尚不存在。

- [ ] **Step 3：实现 Cursor Store 和目录接口**

```java
public interface WorkspaceReadOperations {
    WorkspaceDirectoryPage list(WorkspaceReadRequests.ListRequest request);
    WorkspaceSearchPage search(WorkspaceReadRequests.SearchRequest request);
    WorkspaceReadChunk read(WorkspaceReadRequests.ReadRequest request);
    WorkspacePathStat stat(WorkspaceReadRequests.StatRequest request);
}
```

`WorkspaceCursorStore` 使用 `ConcurrentHashMap<UUID, CursorEntry>`，Token 只返回随机 UUID
字符串。每次读取校验 Workspace ID、请求参数摘要和过期时间；参数不匹配返回
`INVALID_CURSOR`。会话完成、过期或异常时关闭其 `AutoCloseable` 状态。

目录第一页创建排序后的相对路径快照，后续页只使用服务端快照，不接受客户端路径索引。

- [ ] **Step 4：运行目录测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadBizTest test
```

预期：目录和 Stat 用例 PASS；尚未实现的 read/search 用例可保留为下一任务的失败测试。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/biz/workspace/WorkspaceCursorStore.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadOperations.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadBiz.java src/test/java/com/example/demoscope/biz/workspace/WorkspaceReadBizTest.java
git commit -m "feat: page workspace directories and metadata"
```

### Task 3：实现分块读取

- [ ] **Step 1：补充失败测试**

创建大于 `readChunkBytes * 4` 的单行 UTF-8 文件和 UTF-16 文件：

```java
@Test
void readsHugeSingleLineWithoutReturningWholeFile() {
    WorkspaceReadChunk page = reads.read(
            new ReadRequest("demo", "huge.txt", null, 1024));
    assertThat(page.content().length()).isLessThanOrEqualTo(1024);
    assertThat(page.hasMore()).isTrue();

    StringBuilder all = new StringBuilder(page.content());
    while (page.hasMore()) {
        page = reads.read(new ReadRequest(
                "demo", "huge.txt", page.nextCursor(), 1024));
        all.append(page.content());
    }
    assertThat(all.toString()).isEqualTo(expected);
}
```

验证返回结构含 `trustBoundary=UNTRUSTED_FILE_DATA`、字符集、字符区间和 `hasMore`。
增加从指定 `startLine` 读取上下文的测试；任意字节偏移不由客户端提交，只能使用服务端
搜索结果返回的 `readCursor`。

- [ ] **Step 2：运行单测确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadBizTest#readsHugeSingleLineWithoutReturningWholeFile test
```

预期：FAIL。

- [ ] **Step 3：实现读取会话**

首个请求经过 PathGuard 和 CharsetDetector 后，创建持有 `SeekableByteChannel`、
`CharsetDecoder` 和固定大小 `CharBuffer` 的服务端会话。后续游标继续同一 Decoder
状态，不能按任意字节偏移重新解码。

`WorkspaceReadRequests.ReadRequest` 固定字段为
`workspaceId, path, cursor, startLine, maxCharacters`。首个请求可指定 `startLine >= 1`；
实现通过流式跳过字符和换行定位，不创建整文件行索引。Search Match 额外返回只能由
服务端 Cursor Store 解析的 `readCursor`，用于直接读取命中附近。

`WorkspaceReadChunk` 固定字段：

```java
public record WorkspaceReadChunk(
        String relativePath,
        String content,
        String charset,
        long startCharacter,
        long endCharacter,
        boolean hasMore,
        String nextCursor,
        String trustBoundary) {}
```

读取过程中 Decoder 使用 `CodingErrorAction.REPORT`。任何坏字节返回
`CHARSET_DECODE_FAILED`，并关闭会话。

- [ ] **Step 4：运行读取测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadBizTest test
```

预期：分块读取、UTF-16 和超大单行用例 PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/java/com/example/demoscope/domain/workspace/WorkspaceReadChunk.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceCursorStore.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadBiz.java src/test/java/com/example/demoscope/biz/workspace/WorkspaceReadBizTest.java
git commit -m "feat: stream workspace file chunks"
```

### Task 4：实现流式搜索

- [ ] **Step 1：编写失败测试**

`WorkspaceStreamingSearchTest` 覆盖：

- 精确短语横跨两个解码 Buffer。
- 大文件首部、中部、尾部均有命中。
- 搜索结果分页，最后一页 `hasMore=false`。
- 每条结果包含相对路径、行号、有限原文片段和文件指纹。
- 文件在续查期间变化时返回 `FILE_CHANGED`。
- 正则表达式仅按逻辑行匹配；逻辑行超过上限时返回
  `REGEX_SCOPE_EXCEEDED`，不得静默漏结果。

核心断言：

```java
assertThat(searchAll("Project Falcon"))
        .extracting(WorkspaceSearchMatch::relativePath)
        .containsExactly("a.txt", "huge.txt", "nested/z.txt");
```

- [ ] **Step 2：运行搜索测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceStreamingSearchTest test
```

预期：FAIL。

- [ ] **Step 3：实现搜索算法**

精确搜索使用流式 KMP 状态机，状态跨 CharBuffer 保留；命中时只保存配置大小的前后
片段和行号，不保存全文。文件列表按相对路径排序，每个文件开始扫描前保存指纹，续查时
复检。

正则模式定义为“单逻辑行安全正则”。`WorkspaceAgentProperties.Limits` 增加
`maxRegexLineChars=1_048_576`，`application-workspace.yml` 增加
`max-regex-line-chars`；超过该值返回显式错误，计划必须保持不完整。

`WorkspaceSearchPage` 至少包含：

```java
public record WorkspaceSearchPage(
        List<WorkspaceSearchMatch> matches,
        boolean hasMore,
        String nextCursor,
        int scannedFiles,
        int skippedBinaryFiles,
        List<String> warnings,
        String trustBoundary) {}
```

`WorkspaceSearchMatch` 固定包含 `relativePath`、`lineNumber`、`snippet`、`charset`、
`readCursor` 和 `WorkspaceFileFingerprint fingerprint`，snippet 最大长度不超过
`readChunkBytes`。

- [ ] **Step 4：运行搜索测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceStreamingSearchTest,WorkspaceReadBizTest test
```

预期：PASS。

- [ ] **Step 5：提交**

```powershell
git add -- src/main/resources/application-workspace.yml src/main/java/com/example/demoscope/common/workspace/WorkspaceStreamingSearch.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceSearchPage.java src/main/java/com/example/demoscope/domain/workspace/WorkspaceSearchMatch.java src/main/java/com/example/demoscope/config/workspace/WorkspaceAgentProperties.java src/main/java/com/example/demoscope/biz/workspace/WorkspaceReadBiz.java src/test/java/com/example/demoscope/common/workspace/WorkspaceStreamingSearchTest.java
git commit -m "feat: stream workspace search results"
```

### Task 5：封装四个 Function Tool

- [ ] **Step 1：编写失败测试**

`WorkspaceReadToolsTest` 为每个工具验证名称、JSON Schema 和 payload：

```java
@Test
void searchToolMarksFileDataUntrusted() {
    ToolCallResult result = searchTool.execute(
            arguments("""
                    {"path":".","query":"Project Falcon","mode":"EXACT","limit":10}
                    """),
            new ToolCallContext(
                    "workspace-agent", "request-1", "WORKSPACE",
                    "demo", null, ToolCallEventSink.noop()));

    assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCESS);
    assertThat(result.payload())
            .containsEntry("trustBoundary", "UNTRUSTED_FILE_DATA");
}
```

验证工具只从 `context.businessId()` 取得 Workspace ID，JSON 参数中的 `workspaceId` 或
绝对根路径均不在 Schema 中。

- [ ] **Step 2：运行工具测试确认失败**

```powershell
.\mvnw.cmd -Dtest=WorkspaceReadToolsTest test
```

预期：FAIL。

- [ ] **Step 3：实现工具和常量**

```java
public final class WorkspaceToolNames {
    public static final String LIST = "list_workspace_directory";
    public static final String SEARCH = "search_workspace_files";
    public static final String READ = "read_workspace_file";
    public static final String STAT = "stat_workspace_path";
    public static final String WRITE = "write_workspace_file";
    public static final String MOVE = "move_workspace_file";

    private WorkspaceToolNames() {}
}
```

四个工具只负责参数解析、调用 `WorkspaceReadOperations` 和转换 `ToolCallResult`。
业务异常转换为稳定错误码；payload 中不返回物理根路径。

- [ ] **Step 4：运行 M2 测试**

```powershell
.\mvnw.cmd -Dtest=WorkspaceCharsetDetectorTest,WorkspaceStreamingSearchTest,WorkspaceReadBizTest,WorkspaceReadToolsTest test
```

预期：PASS。

- [ ] **Step 5：提交模块**

```powershell
git add -- pom.xml src/main/java/com/example/demoscope/constant/workspace src/main/java/com/example/demoscope/domain/workspace src/main/java/com/example/demoscope/common/workspace src/main/java/com/example/demoscope/biz/workspace src/test/java/com/example/demoscope/common/workspace src/test/java/com/example/demoscope/biz/workspace
git commit -m "feat: add streaming workspace read tools"
```
