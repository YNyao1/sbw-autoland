"""Compile and launch the local 2D Pathfinding & Multi-Runway Web Workbench."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import webbrowser

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
import build_mod

WEB_DIR = ROOT / "tools" / "pathfinding-web"
SERVER_SRC = WEB_DIR / "PathfindingWebServer.java"
OUT_DIR = ROOT / "build" / "pathfinding-web-classes"
MOD_SNAPSHOT = OUT_DIR / f"mod-snapshot-{os.getpid()}.jar"


def ensure_compiled():
    if not Path(build_mod.OUT_JAR).exists():
        print("Mod jar missing, running build_mod.py first...")
        build_mod.main()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    # Wait briefly if another build_mod.py is mid-write
    import zipfile
    for _ in range(10):
        try:
            shutil.copy2(build_mod.OUT_JAR, MOD_SNAPSHOT)
            with zipfile.ZipFile(MOD_SNAPSHOT, "r") as zf:
                zf.namelist()
            break
        except Exception:
            time.sleep(0.4)
    cp = os.pathsep.join([str(MOD_SNAPSHOT)] + build_mod.collect_classpath())
    cmd = [
        build_mod.JAVAC,
        "--release", "17",
        "-encoding", "UTF-8",
        "-proc:none",
        "-cp", cp,
        "-d", str(OUT_DIR),
        str(SERVER_SRC),
    ]
    print("Compiling PathfindingWebServer.java...")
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
    java = str(Path(build_mod.JAVAC).with_name("java.exe"))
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
