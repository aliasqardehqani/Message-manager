@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

set "PROJECT_ROOT=%CD%"
set "DIST_DIR=%PROJECT_ROOT%\dist"
set "WIN_DIR=%PROJECT_ROOT%\windows-companion"
set "APK_SOURCE=%PROJECT_ROOT%\app\build\outputs\apk\debug\app-debug.apk"
set "APK_OUT=%DIST_DIR%\RelayPulse-Android.apk"
set "EXE_OUT=%DIST_DIR%\RelayPulse-Windows.exe"
set "APP_PACKAGE=com.aistudio.relaypulse.vkmxqr"

if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"

echo ============================================================
echo   RelayPulse — Build ^& Run (Android APK + Windows EXE)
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

:: 2. Auto-detect Android SDK if not set
if "%ANDROID_SDK_ROOT%"=="" if "%ANDROID_HOME%"=="" (
    if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_SDK_ROOT=%LOCALAPPDATA%\Android\Sdk"
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
        echo [INFO] Auto-detected Android SDK: !ANDROID_SDK_ROOT!
    )
)

:: 3. Decode debug.keystore from debug.keystore.base64 if needed
if not exist "%PROJECT_ROOT%\debug.keystore" (
    if exist "%PROJECT_ROOT%\debug.keystore.base64" (
        echo [INFO] Decoding debug.keystore from debug.keystore.base64...
        python -c "import base64, pathlib; pathlib.Path('debug.keystore').write_bytes(base64.b64decode(pathlib.Path('debug.keystore.base64').read_text().strip()))"
    )
)

:: 4. Build Android APK
echo.
echo [1/4] Building Android APK...
if exist "%PROJECT_ROOT%\gradlew.bat" (
    call "%PROJECT_ROOT%\gradlew.bat" :app:assembleDebug
) else (
    where gradle >nul 2>nul
    if errorlevel 1 (
        echo [ERROR] Neither gradlew.bat nor gradle was found on PATH.
        echo Install Gradle or open this project once in Android Studio to generate gradlew.bat.
        pause
        exit /b 1
    )
    call gradle :app:assembleDebug
)

if errorlevel 1 (
    echo [ERROR] Android APK build failed. Check the Gradle output above.
    pause
    exit /b 1
)

if not exist "%APK_SOURCE%" (
    echo [ERROR] APK file not found at: %APK_SOURCE%
    pause
    exit /b 1
)

copy /Y "%APK_SOURCE%" "%APK_OUT%" >nul
echo [OK] Android APK ready: %APK_OUT%

:: 5. Build Standalone Windows EXE with PyInstaller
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

echo [OK] Windows EXE ready: %EXE_OUT%

:: 6. Optional: Auto-Install & Launch Android APK via ADB if phone connected
echo.
echo [3/4] Checking for connected Android device via ADB...
set "ADB_BIN="
where adb >nul 2>nul && set "ADB_BIN=adb"
if "%ADB_BIN%"=="" if exist "%ANDROID_SDK_ROOT%\platform-tools\adb.exe" (
    set "ADB_BIN=%ANDROID_SDK_ROOT%\platform-tools\adb.exe"
)

if not "%ADB_BIN%"=="" (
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
    echo [INFO] ADB not found. Copy %APK_OUT% to your phone and tap to install.
)

:: 7. Launch Windows Companion App and open dist folder
echo.
echo [4/4] Launching RelayPulse Windows app...
start "" "%EXE_OUT%"
explorer "%DIST_DIR%"

echo.
echo ============================================================
echo   DONE! Copy and install your files from: %DIST_DIR%
echo     - Android APK : %APK_OUT%
echo     - Windows EXE : %EXE_OUT%
echo ============================================================
pause
endlocal
