@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

set "PROJECT_ROOT=%CD%"
set "DIST_DIR=%PROJECT_ROOT%\dist"
set "TOOLS_DIR=%PROJECT_ROOT%\.tools"
set "WIN_DIR=%PROJECT_ROOT%\windows-companion"
set "APK_SOURCE=%PROJECT_ROOT%\app\build\outputs\apk\debug\app-debug.apk"
set "APK_OUT=%DIST_DIR%\RelayPulse-Android.apk"
set "EXE_OUT=%DIST_DIR%\RelayPulse-Windows.exe"
set "APP_PACKAGE=com.aistudio.relaypulse.vkmxqr"
set "GRADLE_VERSION=9.3.1"
set "GRADLE_URL=https://services.gradle.org/distributions/gradle-%GRADLE_VERSION%-bin.zip"
set "LOCAL_GRADLE_HOME=%TOOLS_DIR%\gradle-%GRADLE_VERSION%"
set "LOCAL_GRADLE_BAT=%LOCAL_GRADLE_HOME%\bin\gradle.bat"
set "ANDROID_BUILT=0"
set "WINDOWS_BUILT=0"

if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"
if not exist "%TOOLS_DIR%" mkdir "%TOOLS_DIR%"

echo ============================================================
echo   RelayPulse - Build ^& Run (Android APK + Windows EXE)
echo ============================================================
echo Project root : %PROJECT_ROOT%
echo Output folder: %DIST_DIR%
echo.

:: ------------------------------------------------------------
:: 1. Check Python
:: ------------------------------------------------------------
where python >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Python 3.10+ not found on PATH.
    echo Install from https://www.python.org/downloads/ and check "Add Python to PATH".
    pause
    exit /b 1
)

:: ------------------------------------------------------------
:: 2. Auto-detect JAVA_HOME (Android Studio JBR or installed JDK)
:: ------------------------------------------------------------
if not "%JAVA_HOME%"=="" if not exist "%JAVA_HOME%\bin\java.exe" set "JAVA_HOME="

if "%JAVA_HOME%"=="" (
    if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
    ) else if exist "%LOCALAPPDATA%\Programs\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=%LOCALAPPDATA%\Programs\Android Studio\jbr"
    ) else if exist "%ProgramFiles%\Android\Android Studio\jre\bin\java.exe" (
        set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jre"
    ) else (
        for /d %%D in ("%ProgramFiles%\Java\jdk-*" "%ProgramFiles%\Eclipse Adoptium\jdk-*" "%ProgramFiles%\Microsoft\jdk-*" "%ProgramFiles%\Zulu\zulu-*") do (
            if exist "%%~fD\bin\java.exe" set "JAVA_HOME=%%~fD"
        )
    )
)

if not "%JAVA_HOME%"=="" (
    set "PATH=%JAVA_HOME%\bin;%PATH%"
    echo [INFO] Using JAVA_HOME: !JAVA_HOME!
)

:: ------------------------------------------------------------
:: 3. Auto-detect Android SDK
:: ------------------------------------------------------------
if "%ANDROID_SDK_ROOT%"=="" if "%ANDROID_HOME%"=="" (
    if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_SDK_ROOT=%LOCALAPPDATA%\Android\Sdk"
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
        echo [INFO] Auto-detected Android SDK: !ANDROID_SDK_ROOT!
    )
)

:: ------------------------------------------------------------
:: 4. Decode debug.keystore from debug.keystore.base64 if needed
:: ------------------------------------------------------------
if not exist "%PROJECT_ROOT%\debug.keystore" (
    if exist "%PROJECT_ROOT%\debug.keystore.base64" (
        echo [INFO] Decoding debug.keystore from debug.keystore.base64...
        python -c "import base64, pathlib; pathlib.Path('debug.keystore').write_bytes(base64.b64decode(pathlib.Path('debug.keystore.base64').read_text().strip()))"
    )
)

:: ------------------------------------------------------------
:: 5. Build Android APK (auto-downloads Gradle 9.3.1 if needed)
:: ------------------------------------------------------------
echo.
echo [1/4] Building Android APK...

where java >nul 2>nul
if errorlevel 1 (
    echo [WARN] Java JDK 17+ was not found on this PC.
    echo        Install Android Studio or Temurin JDK 21 from https://adoptium.net/
    echo        Skipping Android APK build for now and continuing to Windows EXE...
    goto :build_windows
)

set "GRADLE_CMD="
if exist "%PROJECT_ROOT%\gradlew.bat" (
    set "GRADLE_CMD=%PROJECT_ROOT%\gradlew.bat"
) else (
    where gradle >nul 2>nul && set "GRADLE_CMD=gradle"
)

if "%GRADLE_CMD%"=="" (
    if exist "%LOCAL_GRADLE_BAT%" (
        set "GRADLE_CMD=%LOCAL_GRADLE_BAT%"
        echo [INFO] Using cached local Gradle %GRADLE_VERSION%.
    ) else (
        echo [INFO] Gradle not found on PATH. Downloading Gradle %GRADLE_VERSION% into .tools\ ...
        python -c "import urllib.request, zipfile, pathlib, sys; url=sys.argv[1]; out_zip=pathlib.Path(sys.argv[2]); dst=pathlib.Path(sys.argv[3]); print('  Downloading:', url); urllib.request.urlretrieve(url, out_zip); print('  Extracting...'); zipfile.ZipFile(out_zip).extractall(dst); out_zip.unlink(missing_ok=True); print('  Done.')" "%GRADLE_URL%" "%TOOLS_DIR%\gradle-%GRADLE_VERSION%-bin.zip" "%TOOLS_DIR%"
        if exist "%LOCAL_GRADLE_BAT%" (
            set "GRADLE_CMD=%LOCAL_GRADLE_BAT%"
        ) else (
            echo [WARN] Failed to download Gradle %GRADLE_VERSION%. Check your internet connection.
            echo        Continuing to Windows EXE build...
            goto :build_windows
        )
    )
)

echo [INFO] Running: "%GRADLE_CMD%" :app:assembleDebug
call "%GRADLE_CMD%" :app:assembleDebug

if errorlevel 1 (
    echo [WARN] Android APK build failed. Check the Gradle error above ^(e.g. Android SDK path^).
    echo        Continuing to build Windows EXE...
    goto :build_windows
)

if exist "%APK_SOURCE%" (
    copy /Y "%APK_SOURCE%" "%APK_OUT%" >nul
    set "ANDROID_BUILT=1"
    echo [OK] Android APK ready: %APK_OUT%
) else (
    echo [WARN] APK file not found at: %APK_SOURCE%
)

:: ------------------------------------------------------------
:: 6. Build Standalone Windows EXE with PyInstaller
:: ------------------------------------------------------------
:build_windows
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

:: ------------------------------------------------------------
:: 7. Optional: Auto-Install & Launch Android APK via ADB
:: ------------------------------------------------------------
echo.
echo [3/4] Checking for connected Android device via ADB...
if "%ANDROID_BUILT%"=="0" (
    echo [INFO] Skipping ADB install because Android APK was not built.
    goto :launch_windows
)

set "ADB_BIN="
where adb >nul 2>nul && set "ADB_BIN=adb"
if "%ADB_BIN%"=="" if exist "%ANDROID_SDK_ROOT%\platform-tools\adb.exe" (
    set "ADB_BIN=%ANDROID_SDK_ROOT%\platform-tools\adb.exe"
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
    echo [INFO] ADB not found. Copy %APK_OUT% to your phone and tap to install.
)

:: ------------------------------------------------------------
:: 8. Launch Windows Companion App and open dist folder
:: ------------------------------------------------------------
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
    echo     [SKIP] Android APK : Not built ^(check JDK / Android SDK messages above^)
)
if "%WINDOWS_BUILT%"=="1" (
    echo     [OK]   Windows EXE : %EXE_OUT%
) else (
    echo     [FAIL] Windows EXE : Failed
)
echo ============================================================
pause
endlocal
