"""Run from the project root after build_mod.py. All generated test files stay in build/."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
import build_mod

def run(*args):
    print("RUN", args[-1] if args[0] == sys.executable else args[0], flush=True)
    result = subprocess.run(args, cwd=work, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    try:
        print(result.stdout.decode("utf-8").strip(),flush=True)
    except UnicodeDecodeError:
        print(result.stdout.decode("gbk",errors="replace").strip(),flush=True)
    if result.returncode:
        raise SystemExit(result.returncode)

if __name__ == "__main__":
    work = ROOT / "build" / "m1-tests"
    work.mkdir(exist_ok=True)
    os.environ.update(TEMP=str(work), TMP=str(work), PYTHONDONTWRITEBYTECODE="1")
    tempfile.tempdir = str(work)
    cp = os.pathsep.join([str(work), build_mod.OUT_JAR] + build_mod.collect_classpath())
    tests = sorted((ROOT / "src/test/java").rglob("*Test.java"))
    java = Path(build_mod.JAVAC).with_name("java.exe")
    run(build_mod.JAVAC, "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", work, *tests)
    for test in tests:
        print(test.stem, flush=True)
        extra = []
        if test.stem == "AircraftRuntimeContractTest":
            extra.append(next(Path(build_mod.MODS_DIR).glob("dragonrise_reforge-1.5.1-*.jar")))
        run(java, "-ea", "-cp", cp, "com.yn.sbwautoland."+test.stem, *extra)
    for script in [ROOT / "verify_east_airport.py", *sorted((ROOT / "src/test").glob("verify_*.py"))]:
        run(sys.executable, script)
    print("PASS: all Java and Python suites")
