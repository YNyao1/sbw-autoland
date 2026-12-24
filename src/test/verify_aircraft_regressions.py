"""Regression checks for the supplied DragonRise and SBW versions."""
import json
import re
import subprocess
import tomllib
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODS = Path(r"F:/MC/.minecraft/versions/1.20.1-Forge_47.4.20/mods")
SOURCE = ROOT / "src/main"
JAVA = SOURCE / "java/com/yn/sbwautoland"
RES = SOURCE / "resources"

class AircraftRegressions(unittest.TestCase):
    def test_c2_packaged_contract(self):
        with zipfile.ZipFile(ROOT / "build/sbw-autoland-1.0.0.jar") as jar:
            for block in ("c2_readiness","c2_strategic","c2_panel"):
                variants=json.loads(jar.read(f"assets/sbw_autoland/blockstates/{block}.json"))["variants"]
                self.assertEqual(len(variants),60 if block=="c2_panel" else 4)
                for facing in ("north","east","south","west"):
                    for cell in range(15) if block=="c2_panel" else [2]:
                        key=f"facing={facing}"+(f",cell={cell}" if block=="c2_panel" else "")
                        model=variants[key]["model"].split(":")[1]
                        self.assertIn("elements",json.loads(jar.read(f"assets/sbw_autoland/models/{model}.json")))
                if block!="c2_panel":
                    self.assertIn(f"assets/sbw_autoland/models/item/{block}.json",jar.namelist())
            for cls in ["C2Display","C2DisplayEntity","C2DisplayRenderer","C2Server","C2Client","C2WorldState"]:
                self.assertIn("com/yn/sbwautoland/"+cls+".class",jar.namelist())

    def test_mission_safety_seams(self):
        for path in JAVA.rglob("*.java"):
            source=path.read_text(encoding="utf8")
            self.assertNotRegex(source,r"\.m_(8602|8902)_\(")
            if path.stem in ("CasFlightDirector","KuangbiaoNukeManager","EngagementPolicy"):
                self.assertNotRegex(source,r"\.m_(7967|7731|7471|46597|46961)_\(|\.vehicleShoot\(|\.tryShoot\(")
        self.assertNotIn("warpPlaneWithCargo",(JAVA/"AirdropSortieManager.java").read_text(encoding="utf8"))
        self.assertIn("C2Server.consumeNuclear",(JAVA/"CasMissionManager.java").read_text(encoding="utf8"))
        self.assertIn("C2Policy.writable",(JAVA/"C2Server.java").read_text(encoding="utf8"))

    def test_every_packaged_mixin_target(self):
        built = ROOT / "build/sbw-autoland-1.0.0.jar"
        sbw = next(MODS.glob("superbwarfare-0.8.9.2-*.jar"))
        mc = Path(r"F:/MC/.minecraft/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar")
        javap = Path(r"D:/Android/jdk21/bin/javap.exe")
        targets = {}
        for jar_path in (sbw, mc):
            with zipfile.ZipFile(jar_path) as jar:
                targets.update({n[:-6].replace("/", "."): jar_path for n in jar.namelist() if n.endswith(".class")})
        cache = {}
        def inspect(jar, cls):
            key = (jar, cls)
            if key not in cache:
                cache[key] = subprocess.check_output([str(javap), "-classpath", str(jar), "-p", "-s", "-c", cls], text=True, encoding="utf-8", errors="replace")
            return cache[key]
        with zipfile.ZipFile(built) as jar:
            self.assertIsNone(jar.testzip())
            cfg = json.loads(jar.read("sbw_autoland.mixins.json"))
            names = cfg["mixins"] + cfg["client"]
        count = 0
        for name in names:
            code = (JAVA / "mixin" / (name + ".java")).read_text(encoding="utf-8")
            annotation = re.search(r"@Mixin\((.*?)\)\s*public", code, re.S)[1]
            if "targets" in annotation:
                classes = re.findall(r'"([^" ]+)"', annotation)
            else:
                short = re.search(r"value\s*=\s*(\w+)\.class", annotation)[1]
                classes = [re.search(r"import ([\w.]+\." + short + r");", code)[1]]
            selectors = []
            for m in re.finditer(r'@(Inject|Redirect)\(method\s*=\s*(\{[^}]+\}|"[^"]+")', code, re.S):
                selectors.extend(re.findall(r'"([^"]+)"', m[2]))
            for cls in classes:
                self.assertIn(cls, targets, cls)
                native = inspect(targets[cls], cls)
                methods = re.findall(r"^  (?:public|private|protected).*?\b([\w$]+)\([^\n]*\);\s*\n    descriptor: (\S+)", native, re.M)
                for selector in selectors:
                    method, paren, descriptor = selector.partition("(")
                    self.assertTrue(any(n == method and (not paren or d == paren + descriptor) for n, d in methods), f"{name} -> {cls}.{selector}")
                    count += 1
                for field in re.findall(r'@Accessor\("([^"]+)"\)', code):
                    self.assertRegex(native, rf"\b{field};\s*\n    descriptor:", f"{name}.{field}")
                    count += 1
            compiled = subprocess.check_output([str(javap), "-classpath", str(built), "-v", "-p", "com.yn.sbwautoland.mixin." + name], text=True, encoding="utf-8", errors="replace")
            for selector in selectors:
                self.assertIn(selector, compiled, name)
        print(f"Verified {len(names)} packaged mixins, {count} method/field selectors against actual dependency bytecode")

    def test_native_regression_seams(self):
        built = ROOT / "build/sbw-autoland-1.0.0.jar"
        with zipfile.ZipFile(built) as jar:
            gear = json.loads(jar.read("assets/sbw_autoland/aircraft_gear.json"))
            for plane in ("f14", "q5"):
                self.assertIn("bones", gear[plane])
            kb = json.loads(jar.read("assets/sbw_autoland/kuangbiao_weapon.json"))
            self.assertEqual(kb["Magazine"], 1)
            self.assertEqual(kb["AmmoType"], "sbw_autoland:kuangbiao_bomb")
            self.assertFalse(kb["SeekWeaponInfo"]["CanGuidedByRadar"])
            for item in ("kuangbiao_cradle", "kuangbiao_bomb"):
                self.assertIn("assets/sbw_autoland/models/item/" + item + ".json", jar.namelist())
                self.assertIn("assets/sbw_autoland/textures/item/" + item + ".png", jar.namelist())
            metadata = tomllib.loads(jar.read("META-INF/mods.toml").decode())
            self.assertEqual(next(it["ordering"] for it in metadata["dependencies"]["sbw_autoland"] if it["modId"] == "dragonrise_reforge"), "AFTER")
        sbw = next(MODS.glob("superbwarfare-0.8.9.2-*.jar"))
        def bytecode(name):
            return subprocess.check_output([r"D:/Android/jdk21/bin/javap.exe", "-classpath", str(sbw), "-p", "-c", "-s", "com.atsuishio.superbwarfare." + name], text=True, encoding="utf-8", errors="replace")
        self.assertIn("private transient java.lang.String id;", bytecode("data.vehicle.DefaultVehicleData"))
        self.assertIn("Method com/atsuishio/superbwarfare/data/vehicle/DefaultVehicleData.copy:", bytecode("data.vehicle.VehicleData"))
        self.assertEqual(bytecode("client.overlay.VehicleHudOverlay").count("GunData.countBackupAmmo:(Lnet/minecraft/world/entity/Entity;)I"), 1)
        native = bytecode("entity.vehicle.base.VehicleEntity")
        self.assertLess(native.index("Method travel:()V"), native.index("DefaultVehicleData.getGravity:()D"))
        self.assertLess(native.index("DefaultVehicleData.getGravity:()D"), native.index("Method m_6478_:(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V", native.index("DefaultVehicleData.getGravity:()D")))

if __name__ == "__main__":
    unittest.main()
