#!/usr/bin/env bash
# ==============================================================================
# RelayPulse All-in-One Builder & Launcher (Windows Git Bash / Bash)
# - Auto-downloads Gradle 9.3.1 into .tools/ if gradlew or gradle is missing
# - Auto-detects JAVA_HOME (Android Studio JBR / JDK) & Android SDK
# - Builds installable Android APK  -> dist/RelayPulse-Android.apk
# - Builds standalone Windows EXE   -> dist/RelayPulse-Windows.exe
# - Installs & launches Android app if a device is connected via ADB
# - Launches the Windows companion app immediately
# ==============================================================================

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_ROOT"

DIST_DIR="$PROJECT_ROOT/dist"
TOOLS_DIR="$PROJECT_ROOT/.tools"
WIN_DIR="$PROJECT_ROOT/windows-companion"
APK_SOURCE="$PROJECT_ROOT/app/build/outputs/apk/debug/app-debug.apk"
APK_OUT="$DIST_DIR/RelayPulse-Android.apk"
EXE_OUT="$DIST_DIR/RelayPulse-Windows.exe"
APP_PACKAGE="com.aistudio.relaypulse.vkmxqr"

GRADLE_VERSION="9.3.1"
GRADLE_URL="https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip"
LOCAL_GRADLE_HOME="$TOOLS_DIR/gradle-${GRADLE_VERSION}"

ANDROID_BUILT=0
WINDOWS_BUILT=0

mkdir -p "$DIST_DIR" "$TOOLS_DIR"

echo "============================================================"
echo "  RelayPulse - Build & Run (Android APK + Windows EXE)"
echo "============================================================"
echo "Project root : $PROJECT_ROOT"
echo "Output folder: $DIST_DIR"
echo ""

# ------------------------------------------------------------------------------
# 1. Detect Python
# ------------------------------------------------------------------------------
if command -v python >/dev/null 2>&1; then
    PYTHON_BIN="python"
elif command -v python3 >/dev/null 2>&1; then
    PYTHON_BIN="python3"
else
    echo "[ERROR] Python 3.10+ not found on PATH."
    echo "Install Python from https://www.python.org/downloads/ and check 'Add Python to PATH'."
    exit 1
fi

# ------------------------------------------------------------------------------
# 2. Auto-detect JAVA_HOME & Android SDK
# ------------------------------------------------------------------------------
if [ -z "${JAVA_HOME:-}" ] || [ ! -d "${JAVA_HOME:-}/bin" ]; then
    for candidate in \
        "/c/Program Files/Android/Android Studio/jbr" \
        "${LOCALAPPDATA:-}/Programs/Android Studio/jbr" \
        "/c/Program Files/Android/Android Studio/jre" \
        /c/Program\ Files/Java/jdk-* \
        /c/Program\ Files/Eclipse\ Adoptium/jdk-* \
        /c/Program\ Files/Microsoft/jdk-*; do
        if [ -d "$candidate/bin" ]; then
            export JAVA_HOME="$candidate"
            export PATH="$JAVA_HOME/bin:$PATH"
            echo "[INFO] Auto-detected JAVA_HOME: $JAVA_HOME"
            break
        fi
    done
fi

if [ -z "${ANDROID_SDK_ROOT:-}" ] && [ -z "${ANDROID_HOME:-}" ]; then
    if [ -n "${LOCALAPPDATA:-}" ] && [ -d "$LOCALAPPDATA/Android/Sdk" ]; then
        export ANDROID_SDK_ROOT="$LOCALAPPDATA/Android/Sdk"
        export ANDROID_HOME="$ANDROID_SDK_ROOT"
        echo "[INFO] Auto-detected Android SDK: $ANDROID_SDK_ROOT"
    fi
fi

if [ ! -f "$PROJECT_ROOT/debug.keystore" ] && [ -f "$PROJECT_ROOT/debug.keystore.base64" ]; then
    echo "[INFO] Decoding debug.keystore from debug.keystore.base64..."
    "$PYTHON_BIN" -c "import base64, pathlib; pathlib.Path('debug.keystore').write_bytes(base64.b64decode(pathlib.Path('debug.keystore.base64').read_text().strip()))"
fi

# ------------------------------------------------------------------------------
# 3. Build Android APK (auto-downloads Gradle 9.3.1 if needed)
# ------------------------------------------------------------------------------
echo ""
echo "[1/4] Building Android APK..."

if ! command -v java >/dev/null 2>&1; then
    echo "[WARN] Java JDK 17+ was not found. Install Android Studio or JDK 21 (https://adoptium.net/)."
    echo "       Skipping Android APK build and continuing to Windows EXE..."
else
    GRADLE_CMD=""
    if [ -x "$PROJECT_ROOT/gradlew" ]; then
        GRADLE_CMD="$PROJECT_ROOT/gradlew"
    elif [ -f "$PROJECT_ROOT/gradlew.bat" ]; then
        GRADLE_CMD="$PROJECT_ROOT/gradlew.bat"
    elif command -v gradle >/dev/null 2>&1; then
        GRADLE_CMD="gradle"
    elif [ -f "$LOCAL_GRADLE_HOME/bin/gradle" ]; then
        GRADLE_CMD="$LOCAL_GRADLE_HOME/bin/gradle"
        echo "[INFO] Using cached local Gradle $GRADLE_VERSION."
    else
        echo "[INFO] Gradle not found on PATH. Downloading Gradle $GRADLE_VERSION into .tools/ ..."
        "$PYTHON_BIN" -c "import urllib.request, zipfile, pathlib, sys; url, out_zip, dst = sys.argv[1], pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3]); print('  Downloading:', url); urllib.request.urlretrieve(url, out_zip); print('  Extracting...'); zipfile.ZipFile(out_zip).extractall(dst); out_zip.unlink(missing_ok=True); print('  Done.')" \
            "$GRADLE_URL" "$TOOLS_DIR/gradle-${GRADLE_VERSION}-bin.zip" "$TOOLS_DIR"
        chmod +x "$LOCAL_GRADLE_HOME/bin/gradle" 2>/dev/null || true
        if [ -f "$LOCAL_GRADLE_HOME/bin/gradle" ]; then
            GRADLE_CMD="$LOCAL_GRADLE_HOME/bin/gradle"
        fi
    fi

    if [ -n "$GRADLE_CMD" ]; then
        if "$GRADLE_CMD" :app:assembleDebug; then
            if [ -f "$APK_SOURCE" ]; then
                cp -f "$APK_SOURCE" "$APK_OUT"
                ANDROID_BUILT=1
                echo "[OK] Android APK ready: $APK_OUT"
            fi
        else
            echo "[WARN] Android APK build failed. Continuing to build Windows EXE..."
        fi
    fi
fi

# ------------------------------------------------------------------------------
# 4. Build Standalone Windows EXE (PyInstaller)
# ------------------------------------------------------------------------------
echo ""
echo "[2/4] Building standalone Windows EXE..."
VENV_DIR="$WIN_DIR/.venv"
if [ ! -d "$VENV_DIR" ]; then
    "$PYTHON_BIN" -m venv "$VENV_DIR"
fi

if [ -f "$VENV_DIR/Scripts/python.exe" ]; then
    VENV_PY="$VENV_DIR/Scripts/python.exe"
else
    VENV_PY="$VENV_DIR/bin/python"
fi

"$VENV_PY" -m pip install --quiet --upgrade pip
"$VENV_PY" -m pip install --quiet -r "$WIN_DIR/requirements.txt" pyinstaller

"$VENV_PY" -m PyInstaller \
    --noconfirm \
    --clean \
    --onefile \
    --windowed \
    --name "RelayPulse-Windows" \
    --distpath "$DIST_DIR" \
    --workpath "$WIN_DIR/build" \
    --specpath "$WIN_DIR/build" \
    "$WIN_DIR/relaypulse_windows.py"

WINDOWS_BUILT=1
echo "[OK] Windows EXE ready: $EXE_OUT"

# ------------------------------------------------------------------------------
# 5. Optional: Auto-Install & Launch Android APK via ADB (if phone connected)
# ------------------------------------------------------------------------------
echo ""
echo "[3/4] Checking for connected Android device via ADB..."
if [ "$ANDROID_BUILT" -eq 1 ]; then
    ADB_BIN=""
    if command -v adb >/dev/null 2>&1; then
        ADB_BIN="adb"
    elif [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -x "$ANDROID_SDK_ROOT/platform-tools/adb.exe" ]; then
        ADB_BIN="$ANDROID_SDK_ROOT/platform-tools/adb.exe"
    elif [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -x "$ANDROID_SDK_ROOT/platform-tools/adb" ]; then
        ADB_BIN="$ANDROID_SDK_ROOT/platform-tools/adb"
    fi

    if [ -n "$ADB_BIN" ]; then
        CONNECTED_COUNT="$("$ADB_BIN" devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')"
        if [ "$CONNECTED_COUNT" -gt 0 ]; then
            echo "[INFO] Installing RelayPulse-Android.apk on connected Android device..."
            "$ADB_BIN" install -r "$APK_OUT"
            echo "[INFO] Launching RelayPulse on Android..."
            "$ADB_BIN" shell monkey -p "$APP_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
            echo "[OK] Android app installed and launched!"
        else
            echo "[INFO] No USB Android device detected. Copy $APK_OUT to your phone and tap to install."
        fi
    else
        echo "[INFO] ADB not found. Copy $APK_OUT to your phone and tap to install."
    fi
else
    echo "[INFO] Skipping ADB install because Android APK was not built."
fi

# ------------------------------------------------------------------------------
# 6. Launch Windows Companion App
# ------------------------------------------------------------------------------
echo ""
echo "[4/4] Starting RelayPulse Windows app..."
if [ -f "$EXE_OUT" ]; then
    if command -v cmd.exe >/dev/null 2>&1; then
        cmd.exe /c start "" "$(cygpath -w "$EXE_OUT" 2>/dev/null || echo "$EXE_OUT")"
    else
        "$EXE_OUT" &
    fi
fi

echo ""
echo "============================================================"
echo "  BUILD SUMMARY (Output folder: $DIST_DIR)"
if [ "$ANDROID_BUILT" -eq 1 ]; then
    echo "    [OK]   Android APK : $APK_OUT"
else
    echo "    [SKIP] Android APK : Not built (check JDK / Android SDK messages above)"
fi
if [ "$WINDOWS_BUILT" -eq 1 ]; then
    echo "    [OK]   Windows EXE : $EXE_OUT"
fi
echo "============================================================"
