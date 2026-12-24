"""Inspect the built artifact and the same local SBW dependency used by javac."""
from pathlib import Path
import hashlib
import json
import re
import tomllib
from zipfile import ZipFile

root = Path(__file__).resolve().parents[2]
jar = root / "build/sbw-autoland-1.0.0.jar"
args = (root / "build/javac_args.txt").read_text("utf-8").splitlines()
assert args[:2] == ["--release", "17"]
classpath = [Path(p) for p in args[6].strip('"').split(";")]
sbw = next(p for p in classpath if p.name.startswith("superbwarfare-0.8.9.2-"))
with ZipFile(sbw) as z:
    immune = json.loads(z.read("data/superbwarfare/tags/damage_type/vehicle_immune.json"))["values"]
    ids = {e["id"] if isinstance(e, dict) else e for e in immune}
    assert "minecraft:in_wall" in ids and "sbw_autoland:c2_impact" not in ids

def invalid_constant(value):
    raise ValueError(value)

with ZipFile(jar) as z:
    assert z.testzip() is None
    entries = set(z.namelist())
    assert len(entries) == len(z.namelist())
    files = {p.relative_to(folder).as_posix(): p for folder in
             (root / "build/classes", root / "src/main/resources")
             for p in folder.rglob("*") if p.is_file()}
    assert entries == set(files), entries ^ set(files)
    docs = {}
    classes = 0
    for name, path in files.items():
        data = z.read(name)
        assert data == path.read_bytes(), name
        if name.endswith((".json", ".mcmeta")):
            docs[name] = json.loads(data, parse_constant=invalid_constant)
        if name.endswith(".class"):
            assert data[:4] == bytes.fromhex("cafebabe") and int.from_bytes(data[6:8], "big") == 61, name
            classes += 1
    assert classes and docs["data/sbw_autoland/damage_type/c2_impact.json"]["scaling"] == "never"
    loot = "data/sbw_autoland/loot_tables/blocks/"
    assert not docs[loot+"c2_panel.json"].get("pools")
    for block in ("c2_readiness","c2_strategic"):
        pool, = docs[loot+block+".json"]["pools"]
        item, = pool["entries"]
        assert item["name"] == "sbw_autoland:"+block and pool["rolls"] == 1
    mod = tomllib.loads(z.read("META-INF/mods.toml").decode())
    deps = {d["modId"]: d for d in mod["dependencies"]["sbw_autoland"]}
    for key in ("minecraft", "forge", "superbwarfare"):
        assert deps[key]["mandatory"] and deps[key]["side"] == "BOTH"
    assert "carpet" not in deps
    assert deps["dragonrise_reforge"]["mandatory"] is False
    assert deps["ashvehicle"]["mandatory"] is False
    def vkey(s):
        return tuple(int(p) for p in re.split(r"[.\-]", s) if p.isdigit())
    def version_in_range(ver, rng):
        lo, hi = rng.strip("[]()").split(",")
        v = vkey(ver)
        if lo and v < vkey(lo):
            return False
        if hi and v >= vkey(hi):
            return False
        return True
    assert version_in_range("47.4.20", deps["forge"]["versionRange"]), deps["forge"]["versionRange"]
    assert version_in_range("0.8.9.2", deps["superbwarfare"]["versionRange"])
    assert version_in_range("1.20.1-4.6-8.9", deps["ashvehicle"]["versionRange"])
    mixins = docs["sbw_autoland.mixins.json"]
    assert mixins["required"] and mixins["compatibilityLevel"] == "JAVA_17"
    pkg = "com/yn/sbwautoland/"
    client_only = {"AirportPlannerScreen", "AirportSurveyorClientRenderer", "C2Client", "C2DisplayRenderer",
                   "ClientBridge", "ClientKeyMappings", "JourneyMapTileLoader", "KuangbiaoClientRenderer",
                   "ParachuteClientRenderer", "TacticalStrikeMapScreen", *("mixin/"+m for m in mixins["client"])}
    checked = 0
    for name in entries:
        if not (name.startswith(pkg) and name.endswith(".class")):
            continue
        rel = name[len(pkg):-len(".class")]
        top = rel.split("$")[0]
        if top in client_only:
            continue
        code = z.read(name)
        assert b"net/minecraft/client/" not in code, f"dedicated-server class references client: {rel}"
        checked += 1
    for target in ["SbwAutoLandMod", "C2Server", "C2Wire", "C2Display", "NetworkHandler", "ModItems",
                   *("mixin/"+m for m in mixins["mixins"])]:
        code = z.read(pkg+target+".class")
        assert b"net/minecraft/client/renderer/" not in code and b"C2DisplayRenderer" not in code, target
    assert all(pkg+"mixin/"+m+".class" in entries for m in mixins["client"])
    assert checked > 60, checked
    print(f"PASS ZIP CRC and contents {len(entries)} entries, {len(docs)} JSON/mcmeta, {classes} classes major=61")
    print(f"PASS SBW immunity tag, damage type, single screen loot, Forge dependencies; {checked} common classes free of net.minecraft.client references")
print("SHA256",hashlib.sha256(jar.read_bytes()).hexdigest())
