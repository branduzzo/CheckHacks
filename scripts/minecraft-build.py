import concurrent.futures
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parent.parent
BUILD = ROOT / "minecraft/build"
VERSIONS = ("26.1", "26.1.1", "26.1.2", "26.2", "26.3", "26.4")
if len(sys.argv) > 1:
    VERSIONS = (sys.argv[1],)

def get(url, path):
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix(".tmp")
        subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location", "--retry", "3",
                        url, "-o", str(temporary)], check=True)
        temporary.replace(path)
    return path

def get_json(url, name):
    return json.loads(get(url, BUILD / name).read_bytes())

def server_classpath(version, url):
    bundle = get(url, BUILD / version / "server.jar")
    runtime = BUILD / version / "runtime"
    with zipfile.ZipFile(bundle) as jar:
        for entry in jar.namelist():
            if entry.endswith(".jar") and entry.startswith(("META-INF/versions/", "META-INF/libraries/")):
                path = Path(entry).relative_to("META-INF")
                output = runtime / path
                if not output.exists():
                    output.parent.mkdir(parents=True, exist_ok=True)
                    output.write_bytes(jar.read(entry))
    return sorted(runtime.rglob("*.jar"))

def sources(directory):
    return sorted(directory.rglob("*.java"))

def output_mod(version, platform, classes):
    release = (ROOT / "VERSION").read_text().strip()
    output = ROOT / "dist" / f"checkhacks-{platform}-{release}+mc{version}.jar"
    output.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as jar:
        for file in sorted(classes.rglob("*.class")):
            jar.write(file, file.relative_to(classes))
        for resources in (ROOT / "minecraft/src/main/resources", ROOT / platform / "src/main/resources"):
            for file in sorted(resources.rglob("*")):
                if file.is_file():
                    data = file.read_text().replace("@VERSION@", release).replace("@MINECRAFT@", version).replace("@JAVA@", "25")
                    if file.name == "checkhacks.mixins.json":
                        data = data.replace('  "refmap": "checkhacks.refmap.json",\n', "")
                    jar.writestr(file.relative_to(resources).as_posix(), data)
        defaults = ROOT / "bukkit/src/main/resources"
        for name in ("config.yml", "checkhacks.yml", "checklang.yml", "checkbypass.yml", "web/editor.html"):
            jar.write(defaults / name, name)
        for file in sorted((defaults / "messages").glob("*.yml")):
            jar.write(file, file.relative_to(defaults))
        with zipfile.ZipFile(BUILD / "snakeyaml.jar") as yaml:
            for entry in yaml.namelist():
                if entry.startswith("org/yaml/") and not entry.endswith("/"):
                    jar.writestr(entry, yaml.read(entry))
        with zipfile.ZipFile(BUILD / "sqlite-jdbc.jar") as sqlite:
            for entry in sqlite.namelist():
                if entry.startswith("org/sqlite/") and not entry.endswith("/"):
                    jar.writestr(entry, sqlite.read(entry))
        jar.write(ROOT / "LICENSE", "LICENSE")
    print(output)

def build(version, url, mixin, fml):
    version_dir = BUILD / version
    dependencies = server_classpath(version, url)
    dependencies.extend((mixin, BUILD / "snakeyaml.jar"))
    classes = version_dir / "classes"
    shutil.rmtree(classes, ignore_errors=True)
    classes.mkdir()
    dialect = "modern" if version in ("26.3", "26.4") else "legacy"
    java = sources(ROOT / "common/src/main/java") + sources(ROOT / "minecraft/src/main/java")
    java += sources(ROOT / "minecraft/src" / dialect / "java")
    commands = "commands26" if version == "26.4" else "commandsLegacy"
    java += sources(ROOT / "minecraft/src" / commands / "java")
    subprocess.run(["javac", "--release", "25", "-proc:none", "-cp", os.pathsep.join(map(str, dependencies)),
                    "-d", str(classes), *map(str, java)], check=True)
    output_mod(version, "fabric", classes)
    if version == "26.4":
        subprocess.run(["javac", "--release", "25", "-proc:none", "-cp", os.pathsep.join(map(str, [*dependencies, classes, fml, BUILD / "neoforge-api.jar"])),
                        "-d", str(classes), *map(str, sources(ROOT / "neoforge/src/main/java"))], check=True)
        output_mod(version, "neoforge", classes)

manifest = get_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", "manifest.json")
urls = {row["id"]: row["url"] for row in manifest["versions"]}
mixin_version = "0.17.5+mixin.0.8.7"
mixin = get(f"https://maven.fabricmc.net/net/fabricmc/sponge-mixin/{mixin_version}/sponge-mixin-{mixin_version}.jar",
            BUILD / "mixin.jar")
get("https://repo.maven.apache.org/maven2/org/xerial/sqlite-jdbc/3.45.3.0/sqlite-jdbc-3.45.3.0.jar",
    BUILD / "sqlite-jdbc.jar")
get("https://repo.maven.apache.org/maven2/org/yaml/snakeyaml/2.4/snakeyaml-2.4.jar", BUILD / "snakeyaml.jar")
get("https://maven.neoforged.net/releases/net/neoforged/mergetool/2.0.0/mergetool-2.0.0-api.jar",
    BUILD / "neoforge-api.jar")
fml = get("https://maven.neoforged.net/releases/net/neoforged/fancymodloader/loader/13.0.0/loader-13.0.0.jar",
          BUILD / "fml.jar")
with concurrent.futures.ThreadPoolExecutor(max_workers=3) as executor:
    work = []
    for version in VERSIONS:
        metadata = get_json(urls[version], f"{version}.json")
        if os.environ.get("CHECKHACKS_DOWNLOAD_ONLY"):
            work.append(executor.submit(server_classpath, version, metadata["downloads"]["server"]["url"]))
        else:
            work.append(executor.submit(build, version, metadata["downloads"]["server"]["url"], mixin, fml))
    for job in work:
        job.result()
