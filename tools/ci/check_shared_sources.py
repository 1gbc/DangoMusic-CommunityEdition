"""Fail if a game dependency leaks into domain code, or an adapter masks a shared file."""

from pathlib import Path
import re


ROOT = Path(__file__).resolve().parents[2]
PURE = ("core", "common")
# List only additional source sets compiled by each game adapter.
ADAPTERS = {
    ".": (),
    "forge-1.18.2": ("modern", "forge"),
    "forge-1.20.1": ("modern", "modern/src/mc120", "forge"),
    "neoforge-1.21.1": ("modern", "modern/src/mc120"),
}
LOADER = r"(?:cpw[./]mods|net[./](?:minecraftforge|neoforged)|serverutils|lwjgl3ify)"
GAME = r"(?:net[./]minecraft|com[./]mojang|org[./](?:lwjgl|joml)|io[./]netty)"
EXCLUDED = {
    "core": re.compile(rf"\b(?:{LOADER}|{GAME})[./]"),
    "common": re.compile(rf"\b(?:{LOADER}|{GAME})[./]"),
    "opengl": re.compile(rf"\b(?:{LOADER}|net[./]minecraft|com[./]mojang|org[./]joml|io[./]netty|org[./]lwjgl[./](?:input|util|glfw))[./]"),
    "modern": re.compile(rf"\b{LOADER}[./]"),
    "modern/src/mc120": re.compile(rf"\b{LOADER}[./]"),
    "forge": re.compile(r"\b(?:cpw[./]mods|net[./]neoforged|serverutils|lwjgl3ify)[./]"),
}


def sources(module):
    main = ROOT / module if "/src/" in module else ROOT / module / "src/main"
    return sorted(p for lang in ("java", "kotlin") for p in (main / lang).rglob("*")
                  if p.suffix in (".kt", ".java"))


def main():
    errors = []
    modules = {}
    for name in (*EXCLUDED, *ADAPTERS):
        files = sources(name)
        if not files:
            errors.append(f"No production sources in {name}")
        modules[name] = []
        for path in files:
            text = path.read_text(encoding="utf-8")
            relative = path.relative_to(ROOT)
            package = re.search(r"(?m)^package\s+([\w.]+)", text)
            if not package:
                errors.append(f"Missing package in {relative}")
                continue
            modules[name].append((package[1] + "." + path.stem, relative))
            forbidden = EXCLUDED.get(name)
            if forbidden:
                for number, line in enumerate(text.splitlines(), 1):
                    if line.lstrip().startswith(("//", "*", "/*")):
                        continue
                    if forbidden.search(line):
                        errors.append(f"{relative}:{number}: platform reference in {name}: {line.strip()}")
        print(f"{name if name != '.' else 'gtnh-1.7.10'}: {len(files)} production source files")

    for adapter, shared in ADAPTERS.items():
        included = (*PURE, "opengl", *shared, adapter)
        seen = {}
        for module in included:
            for key, path in modules[module]:
                if key in seen:
                    errors.append(f"{adapter}: {path} masks {seen[key]}")
                seen[key] = path
    if errors:
        raise SystemExit("\n".join(errors))
    print("Shared source boundaries OK")


if __name__ == "__main__":
    main()
