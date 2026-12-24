"""Run the production airport graph and ATC tests against the compiled mod jar."""
import os
import subprocess
import tempfile
from pathlib import Path
import zipfile
import build_mod

root = Path(build_mod.ROOT)
jar = Path(build_mod.OUT_JAR)
assert jar.is_file(), jar
cp = os.pathsep.join([str(jar)] + build_mod.collect_classpath())
with tempfile.TemporaryDirectory(prefix="sbw-airport-test-") as tmp:
    test = root / "src/test/java/com/yn/sbwautoland/EastAirportTest.java"
    subprocess.run([build_mod.JAVAC, "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", tmp, str(test)], check=True)
    java = str(Path(build_mod.JAVAC).with_name("java.exe"))
    subprocess.run([java, "-cp", os.pathsep.join([tmp, cp]), "com.yn.sbwautoland.EastAirportTest"], check=True)
with zipfile.ZipFile(jar) as archive:
    assert archive.testzip() is None
    assert "com/yn/sbwautoland/TaxiwayGraph.class" in archive.namelist()
    print(f"PASS: ZIP CRC integrity, {len(archive.namelist())} entries, {jar.stat().st_size} bytes")
