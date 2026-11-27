#!/usr/bin/env bash
# ==============================================================================
# RelayPulse All-in-One Builder & Launcher (Windows Git Bash / Bash)
# - Auto-downloads portable JDK 21, Gradle 9.3.1, and Android SDK if missing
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
APK_OUT="$DIST_DIR/RelayPulse-Android.apk"
EXE_OUT="$DIST_DIR/RelayPulse-Windows.exe"
APP_PACKAGE="com.aistudio.relaypulse.vkmxqr"

ANDROID_BUILT=0
WINDOWS_BUILT=0

mkdir -p "$DIST_DIR"

echo "============================================================"
echo "  RelayPulse - Build & Run (Android APK + Windows EXE)"
echo "============================================================"
echo "Project root : $PROJECT_ROOT"
echo "Output folder: $DIST_DIR"
echo ""

if command -v python >/dev/null 2>&1; then
    PYTHON_BIN="python"
elif command -v python3 >/dev/null 2>&1; then
    PYTHON_BIN="python3"
else
    echo "[ERROR] Python 3.10+ not found on PATH."
    echo "Install Python from https://www.python.org/downloads/ and check 'Add Python to PATH'."
    exit 1
fi

# 1. Build Android APK via portable bootstrapper
echo "[1/4] Building Android APK (auto-installing portable JDK / Gradle / SDK if needed)..."
if "$PYTHON_BIN" "$PROJECT_ROOT/scripts/bootstrap_android_tools.py"; then
    if [ -f "$APK_OUT" ]; then
        ANDROID_BUILT=1
    fi
else
    echo "[WARN] Android APK build did not succeed. Continuing to Windows EXE..."
fi

# 2. Build Standalone Windows EXE (PyInstaller)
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

# 3. Optional: Auto-Install & Launch Android APK via ADB
echo ""
echo "[3/4] Checking for connected Android device via ADB..."
if [ "$ANDROID_BUILT" -eq 1 ]; then
    ADB_BIN=""
    if command -v adb >/dev/null 2>&1; then
        ADB_BIN="adb"
    elif [ -x "$TOOLS_DIR/android-sdk/platform-tools/adb.exe" ]; then
        ADB_BIN="$TOOLS_DIR/android-sdk/platform-tools/adb.exe"
    elif [ -x "$TOOLS_DIR/android-sdk/platform-tools/adb" ]; then
        ADB_BIN="$TOOLS_DIR/android-sdk/platform-tools/adb"
    elif [ -n "${LOCALAPPDATA:-}" ] && [ -x "$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" ]; then
        ADB_BIN="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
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
        echo "[INFO] Copy $APK_OUT to your phone and tap to install."
    fi
else
    echo "[INFO] Skipping ADB install because Android APK was not built."
fi

# 4. Launch Windows Companion App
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
    echo "    [SKIP] Android APK : Not built (see error log above)"
fi
if [ "$WINDOWS_BUILT" -eq 1 ]; then
    echo "    [OK]   Windows EXE : $EXE_OUT"
fi
echo "============================================================"
