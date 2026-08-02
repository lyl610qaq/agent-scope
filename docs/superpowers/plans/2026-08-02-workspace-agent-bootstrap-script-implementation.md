# Workspace Agent Bootstrap Script Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the broken desktop batch file with one repeatable Windows launcher that prepares and starts the local Workspace Agent without downloading Python or overwriting user configuration.

**Architecture:** A single CMD-compatible `agent.bat` owns preflight checks, Python discovery, virtual-environment preparation, configuration preservation, port detection, browser opening, and Uvicorn startup. A PowerShell contract test inspects the batch file as text so the current failure can be observed before implementation and the required safety properties can be checked afterward. The batch file itself uses no PowerShell process and is stored with CRLF line endings.

**Tech Stack:** Windows CMD batch, Windows PowerShell 5.1, Python 3.12+, Uvicorn

---

## File Structure

- Create `scripts/test-agent-bootstrap.ps1`: reusable static contract test for the desktop batch file.
- Create `scripts/agent.bat`: versioned and tested launcher source.
- Modify `C:\Users\13211\Desktop\agent.bat`: installed copy of the user-facing launcher.

### Task 1: Capture the Broken Launcher Contract

**Files:**
- Create: `scripts/test-agent-bootstrap.ps1`
- Test: `C:\Users\13211\Desktop\agent.bat`

- [ ] **Step 1: Write the failing contract test**

```powershell
param(
    [string]$ScriptPath = "$env:USERPROFILE\Desktop\agent.bat"
)

$ErrorActionPreference = "Stop"
$content = Get-Content -Raw -LiteralPath $ScriptPath
$bytes = [IO.File]::ReadAllBytes((Resolve-Path -LiteralPath $ScriptPath))
$failures = [System.Collections.Generic.List[string]]::new()

function Require-Match([string]$Description, [string]$Pattern) {
    if ($content -notmatch $Pattern) {
        $failures.Add("Missing: $Description")
    }
}

function Forbid-Match([string]$Description, [string]$Pattern) {
    if ($content -match $Pattern) {
        $failures.Add("Forbidden: $Description")
    }
}

Require-Match "CMD initialization" '(?im)^@echo off\s*$'
Require-Match "drive-aware project change" '(?im)^cd /d "%PROJECT_DIR%"'
Require-Match "Python 3.12 or newer validation" 'sys\.version_info\s*>=\s*\(3,\s*12\)'
Require-Match "local Python 3.13 discovery" 'Python313\\python\.exe'
Require-Match "local Python 3.12 discovery" 'Python312\\python\.exe'
Require-Match "py launcher fallback" 'py -3\.13'
Require-Match "py launcher 3.12 fallback" 'py -3\.12'
Require-Match "direct virtual-environment Python" '\.venv\\Scripts\\python\.exe'
Require-Match "dependency installation fallback" 'pip install -e \.'
Require-Match "guarded env creation" '(?im)^if not exist "\.env" \('
Require-Match "Origin-aware URL" 'ALLOWED_ORIGIN='
Require-Match "safe check mode" '--check'
Require-Match "error-level handling" '(?i)if errorlevel 1'
Require-Match "Uvicorn entry point" 'workspace_agent\.web:app --host 127\.0\.0\.1 --port 8000'
Require-Match "existing port check" 'netstat -ano'
Require-Match "browser launch" 'start "" "%APP_URL%"'
Forbid-Match "PowerShell activation inside CMD" 'Activate\.ps1'
Forbid-Match "unqualified PowerShell copy cmdlet" '(?im)^\s*Copy-Item\b'
Forbid-Match "PowerShell process" '(?i)powershell(?:\.exe)?'
Forbid-Match "hidden process window" '(?i)-WindowStyle\s+Hidden'
Forbid-Match "network probe that triggers local execution blocking" '(?i)Invoke-WebRequest'

if ([Text.Encoding]::UTF8.GetString($bytes) -match "(?<!`r)`n") {
    $failures.Add("Invalid: batch file must use CRLF line endings")
}

if ($failures.Count -gt 0) {
    throw ($failures -join [Environment]::NewLine)
}

Write-Host "agent.bat contract passed"
```

- [ ] **Step 2: Run the contract test and verify RED**

Run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-agent-bootstrap.ps1 -ScriptPath C:\Users\13211\Desktop\agent.bat
```

Expected: FAIL with missing CMD initialization and forbidden `Activate.ps1`/`Copy-Item` messages. This proves the test detects the current shell mismatch.

- [ ] **Step 3: Commit the failing test**

```powershell
git add -- scripts/test-agent-bootstrap.ps1
git commit -m "test: define workspace agent launcher contract"
```

### Task 2: Implement the CMD-Compatible Bootstrap Launcher

**Files:**
- Modify: `C:\Users\13211\Desktop\agent.bat`
- Test: `scripts/test-agent-bootstrap.ps1`

- [ ] **Step 1: Replace the launcher with the minimal implementation**

```bat
@echo off
setlocal EnableExtensions EnableDelayedExpansion
chcp 65001 >nul

set "PROJECT_DIR=C:\Users\13211\Desktop\myproject\workspace-agent-take-home"
set "VENV_PY=%PROJECT_DIR%\.venv\Scripts\python.exe"
set "APP_URL=http://127.0.0.1:8000"
set "CHECK_ONLY=0"
if /i "%~1"=="--check" set "CHECK_ONLY=1"

echo [1/5] 检查项目目录...
if not exist "%PROJECT_DIR%\pyproject.toml" goto :missing_project
cd /d "%PROJECT_DIR%" || goto :missing_project

echo [2/5] 检查 Python 虚拟环境...
if exist "%VENV_PY%" (
    "%VENV_PY%" -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 12) else 1)" >nul 2>&1
    if errorlevel 1 goto :broken_venv
) else (
    call :find_python
    if errorlevel 1 goto :python_missing
    "!BASE_PY!" !BASE_PY_ARGS! -m venv ".venv"
    if errorlevel 1 goto :venv_failed
)

echo [3/5] 检查项目依赖...
"%VENV_PY%" -c "import fastapi, httpx, pydantic_settings, uvicorn, workspace_agent.web" >nul 2>&1
if errorlevel 1 (
    "%VENV_PY%" -m pip install -e .
    if errorlevel 1 goto :dependency_failed
)

echo [4/5] 检查本地配置...
if not exist ".env" (
    if not exist ".env.example" goto :env_example_missing
    copy /Y ".env.example" ".env" >nul
    if errorlevel 1 goto :env_copy_failed
    echo 已从 .env.example 创建 .env，请按需检查 API Key。
)

for /f "usebackq tokens=1,* delims==" %%A in (`findstr /B /C:"ALLOWED_ORIGIN=" ".env"`) do set "APP_URL=%%B"
set "APP_URL=%APP_URL:"=%"

if "%CHECK_ONLY%"=="1" (
    echo [5/5] 预检通过。启动地址：%APP_URL%
    exit /b 0
)

netstat -ano | findstr /R /C:":8000 .*LISTENING" >nul
if not errorlevel 1 (
    echo 服务已在运行，正在打开 %APP_URL%
    start "" "%APP_URL%"
    exit /b 0
)

echo [5/5] 正在启动 Workspace Agent：%APP_URL%
start "" "%APP_URL%"
"%VENV_PY%" -m uvicorn workspace_agent.web:app --host 127.0.0.1 --port 8000
set "SERVER_EXIT=%ERRORLEVEL%"
if not "%SERVER_EXIT%"=="0" (
    echo.
    echo [错误] 服务异常退出，错误码：%SERVER_EXIT%
    pause
)
exit /b %SERVER_EXIT%

:find_python
set "BASE_PY="
set "BASE_PY_ARGS="

if exist "%LocalAppData%\Programs\Python\Python313\python.exe" (
    set "BASE_PY=%LocalAppData%\Programs\Python\Python313\python.exe"
    goto :validate_python
)
if exist "%LocalAppData%\Programs\Python\Python312\python.exe" (
    set "BASE_PY=%LocalAppData%\Programs\Python\Python312\python.exe"
    goto :validate_python
)

where py >nul 2>&1
if not errorlevel 1 (
    py -3.13 -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 12) else 1)" >nul 2>&1
    if not errorlevel 1 (
        set "BASE_PY=py"
        set "BASE_PY_ARGS=-3.13"
        exit /b 0
    )
    py -3.12 -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 12) else 1)" >nul 2>&1
    if not errorlevel 1 (
        set "BASE_PY=py"
        set "BASE_PY_ARGS=-3.12"
        exit /b 0
    )
)

where python >nul 2>&1
if errorlevel 1 exit /b 1
set "BASE_PY=python"

:validate_python
"%BASE_PY%" %BASE_PY_ARGS% -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 12) else 1)" >nul 2>&1
exit /b %ERRORLEVEL%

:missing_project
echo [错误] 找不到项目：%PROJECT_DIR%
goto :failed

:python_missing
echo [错误] 未找到 Python 3.12 或更高版本。脚本不会自动下载 Python。
goto :failed

:broken_venv
echo [错误] 现有 .venv 无法运行或 Python 版本低于 3.12。
echo 请删除 %PROJECT_DIR%\.venv 后重新运行本脚本。
goto :failed

:venv_failed
echo [错误] 创建虚拟环境失败。
goto :failed

:dependency_failed
echo [错误] 安装项目依赖失败，请检查网络或 pip 输出。
goto :failed

:env_example_missing
echo [错误] 找不到 .env.example，无法创建首次配置。
goto :failed

:env_copy_failed
echo [错误] 创建 .env 失败，请检查目录权限。

:failed
pause
exit /b 1
```

- [ ] **Step 2: Run the contract test and verify GREEN**

Run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-agent-bootstrap.ps1 -ScriptPath C:\Users\13211\Desktop\agent.bat
```

Expected: PASS with `agent.bat contract passed`.

- [ ] **Step 3: Check the batch file for accidental secret exposure**

Run:

```powershell
Select-String -LiteralPath C:\Users\13211\Desktop\agent.bat -Pattern 'sk-[A-Za-z0-9]+'
```

Expected: no output. The launcher references `.env` but contains no API key.

### Task 3: Run Safe Runtime Verification

**Files:**
- Test: `scripts/test-agent-bootstrap.ps1`
- Test: `C:\Users\13211\Desktop\agent.bat`

- [ ] **Step 1: Run the non-server preflight**

Run:

```powershell
& 'C:\Users\13211\Desktop\agent.bat' --check
```

Expected: exit code `0`, five completed check stages, and `预检通过`; no Uvicorn process is started.

- [ ] **Step 2: Re-run the preflight to verify repeatability**

Run the same command again.

Expected: exit code `0`; the existing `.venv` and `.env` are reused, and neither is recreated or overwritten.

- [ ] **Step 3: Run all launcher checks together**

Run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-agent-bootstrap.ps1 -ScriptPath C:\Users\13211\Desktop\agent.bat
& 'C:\Users\13211\Desktop\agent.bat' --check
```

Expected: contract PASS followed by preflight PASS with no errors or warnings.

- [ ] **Step 4: Commit the test and document the external launcher state**

```powershell
git add -- scripts/test-agent-bootstrap.ps1 docs/superpowers/plans/2026-08-02-workspace-agent-bootstrap-script-implementation.md
git commit -m "test: verify workspace agent bootstrap script"
```

The desktop `agent.bat` is intentionally outside the Git worktree, so the final report must name its absolute path and include the verification results.
