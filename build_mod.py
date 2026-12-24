import glob
import json
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = r"d:\Gemini\sbw-autoland"
SRC_JAVA = os.path.join(ROOT, "src", "main", "java")
SRC_RES = os.path.join(ROOT, "src", "main", "resources")
BUILD_DIR = os.path.join(ROOT, "build")
CLASSES_DIR = os.path.join(BUILD_DIR, "classes")
OUT_JAR = os.path.join(BUILD_DIR, "sbw-autoland-1.0.0.jar")

JAVAC = r"D:\Android\jdk21\bin\javac.exe"
MC_ROOT = r"F:\MC\.minecraft"
LIB_ROOT = os.path.join(MC_ROOT, "libraries")
MODS_DIR = os.path.join(MC_ROOT, "versions", "1.20.1-Forge_47.4.20", "mods")
VER_JSON = os.path.join(MC_ROOT, "versions", "1.20.1-Forge_47.4.20", "1.20.1-Forge_47.4.20.json")


def collect_classpath():
    cp = []
    # 1. Core MC 1.20.1 SRG + Forge 47.4.20 client & universal
    priority_jars = [
        os.path.join(LIB_ROOT, r"net\minecraftforge\forge\1.20.1-47.4.20\forge-1.20.1-47.4.20-client.jar"),
        os.path.join(LIB_ROOT, r"net\minecraftforge\forge\1.20.1-47.4.20\forge-1.20.1-47.4.20-universal.jar"),
        os.path.join(LIB_ROOT, r"net\minecraftforge\fmlcore\1.20.1-47.4.20\fmlcore-1.20.1-47.4.20.jar"),
        os.path.join(LIB_ROOT, r"net\minecraftforge\fmlloader\1.20.1-47.4.20\fmlloader-1.20.1-47.4.20.jar"),
        os.path.join(LIB_ROOT, r"net\minecraftforge\javafmllanguage\1.20.1-47.4.20\javafmllanguage-1.20.1-47.4.20.jar"),
        os.path.join(LIB_ROOT, r"net\minecraft\client\1.20.1-20230612.114412\client-1.20.1-20230612.114412-srg.jar"),
        os.path.join(MODS_DIR, "superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar"),
        os.path.join(MODS_DIR, "forge-carpet-1.20.1-1.0.8+v251027.jar"),
        os.path.join(MODS_DIR, "kotlinforforge-4.12.0-all.jar"),
    ]
    for p in priority_jars:
        if os.path.exists(p):
            cp.append(p)
        else:
            print("WARNING missing priority jar:", p)

    # The target SBW jar embeds SimpleBedrockModel; compile against the exact runtime API.
    sbw = os.path.join(MODS_DIR, "superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar")
    with zipfile.ZipFile(sbw) as embedded:
        for member in embedded.namelist():
            if member.startswith("META-INF/jarjar/simplebedrockmodel-") and member.endswith(".jar"):
                dependency_dir = os.path.join(BUILD_DIR, "dependencies")
                os.makedirs(dependency_dir, exist_ok=True)
                dependency = os.path.join(dependency_dir, os.path.basename(member))
                with open(dependency, "wb") as output:
                    output.write(embedded.read(member))
                cp.append(dependency)
                with zipfile.ZipFile(dependency) as model_runtime:
                    for nested in model_runtime.namelist():
                        if nested.startswith("META-INF/jarjar/mae-") and nested.endswith(".jar"):
                            mae = os.path.join(dependency_dir, os.path.basename(nested))
                            with open(mae, "wb") as output:
                                output.write(model_runtime.read(nested))
                            cp.append(mae)

    # 2. All libraries declared in 1.20.1-Forge_47.4.20.json
    if os.path.exists(VER_JSON):
        with open(VER_JSON, encoding="utf-8") as f:
            vdata = json.load(f)
        for lib in vdata.get("libraries", []):
            art = lib.get("downloads", {}).get("artifact", {})
            rel = art.get("path")
            if rel:
                full = os.path.join(LIB_ROOT, rel.replace("/", os.sep))
                if os.path.exists(full) and full not in cp:
                    cp.append(full)
            else:
                name = lib.get("name", "")
                parts = name.split(":")
                if len(parts) >= 3:
                    grp, aid, ver = parts[0], parts[1], parts[2]
                    cand = os.path.join(LIB_ROOT, grp.replace(".", os.sep), aid, ver, f"{aid}-{ver}.jar")
                    if os.path.exists(cand) and cand not in cp:
                        cp.append(cand)

    # 3. Ensure sponge-mixin is present for @Mixin annotations
    mixin_jars = sorted(glob.glob(os.path.join(LIB_ROOT, r"org\spongepowered\mixin\**\*.jar"), recursive=True))
    if not mixin_jars:
        mixin_jars = sorted(glob.glob(os.path.join(LIB_ROOT, r"net\fabricmc\sponge-mixin\**\*.jar"), recursive=True))
    if mixin_jars:
        cp.append(mixin_jars[-1])

    return cp


def main():
    if os.path.exists(CLASSES_DIR):
        shutil.rmtree(CLASSES_DIR)
    os.makedirs(CLASSES_DIR, exist_ok=True)

    java_files = sorted(glob.glob(os.path.join(SRC_JAVA, "**", "*.java"), recursive=True))
    cp = collect_classpath()
    print(f"Compiling {len(java_files)} java files with {len(cp)} classpath jars...")

    args_file = os.path.join(BUILD_DIR, "javac_args.txt")
    with open(args_file, "w", encoding="utf-8") as f:
        f.write("--release\n17\n")
        f.write("-proc:none\n")
        f.write("-encoding\nUTF-8\n")
        f.write("-cp\n")
        f.write('"' + ";".join(cp).replace("\\", "/") + '"\n')
        f.write("-d\n")
        f.write('"' + CLASSES_DIR.replace("\\", "/") + '"\n')
        for jf in java_files:
            f.write('"' + jf.replace("\\", "/") + '"\n')

    res = subprocess.run([JAVAC, f"@{args_file}"], capture_output=True, encoding="gbk", errors="replace")
    if res.stdout:
        print(res.stdout)
    if res.stderr:
        print(res.stderr)
    if res.returncode != 0:
        sys.exit(res.returncode)

    print("Compile succeeded! Packaging jar...")
    with zipfile.ZipFile(OUT_JAR, "w", zipfile.ZIP_DEFLATED) as zf:
        # Write MANIFEST.MF first
        manifest_src = os.path.join(SRC_RES, "META-INF", "MANIFEST.MF")
        zf.write(manifest_src, "META-INF/MANIFEST.MF")

        # Other resources
        for dirpath, _, filenames in os.walk(SRC_RES):
            for fn in filenames:
                full = os.path.join(dirpath, fn)
                rel = os.path.relpath(full, SRC_RES).replace("\\", "/")
                if rel == "META-INF/MANIFEST.MF":
                    continue
                zf.write(full, rel)

        # Compiled classes
        for dirpath, _, filenames in os.walk(CLASSES_DIR):
            for fn in filenames:
                full = os.path.join(dirpath, fn)
                rel = os.path.relpath(full, CLASSES_DIR).replace("\\", "/")
                zf.write(full, rel)

    print(f"Built: {OUT_JAR} ({os.path.getsize(OUT_JAR)} bytes)")


if __name__ == "__main__":
    main()
