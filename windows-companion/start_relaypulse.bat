@echo off
setlocal
cd /d "%~dp0"

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3.10+ is required. Install it from https://www.python.org/downloads/ and check "Add Python to PATH".
    pause
    exit /b 1
)

if not exist ".venv" (
    echo Setting up local virtual environment...
    python -m venv .venv
)

call ".venv\Scripts\activate.bat"
python -m pip install --quiet --upgrade pip
python -m pip install --quiet -r requirements.txt

echo Starting RelayPulse Windows Companion...
start "" pythonw relaypulse_windows.py
if errorlevel 1 (
    python relaypulse_windows.py
)
endlocal
