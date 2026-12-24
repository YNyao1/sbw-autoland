"""Compile and launch the local 2D Pathfinding & Multi-Runway Web Workbench."""
import glob
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import webbrowser
import zipfile

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

WEB_DIR = ROOT / "tools" / "pathfinding-web"
SERVER_SRC = WEB_DIR / "PathfindingWebServer.java"
OUT_DIR = ROOT / "build" / "pathfinding-web-classes"
MOD_SNAPSHOT = OUT_DIR / f"mod-snapshot-{os.getpid()}.jar"


def find_mod_jar() -> Path | None:
    libs_dir = ROOT / "build" / "libs"
    if libs_dir.is_dir():
        candidates = sorted(
            (p for p in libs_dir.glob("sbw-autoland-*.jar")
             if not p.name.endswith(("-sources.jar", "-javadoc.jar"))),
            key=lambda p: p.stat().st_mtime,
            reverse=True,
        )
        if candidates:
            return candidates[0]
    legacy = ROOT / "build" / "sbw-autoland-1.0.0.jar"
    if legacy.is_file():
        return legacy
    return None


def find_java_tool(name: str) -> str:
    exe = f"{name}.exe" if os.name == "nt" else name
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = Path(java_home) / "bin" / exe
        if cand.is_file():
            return str(cand)
    found = shutil.which(exe)
    if found:
        return found
    try:
        import build_mod
        cand = Path(build_mod.JAVAC).with_name(exe)
        if cand.is_file():
            return str(cand)
    except Exception:
        pass
    return exe


def collect_extra_classpath() -> list[str]:
    cp: list[str] = []
    # Prefer Gradle cache gson jar if available
    gradle_cache = Path.home() / ".gradle" / "caches" / "modules-2" / "files-2.1" / "com.google.code.gson" / "gson"
    if gradle_cache.is_dir():
        gson_jars = sorted(gradle_cache.rglob("gson-*.jar"))
        if gson_jars:
            cp.append(str(gson_jars[-1]))
    # Fallback to build_mod classpath if present (for legacy MC library lookup)
    if not cp:
        try:
            import build_mod
            cp.extend(build_mod.collect_classpath())
        except Exception:
            pass
    return cp


def ensure_compiled() -> str:
    mod_jar = find_mod_jar()
    if mod_jar is None:
        print("Mod jar missing, running Gradle build (jar) first...")
        gradlew = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
        res = subprocess.run([gradlew, "jar"], cwd=str(ROOT))
        if res.returncode != 0:
            sys.exit(res.returncode)
        mod_jar = find_mod_jar()
        if mod_jar is None:
            raise FileNotFoundError("Could not locate built sbw-autoland-*.jar in build/libs/")

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    # Wait briefly if a build is mid-write
    for _ in range(10):
        try:
            shutil.copy2(mod_jar, MOD_SNAPSHOT)
            with zipfile.ZipFile(MOD_SNAPSHOT, "r") as zf:
                zf.namelist()
            break
        except Exception:
            time.sleep(0.4)

    cp = os.pathsep.join([str(MOD_SNAPSHOT)] + collect_extra_classpath())
    javac = find_java_tool("javac")
    cmd = [
        javac,
        "--release", "17",
        "-encoding", "UTF-8",
        "-proc:none",
        "-cp", cp,
        "-d", str(OUT_DIR),
        str(SERVER_SRC),
    ]
    print(f"Compiling PathfindingWebServer.java against {mod_jar.name}...")
    res = subprocess.run(cmd, capture_output=True, encoding="utf-8", errors="replace")
    if res.stdout:
        print(res.stdout)
    if res.stderr:
        print(res.stderr)
    if res.returncode != 0:
        sys.exit(res.returncode)
    return cp


def main():
    port = 8765
    no_open = "--no-open" in sys.argv
    for i, a in enumerate(sys.argv):
        if a == "--port" and i + 1 < len(sys.argv):
            port = int(sys.argv[i + 1])

    cp = ensure_compiled()
    full_cp = os.pathsep.join([str(OUT_DIR), cp])
    java = find_java_tool("java")
    cmd = [
        java,
        "-cp", full_cp,
        "com.yn.sbwautoland.PathfindingWebServer",
        "--port", str(port),
        "--web-dir", str(WEB_DIR),
    ]
    print(f"Starting Pathfinding Web Server on http://127.0.0.1:{port} ...")
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    url = f"http://127.0.0.1:{port}"
    try:
        for line in proc.stdout:
            print(line, end="", flush=True)
            if line.startswith("PATHFINDING_WEB_READY "):
                url = line.strip().split(" ", 1)[1]
                if not no_open:
                    time.sleep(0.2)
                    webbrowser.open(url)
    except KeyboardInterrupt:
        proc.terminate()


if __name__ == "__main__":
    main()
