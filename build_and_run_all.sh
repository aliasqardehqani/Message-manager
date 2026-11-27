#!/usr/bin/env bash
# ==============================================================================
# RelayPulse All-in-One Builder & Launcher (Windows Git Bash / Bash)
# - Builds installable Android APK  -> dist/RelayPulse-Android.apk
# - Builds standalone Windows EXE   -> dist/RelayPulse-Windows.exe
# - Installs & launches Android app if a device is connected via ADB
# - Launches the Windows companion app immediately
# ==============================================================================

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_ROOT"

DIST_DIR="$PROJECT_ROOT/dist"
WIN_DIR="$PROJECT_ROOT/windows-companion"
APK_SOURCE="$PROJECT_ROOT/app/build/outputs/apk/debug/app-debug.apk"
APK_OUT="$DIST_DIR/RelayPulse-Android.apk"
EXE_OUT="$DIST_DIR/RelayPulse-Windows.exe"
APP_PACKAGE="com.aistudio.relaypulse.vkmxqr"

mkdir -p "$DIST_DIR"

echo "============================================================"
echo "  RelayPulse — Build & Run (Android APK + Windows EXE)"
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
# 2. Prepare Android SDK & Debug Keystore
# ------------------------------------------------------------------------------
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
# 3. Build Android APK
# ------------------------------------------------------------------------------
echo ""
echo "[1/4] Building Android APK..."
if [ -x "$PROJECT_ROOT/gradlew" ]; then
    GRADLE_CMD="$PROJECT_ROOT/gradlew"
elif [ -f "$PROJECT_ROOT/gradlew.bat" ]; then
    GRADLE_CMD="$PROJECT_ROOT/gradlew.bat"
elif command -v gradle >/dev/null 2>&1; then
    GRADLE_CMD="gradle"
else
    echo "[ERROR] Neither ./gradlew nor 'gradle' was found on PATH."
    echo "Install Gradle (or open the project once in Android Studio to generate gradlew)."
    exit 1
fi

"$GRADLE_CMD" :app:assembleDebug

if [ ! -f "$APK_SOURCE" ]; then
    echo "[ERROR] APK build succeeded but file was not found at: $APK_SOURCE"
    exit 1
fi

cp -f "$APK_SOURCE" "$APK_OUT"
echo "[OK] Android APK ready: $APK_OUT"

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

if [ -f "$EXE_OUT" ]; then
    echo "[OK] Windows EXE ready: $EXE_OUT"
else
    echo "[OK] Windows binary built inside: $DIST_DIR"
fi

# ------------------------------------------------------------------------------
# 5. Optional: Auto-Install & Launch Android APK via ADB (if phone connected)
# ------------------------------------------------------------------------------
echo ""
echo "[3/4] Checking for connected Android device via ADB..."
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
    echo "[INFO] ADB not found. Copy $APK_OUT to your Android phone and tap to install."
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
else
    "$VENV_PY" "$WIN_DIR/relaypulse_windows.py" &
fi

echo ""
echo "============================================================"
echo "  DONE! Installable output files are in: $DIST_DIR"
echo "    - Android APK : $APK_OUT"
echo "    - Windows EXE : $EXE_OUT"
echo "============================================================"
