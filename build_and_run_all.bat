@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

set "PROJECT_ROOT=%CD%"
set "DIST_DIR=%PROJECT_ROOT%\dist"
set "TOOLS_DIR=%PROJECT_ROOT%\.tools"
set "WIN_DIR=%PROJECT_ROOT%\windows-companion"
set "APK_OUT=%DIST_DIR%\RelayPulse-Android.apk"
set "EXE_OUT=%DIST_DIR%\RelayPulse-Windows.exe"
set "APP_PACKAGE=com.aistudio.relaypulse.vkmxqr"
set "ANDROID_BUILT=0"
set "WINDOWS_BUILT=0"

if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"

echo ============================================================
echo   RelayPulse - Build ^& Run (Android APK + Windows EXE)
echo ============================================================
echo Project root : %PROJECT_ROOT%
echo Output folder: %DIST_DIR%
echo.

:: 1. Check Python
where python >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Python 3.10+ not found on PATH.
    echo Install from https://www.python.org/downloads/ and check "Add Python to PATH".
    pause
    exit /b 1
)

:: 2. Build Android APK (auto-downloads portable JDK 21, Gradle 9.3.1, Android SDK if missing)
echo [1/4] Building Android APK (auto-installing portable JDK / Gradle / SDK if needed)...
python "%PROJECT_ROOT%\scripts\bootstrap_android_tools.py"
if not errorlevel 1 (
    if exist "%APK_OUT%" set "ANDROID_BUILT=1"
) else (
    echo [WARN] Android APK build did not succeed. Continuing to Windows EXE...
)

:: 3. Build Standalone Windows EXE with PyInstaller
echo.
echo [2/4] Building standalone Windows EXE...
if not exist "%WIN_DIR%\.venv" (
    python -m venv "%WIN_DIR%\.venv"
)

set "VENV_PY=%WIN_DIR%\.venv\Scripts\python.exe"
"%VENV_PY%" -m pip install --quiet --upgrade pip
"%VENV_PY%" -m pip install --quiet -r "%WIN_DIR%\requirements.txt" pyinstaller

"%VENV_PY%" -m PyInstaller ^
    --noconfirm ^
    --clean ^
    --onefile ^
    --windowed ^
    --name "RelayPulse-Windows" ^
    --distpath "%DIST_DIR%" ^
    --workpath "%WIN_DIR%\build" ^
    --specpath "%WIN_DIR%\build" ^
    "%WIN_DIR%\relaypulse_windows.py"

if errorlevel 1 (
    echo [ERROR] Windows EXE build failed.
    pause
    exit /b 1
)

set "WINDOWS_BUILT=1"
echo [OK] Windows EXE ready: %EXE_OUT%

:: 4. Optional: Auto-Install & Launch Android APK via ADB
echo.
echo [3/4] Checking for connected Android device via ADB...
if "%ANDROID_BUILT%"=="0" (
    echo [INFO] Skipping ADB install because Android APK was not built.
    goto :launch_windows
)

set "ADB_BIN="
where adb >nul 2>nul && set "ADB_BIN=adb"
if "%ADB_BIN%"=="" if exist "%TOOLS_DIR%\android-sdk\platform-tools\adb.exe" (
    set "ADB_BIN=%TOOLS_DIR%\android-sdk\platform-tools\adb.exe"
)
if "%ADB_BIN%"=="" if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" (
    set "ADB_BIN=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
)

if not "%ADB_BIN%"=="" (
    set "ADB_CONNECTED="
    for /f "skip=1 tokens=2" %%S in ('"%ADB_BIN%" devices') do (
        if "%%S"=="device" set "ADB_CONNECTED=1"
    )
    if defined ADB_CONNECTED (
        echo [INFO] Installing RelayPulse-Android.apk on connected phone...
        "%ADB_BIN%" install -r "%APK_OUT%"
        echo [INFO] Launching RelayPulse on Android...
        "%ADB_BIN%" shell monkey -p %APP_PACKAGE% -c android.intent.category.LAUNCHER 1 >nul 2>nul
        echo [OK] Android app installed and launched!
    ) else (
        echo [INFO] No USB Android device detected. Copy %APK_OUT% to your phone and tap to install.
    )
) else (
    echo [INFO] Copy %APK_OUT% to your phone and tap to install.
)

:: 5. Launch Windows Companion App and open dist folder
:launch_windows
echo.
echo [4/4] Launching RelayPulse Windows app...
if "%WINDOWS_BUILT%"=="1" (
    start "" "%EXE_OUT%"
)
explorer "%DIST_DIR%"

echo.
echo ============================================================
echo   BUILD SUMMARY (Output folder: %DIST_DIR%)
if "%ANDROID_BUILT%"=="1" (
    echo     [OK]   Android APK : %APK_OUT%
) else (
    echo     [SKIP] Android APK : Not built (see error log above)
)
if "%WINDOWS_BUILT%"=="1" (
    echo     [OK]   Windows EXE : %EXE_OUT%
)
echo ============================================================
pause
endlocal
