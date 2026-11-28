"""
Portable Android Build Bootstrapper for Windows / Linux
=======================================================
Automatically locates or downloads portable JDK 21 (Adoptium Temurin),
Gradle 9.3.1, and Android Command-Line Tools into .tools/, accepts SDK
licenses, decodes debug.keystore if needed, and builds:
    dist/RelayPulse-Android.apk
"""

from __future__ import annotations

import base64
import os
import platform
import re
import shutil
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path
from typing import Optional

PROJECT_ROOT = Path(__file__).resolve().parent.parent
TOOLS_DIR = PROJECT_ROOT / ".tools"
DIST_DIR = PROJECT_ROOT / "dist"
APK_SOURCE = PROJECT_ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
APK_OUT = DIST_DIR / "RelayPulse-Android.apk"

IS_WINDOWS = platform.system().lower().startswith("win")
GRADLE_VERSION = "9.3.1"
GRADLE_URL = f"https://services.gradle.org/distributions/gradle-{GRADLE_VERSION}-bin.zip"
JDK_WIN_URL = (
    "https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse"
)
JDK_LINUX_URL = (
    "https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse"
)
ANDROID_REPO_XML_URL = "https://dl.google.com/android/repository/repository2-3.xml"
ANDROID_STUDIO_PAGE_URL = "https://developer.android.com/studio"
FALLBACK_CMDLINE_BUILDS = ("15859902", "13114758", "11076708")


def download_file(url: str, dest: Path, label: str) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    print(f"[DOWNLOAD] {label}...")
    print(f"           {url}")
    req = urllib.request.Request(url, headers={"User-Agent": "RelayPulse-Builder/1.0"})
    with urllib.request.urlopen(req, timeout=120) as resp, dest.open("wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        downloaded = 0
        last_pct = -1
        while True:
            chunk = resp.read(1024 * 256)
            if not chunk:
                break
            out.write(chunk)
            downloaded += len(chunk)
            if total > 0:
                pct = int((downloaded * 100) / total)
                if pct >= last_pct + 10 or pct == 100:
                    mb_done = downloaded / (1024 * 1024)
                    mb_total = total / (1024 * 1024)
                    print(f"           {pct:3d}% ({mb_done:.1f} / {mb_total:.1f} MB)", flush=True)
                    last_pct = pct


def extract_zip(zip_path: Path, target_dir: Path) -> None:
    print(f"[EXTRACT]  {zip_path.name} -> {target_dir}")
    target_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(zip_path, "r") as zf:
        zf.extractall(target_dir)


def java_exe_name() -> str:
    return "java.exe" if IS_WINDOWS else "java"


def is_valid_jdk_home(path: Path) -> bool:
    return (path / "bin" / java_exe_name()).is_file()


def get_java_major_version(java_bin: Path) -> int:
    try:
        proc = subprocess.run(
            [str(java_bin), "-version"],
            capture_output=True,
            text=True,
            timeout=15,
        )
        out = (proc.stderr or "") + "\n" + (proc.stdout or "")
        for token in out.replace('"', " ").split():
            parts = token.split(".")
            if parts[0].isdigit():
                major = int(parts[0])
                if major == 1 and len(parts) > 1 and parts[1].isdigit():
                    return int(parts[1])
                if major >= 8:
                    return major
    except Exception:
        pass
    return 0


def find_existing_jdk() -> Optional[Path]:
    candidates: list[Path] = []

    env_java_home = os.environ.get("JAVA_HOME")
    if env_java_home:
        candidates.append(Path(env_java_home))

    which_java = shutil.which("java")
    if which_java:
        candidates.append(Path(which_java).resolve().parent.parent)

    # Portable cached JDK inside .tools/jdk
    jdk_cache = TOOLS_DIR / "jdk"
    if jdk_cache.is_dir():
        for child in sorted(jdk_cache.iterdir(), reverse=True):
            if child.is_dir():
                candidates.append(child)

    if IS_WINDOWS:
        prog_files = Path(os.environ.get("ProgramFiles", r"C:\Program Files"))
        local_app = Path(os.environ.get("LOCALAPPDATA", ""))
        candidates.extend(
            [
                prog_files / "Android" / "Android Studio" / "jbr",
                local_app / "Programs" / "Android Studio" / "jbr",
                prog_files / "Android" / "Android Studio" / "jre",
            ]
        )
        for vendor_dir in [
            prog_files / "Java",
            prog_files / "Eclipse Adoptium",
            prog_files / "Microsoft",
            prog_files / "Zulu",
            prog_files / "BellSoft",
        ]:
            if vendor_dir.is_dir():
                for child in sorted(vendor_dir.iterdir(), reverse=True):
                    if child.is_dir():
                        candidates.append(child)

    for candidate in candidates:
        if is_valid_jdk_home(candidate):
            major = get_java_major_version(candidate / "bin" / java_exe_name())
            if major >= 17:
                return candidate
    return None


def ensure_jdk() -> Path:
    existing = find_existing_jdk()
    if existing:
        print(f"[OK] Using JDK: {existing}")
        return existing

    if not IS_WINDOWS:
        raise RuntimeError(
            "JDK 17+ not found. Install OpenJDK 21 or set JAVA_HOME."
        )

    jdk_dir = TOOLS_DIR / "jdk"
    zip_path = TOOLS_DIR / "temurin-jdk21.zip"
    download_file(JDK_WIN_URL, zip_path, "Portable Temurin JDK 21 (Windows x64)")
    extract_zip(zip_path, jdk_dir)
    zip_path.unlink(missing_ok=True)

    found = find_existing_jdk()
    if not found:
        raise RuntimeError(f"Downloaded JDK zip extracted to {jdk_dir}, but java.exe was not found.")
    print(f"[OK] Portable JDK 21 ready: {found}")
    return found


def find_existing_gradle() -> Optional[Path]:
    if IS_WINDOWS:
        wrapper = PROJECT_ROOT / "gradlew.bat"
    else:
        wrapper = PROJECT_ROOT / "gradlew"
    if wrapper.is_file():
        return wrapper

    which_gradle = shutil.which("gradle")
    if which_gradle:
        return Path(which_gradle)

    local_bin = (
        TOOLS_DIR
        / f"gradle-{GRADLE_VERSION}"
        / "bin"
        / ("gradle.bat" if IS_WINDOWS else "gradle")
    )
    if local_bin.is_file():
        return local_bin
    return None


def ensure_gradle() -> Path:
    existing = find_existing_gradle()
    if existing:
        print(f"[OK] Using Gradle: {existing}")
        return existing

    zip_path = TOOLS_DIR / f"gradle-{GRADLE_VERSION}-bin.zip"
    download_file(GRADLE_URL, zip_path, f"Gradle {GRADLE_VERSION}")
    extract_zip(zip_path, TOOLS_DIR)
    zip_path.unlink(missing_ok=True)

    local_bin = (
        TOOLS_DIR
        / f"gradle-{GRADLE_VERSION}"
        / "bin"
        / ("gradle.bat" if IS_WINDOWS else "gradle")
    )
    if not IS_WINDOWS and local_bin.is_file():
        local_bin.chmod(0o755)
    if not local_bin.is_file():
        raise RuntimeError(f"Gradle binary missing after extraction: {local_bin}")
    print(f"[OK] Portable Gradle ready: {local_bin}")
    return local_bin


def find_existing_android_sdk() -> Optional[Path]:
    candidates: list[Path] = []

    local_props = PROJECT_ROOT / "local.properties"
    if local_props.is_file():
        try:
            for line in local_props.read_text(encoding="utf-8", errors="ignore").splitlines():
                if line.strip().startswith("sdk.dir="):
                    raw_dir = line.split("=", 1)[1].strip().replace(r"\:", ":").replace(r"\\", "\\")
                    if raw_dir:
                        candidates.append(Path(raw_dir))
        except Exception:
            pass

    for var in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        val = os.environ.get(var)
        if val:
            candidates.append(Path(val))

    if IS_WINDOWS:
        local_app = os.environ.get("LOCALAPPDATA")
        if local_app:
            candidates.append(Path(local_app) / "Android" / "Sdk")
        for drive in ("C", "D", "E"):
            candidates.append(Path(f"{drive}:\\Android\\Sdk"))
            candidates.append(Path(f"{drive}:\\Sdk"))

    candidates.append(TOOLS_DIR / "android-sdk")

    for candidate in candidates:
        if (candidate / "platforms").is_dir() or (candidate / "cmdline-tools").is_dir():
            return candidate
    return None


def accept_android_sdk_licenses(sdk_root: Path, env: dict[str, str]) -> None:
    sdkmanager = (
        sdk_root
        / "cmdline-tools"
        / "latest"
        / "bin"
        / ("sdkmanager.bat" if IS_WINDOWS else "sdkmanager")
    )
    if not sdkmanager.is_file():
        return

    print("[INFO] Accepting Android SDK licenses and installing platform-tools...")
    yes_input = "y\n" * 60
    subprocess.run(
        [str(sdkmanager), f"--sdk_root={sdk_root}", "--licenses"],
        input=yes_input,
        text=True,
        env=env,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        check=False,
    )
    if not (sdk_root / "platform-tools").is_dir():
        subprocess.run(
            [str(sdkmanager), f"--sdk_root={sdk_root}", "platform-tools"],
            input=yes_input,
            text=True,
            env=env,
            check=False,
        )



def resolve_cmdline_tools_urls() -> list[str]:
    """Resolve Android SDK tools URLs using Google's download redirector."""

    os_tag = "win" if IS_WINDOWS else "linux"
    pattern = re.compile(
        rf"commandlinetools-{os_tag}-(\d+)(?:_latest)?\.zip"
    )

    discovered_builds: list[int] = []

    for source_url in (
        ANDROID_REPO_XML_URL,
        ANDROID_STUDIO_PAGE_URL,
    ):
        try:
            req = urllib.request.Request(
                source_url,
                headers={"User-Agent": "RelayPulse-Builder/1.0"},
            )

            with urllib.request.urlopen(req, timeout=20) as resp:
                body = resp.read().decode("utf-8", errors="ignore")

            discovered_builds.extend(
                int(match)
                for match in pattern.findall(body)
            )

            if discovered_builds:
                break

        except Exception as exc:
            print(f"[WARN] Could not inspect {source_url}: {exc}")

    builds = sorted(set(discovered_builds), reverse=True)

    for fallback in FALLBACK_CMDLINE_BUILDS:
        if int(fallback) not in builds:
            builds.append(int(fallback))

    urls = []

    for build in builds:
        filename = (
            f"commandlinetools-{os_tag}-{build}_latest.zip"
        )

        # Google's download redirector (tested successfully)
        urls.append(
            f"https://redirector.gvt1.com/edgedl/android/"
            f"repository/{filename}"
        )

        # Original Google download endpoint as secondary fallback
        urls.append(
            f"https://dl.google.com/android/repository/{filename}"
        )

    return urls


def ensure_android_sdk(env: dict[str, str]) -> Path:
    existing = find_existing_android_sdk()
    if existing:
        print(f"[OK] Using Android SDK: {existing}")
        accept_android_sdk_licenses(existing, env)
        return existing

    sdk_root = TOOLS_DIR / "android-sdk"
    zip_path = TOOLS_DIR / "cmdline-tools.zip"

    # Support manual offline drop-in: .tools/commandlinetools-*.zip
    manual_zips = sorted(TOOLS_DIR.glob("commandlinetools*.zip"), reverse=True)
    if manual_zips:
        zip_path = manual_zips[0]
        print(f"[OK] Using local archive: {zip_path}")
    else:
        urls = resolve_cmdline_tools_urls()
        last_err: Optional[Exception] = None
        for url in urls:
            try:
                download_file(url, zip_path, "Android SDK Command-Line Tools")
                last_err = None
                break
            except Exception as exc:
                print(f"[WARN] Could not download {url}: {exc}")
                last_err = exc

        if last_err is not None or not zip_path.is_file():
            raise RuntimeError(
                "Could not download Android SDK Command-Line Tools. "
                "Check network connectivity, proxy settings, and download URLs. "
                "You can also place commandlinetools-win-*.zip inside .tools/"
            )

    temp_extract = TOOLS_DIR / "_cmdline_tmp"
    if temp_extract.exists():
        shutil.rmtree(temp_extract)
    extract_zip(zip_path, temp_extract)
    if zip_path.name == "cmdline-tools.zip":
        zip_path.unlink(missing_ok=True)

    # Locate the extracted folder containing bin/sdkmanager(.bat)
    sdkmanager_name = "sdkmanager.bat" if IS_WINDOWS else "sdkmanager"
    extracted_root: Optional[Path] = None
    for candidate in temp_extract.rglob(sdkmanager_name):
        extracted_root = candidate.parent.parent
        break

    if extracted_root is None:
        raise RuntimeError(f"Could not find {sdkmanager_name} inside extracted command-line tools.")

    latest_dir = sdk_root / "cmdline-tools" / "latest"
    if latest_dir.exists():
        shutil.rmtree(latest_dir)
    latest_dir.parent.mkdir(parents=True, exist_ok=True)
    shutil.move(str(extracted_root), str(latest_dir))
    shutil.rmtree(temp_extract, ignore_errors=True)

    if not IS_WINDOWS:
        for script in (latest_dir / "bin").glob("*"):
            script.chmod(0o755)

    accept_android_sdk_licenses(sdk_root, env)
    print(f"[OK] Portable Android SDK ready: {sdk_root}")
    return sdk_root


def ensure_debug_keystore() -> None:
    keystore = PROJECT_ROOT / "debug.keystore"
    b64_file = PROJECT_ROOT / "debug.keystore.base64"
    if not keystore.is_file() and b64_file.is_file():
        print("[INFO] Decoding debug.keystore from debug.keystore.base64...")
        raw = base64.b64decode(b64_file.read_text(encoding="utf-8").strip())
        keystore.write_bytes(raw)


def main() -> int:
    TOOLS_DIR.mkdir(parents=True, exist_ok=True)
    DIST_DIR.mkdir(parents=True, exist_ok=True)

    try:
        jdk_home = ensure_jdk()
        env = os.environ.copy()
        env["JAVA_HOME"] = str(jdk_home)
        env["PATH"] = f"{jdk_home / 'bin'}{os.pathsep}{env.get('PATH', '')}"

        sdk_root = ensure_android_sdk(env)
        env["ANDROID_SDK_ROOT"] = str(sdk_root)
        env["ANDROID_HOME"] = str(sdk_root)

        gradle_bin = ensure_gradle()
        ensure_debug_keystore()

        print(f"[INFO] Running Gradle build: {gradle_bin} :app:assembleDebug")
        result = subprocess.run(
            [str(gradle_bin), ":app:assembleDebug"],
            cwd=str(PROJECT_ROOT),
            env=env,
        )
        if result.returncode != 0:
            print(f"[ERROR] Gradle exited with code {result.returncode}")
            return result.returncode

        if not APK_SOURCE.is_file():
            print(f"[ERROR] Build finished, but APK was not found at {APK_SOURCE}")
            return 1

        shutil.copy2(APK_SOURCE, APK_OUT)
        print(f"[OK] Android APK ready: {APK_OUT}")
        return 0
    except Exception as exc:
        print(f"[ERROR] Android build bootstrap failed: {exc}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
