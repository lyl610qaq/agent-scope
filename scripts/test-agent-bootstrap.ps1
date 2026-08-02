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
