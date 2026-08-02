# Workspace Agent Bootstrap Script Design

## Goal

Provide one double-clickable `C:\Users\13211\Desktop\agent.bat` that can prepare and start the local `workspace-agent-take-home` web application on Windows. The script must not download or install Python.

## Scope

The script owns local environment preparation and application startup only. It does not modify application source code, install system software, manage API keys, or change an existing `.env` file.

## Startup Flow

1. Change to `C:\Users\13211\Desktop\myproject\workspace-agent-take-home` with `cd /d` and stop with a Chinese error if the directory or `pyproject.toml` is missing.
2. Reuse `.venv\Scripts\python.exe` when it exists and can run.
3. Otherwise locate an installed Python 3.12 or newer. Check the common per-user Python 3.13 and 3.12 locations first, then the `py` launcher, then `python` on `PATH`. Reject Python 3.11 and older.
4. Create `.venv` only when no usable virtual environment exists.
5. Verify that the virtual environment can import the application runtime dependencies. Run `pip install -e .` only when the imports are unavailable. A failed environment creation or dependency installation stops the script immediately.
6. If `.env` is absent, copy `.env.example` once. Never overwrite an existing `.env`.
7. Read `ALLOWED_ORIGIN` from `.env` and use it as the browser URL. Fall back to `http://127.0.0.1:8000` when the setting is absent. This keeps the browser Origin equal to the server allowlist and prevents WebSocket 403 responses caused by mixing `localhost` and `127.0.0.1`.
8. Check port 8000 with CMD-native `netstat`, open the configured browser URL, and start one Uvicorn process on `127.0.0.1:8000`. Uvicorn remains in the visible console so logs and `Ctrl+C` are available. The launcher must not use hidden PowerShell or `Invoke-WebRequest`, because that pattern is blocked when executed on the target machine.

## Existing-Service Behavior

Before starting Uvicorn, the script checks whether port 8000 already has a listening process. If it does, the script opens the configured page and exits successfully instead of creating a second process or producing a port-conflict error.

## Error Handling

Every preparation step checks its exit code. Errors are shown in Chinese with the failing step and an actionable next step. When no compatible Python is found, the script states that Python 3.12 or newer is required and exits without downloading anything.

## Repeat Runs

Repeated launches reuse the existing virtual environment, dependencies, and `.env`. The script does not recreate the environment, upgrade packages, or overwrite user configuration on every run.

## Verification

An automated static contract test will first be run against the current broken script and must fail. It will assert CMD-compatible commands, Python version checks, guarded `.env` creation, direct virtual-environment Python usage, error handling, Origin-aware startup, CRLF line endings, and the absence of hidden PowerShell network probes. After implementation, the same test must pass. A safe preflight execution will then validate the script without starting another long-running server.
