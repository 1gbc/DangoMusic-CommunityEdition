"""Check the installable distribution of one builder or all builders using Python 3.11+."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
import tomllib
import zipfile


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/release"))
from release_layout import MOD_ID, check_packaged_resources

TARGETS = {
    "1.7.10": (".", "", 8, "mcmod.info", "DangoMusicCE", "legacy"),
    "1.18.2": ("forge-1.18.2", "-1.18.2-forge", 17, "META-INF/mods.toml", "forge/DangoMusicForge", "platform"),
    "1.20.1": ("forge-1.20.1", "-1.20.1-forge", 17, "META-INF/mods.toml", "forge/DangoMusicForge", "platform"),
    "1.21.1": ("neoforge-1.21.1", "+1.21.1-neoforge", 21, "META-INF/neoforge.mods.toml",
               "neoforge/DangoMusicNeoForge", "platform"),
}
PACK_FORMATS = {"1.18.2": 8, "1.20.1": 15, "1.21.1": 34}
FOREIGN = {
    "1.7.10": (b"net/neoforged/", b"org/joml/", b"org/lwjgl/glfw/"),
    "1.18.2": (b"cpw/mods/fml/", b"net/neoforged/", b"org/lwjgl/input/"),
    "1.20.1": (b"cpw/mods/fml/", b"net/neoforged/", b"org/lwjgl/input/"),
    "1.21.1": (b"cpw/mods/fml/", b"net/minecraftforge/", b"org/lwjgl/input/"),
}
SHARED = (
    "BuildInfo", "DangoMusic", "client/ClientMusic", "client/BilibiliRequestHud", "client/HudPointerSession",
    "client/DebugHudSession", "gfx/LyricMatrix", "gfx/WorldLyricCamera", "lyrics/GravityRainLayout",
    "lyrics/WallLyricPlacer", "module/impls/music/DynamicIslandModule", "module/impls/music/LyricsModule",
    "module/impls/music/NearbyModule", "music/MusicPlayer", "music/MusicScreen", "music/BundledApplePlayer",
    "network/NetworkBootstrap", "network/ServerBootstrap", "network/NearbyServer", "network/NearbyClient",
    "network/MusicGroups", "network/RelayDownloadQueue", "shadow/kotlin/Unit",
    "font/CjkFont", "font/FontManager", "font/FontTextures", "font/UiFont", "shader/ShaderManager",
    "shader/ShaderApi", "shader/ShaderCompiler", "shader/LyricProgram", "shader/impls/ui/ShapeShader", "shader/impls/ui/GlassShader",
    "shadow/javazoom/jl/decoder/Decoder", "shadow/jcraft/jorbis/VorbisFile", "shadow/jcraft/jorbis/DangoVorbis",
    "shadow/zxing/qrcode/QRCodeWriter",
)
ASSETS = f"assets/{MOD_ID}/"


def check_metadata(jar, target, version, descriptor):
    files = {spec[3] for spec in TARGETS.values()} & set(jar.namelist())
    if files != {descriptor}:
        raise ValueError(f"Wrong loader metadata: {files}")
    text = jar.read(descriptor).decode("utf-8")
    if target == "1.7.10":
        info = json.loads(text)[0]
        identity = info["modid"], info["version"], info["mcversion"]
    else:
        config = tomllib.loads(text)
        info = config["mods"][0]
        dependencies = {dep["modId"]: dep for dep in config["dependencies"][MOD_ID]}
        loader = "forge" if descriptor == "META-INF/mods.toml" else "neoforge"
        if loader not in dependencies or not dependencies["minecraft"]["versionRange"].startswith(f"[{target},"):
            raise ValueError("Wrong loader or Minecraft version range")
        if loader == "forge" and info.get("displayTest") != "IGNORE_ALL_VERSION":
            raise ValueError("Forge must allow connections without the optional music channel")
        if json.loads(jar.read("pack.mcmeta"))["pack"]["pack_format"] != PACK_FORMATS[target]:
            raise ValueError(f"Wrong resource pack format for Minecraft {target}")
        identity = info["modId"], info["version"], target
    if identity != (MOD_ID, version, target) or version.encode() not in jar.read(f"{MOD_ID}/BuildInfo.class"):
        raise ValueError(f"Wrong version or mod identifier: {identity}")


def check_labels(jar, target):
    directory = ROOT / "core/src/main/resources" / ASSETS / "lang"
    for source in directory.glob("*.lang"):
        if target == "1.7.10":
            if jar.read(ASSETS + "lang/" + source.name).decode("utf-8").splitlines() != \
                    source.read_text(encoding="utf-8").splitlines():
                raise ValueError(f"{source.name} differs from source")
        else:
            expected = dict(line.split("=", 1) for line in source.read_text(encoding="utf-8").splitlines()
                            if line.strip() and not line.lstrip().startswith(("#", "!")))
            converted = json.loads(jar.read(ASSETS + "lang/" + source.stem.lower() + ".json"))
            if converted != expected:
                raise ValueError(f"Converted control names differ from {source.name}")


def check_shaders(jar, target):
    base = ROOT / "opengl/src/main/shaders"
    assets = ASSETS + "shaders/"
    expected = {assets + p.relative_to(base).as_posix() for p in base.rglob("*")
                if p.suffix in (".vert", ".frag")}
    actual = {name for name in jar.namelist() if name.startswith(assets) and not name.endswith("/")}
    if not expected or actual != expected:
        raise ValueError(f"Unexpected shader contents: {sorted(expected ^ actual)}")
    version = "120" if target == "1.7.10" else "150"
    corners = (base / "corners.glsl").read_text(encoding="utf-8").strip()
    for name in expected:
        text = jar.read(name).decode("utf-8").replace("\r\n", "\n")
        if not text.startswith(f"#version {version}\n") or "#include" in text:
            raise ValueError(f"Wrong GLSL version or unresolved header in {name}")
        # Angelica rewrites the shader body for a core profile before the driver expands macros.
        if version == "120" and re.search(r"\bDM_\w+|^\s*#\s*define\b.*\b(?:gl_\w+|texture2D|varying)\b", text, re.M):
            raise ValueError(f"Expand GLSL 120 aliases before Angelica transforms {name}")
        if name.endswith(("/shape.frag", "/glass.frag", "/image.frag")) and corners not in text:
            raise ValueError(f"Shared continuous corners missing in {name}")


def verify(target, version, path=None):
    project, suffix, java, descriptor, entry, backend = TARGETS[target]
    name = f"{MOD_ID}-{version}{suffix}.jar"
    path = path or ROOT / project / "build/libs" / name
    with zipfile.ZipFile(path) as jar:
        entries = jar.namelist()
        names = set(entries)
        if len(names) != len(entries):
            raise ValueError("Duplicate JAR entries")
        check_packaged_resources(jar)
        check_metadata(jar, target, version, descriptor)
        check_labels(jar, target)
        check_shaders(jar, target)
        classes = (*SHARED, entry, backend + "/FreecamScreen")
        required = {f"{MOD_ID}/{cls}.class" for cls in classes}
        required.update(ASSETS + item for item in ("lang/zh_cn.tsv", "icon.png", "fonts/Inter-Regular-cut.ttf",
                                                   "shaders/ui/shape.frag", "shaders/ui/font.vert"))
        if descriptor == "META-INF/mods.toml":
            required.update(f"{MOD_ID}/forge/{name}.class" for name in ("DangoMusicForgeClient", "ForgeClientEvents"))
            # The development shadow JAR also contains all assets, but keeps Mojang method names.
            client = jar.read(f"{MOD_ID}/forge/DangoMusicForgeClient.class")
            if not re.search(rb"m_[0-9]+_", client):
                raise ValueError("Forge client is missing SRG method references. Verify the reobfuscated JAR.")
        if target in ("1.20.1", "1.21.1"):
            required.add(f"{MOD_ID}/platform/GuiGraphicsApi.class")
            if any(name.startswith(f"{MOD_ID}/shadow/joml/") for name in names):
                raise ValueError(f"Minecraft {target} already supplies JOML")
        if target == "1.18.2":
            required.update(("META-INF/LICENSE", f"{MOD_ID}/shadow/joml/Matrix4f.class"))
        elif target == "1.21.1":
            required.add(f"{MOD_ID}/network/NearbyPayload.class")
        if required - names:
            raise ValueError(f"Missing runtime entries: {sorted(required - names)}")
        count = 0
        for item in names:
            if item.endswith(".json"):
                content = jar.read(item).decode("utf-8")
                if "\ufffd" in content:
                    raise ValueError(f"Encoding error in {item}")
                json.loads(content)
            elif item.endswith(".class"):
                data = jar.read(item)
                if data[:4] != b"\xca\xfe\xba\xbe" or int.from_bytes(data[6:8], "big") > java + 44:
                    raise ValueError(f"Invalid class or requires newer than Java {java}: {item}")
                if not item.startswith(MOD_ID + "/") or any(tag in data for tag in FOREIGN[target]):
                    raise ValueError(f"Unrelocated or incompatible class: {item}")
                count += 1
    print(f"{path.name}: Java <= {java}, {count} classes, SHA-256 {hashlib.sha256(path.read_bytes()).hexdigest()}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=[*TARGETS, "all"], nargs="?", default="all")
    parser.add_argument("--jar", type=Path, help="Override the default path for one target")
    args = parser.parse_args()
    if args.jar and args.target == "all":
        parser.error("--jar requires a specific Minecraft version")
    script = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
    version, = re.findall(r'^version\s*=\s*"([^"]+)"', script, re.MULTILINE)
    for target in (TARGETS if args.target == "all" else [args.target]):
        verify(target, version, args.jar)


if __name__ == "__main__":
    main()
