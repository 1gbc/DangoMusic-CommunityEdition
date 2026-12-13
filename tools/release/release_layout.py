"""Names and JAR checks shared by the release packager and verifier.

Everything that depends on the mod id or the version lives here, so the two scripts
cannot drift apart and no version number is written into either of them.
"""
import io
import json
from pathlib import Path
import re
import zipfile

MOD_ID = 'dangomusicce'
# GitHub Releases carry formal versions only; development builds stay local.
FORMAL_VERSION = re.compile(r'[0-9]+\.[0-9]+\.[0-9]+')

# Builder directory, filename suffix, Java target, metadata, entry point and client package.
TARGETS = {
    "1.7.10": (".", "", 8, "mcmod.info", "DangoMusicCE", "legacy"),
    "1.18.2": ("forge-1.18.2", "-1.18.2-forge", 17, "META-INF/mods.toml", "forge/DangoMusicForge", "platform"),
    "1.20.1": ("forge-1.20.1", "-1.20.1-forge", 17, "META-INF/mods.toml", "forge/DangoMusicForge", "platform"),
    "1.21.1": ("neoforge-1.21.1", "+1.21.1-neoforge", 21, "META-INF/neoforge.mods.toml",
               "neoforge/DangoMusicNeoForge", "platform"),
}

JAR_LICENSES = [
    'META-INF/LICENSE-DangoMusic-GPL-3.0.txt',
    'META-INF/NOTICE-DangoMusic.txt',
    'META-INF/licenses/Kotlin-Apache-2.0.txt',
    'META-INF/licenses/JLayer-LGPL-2.1.txt',
    'META-INF/licenses/JOrbis-LGPL-2.1.txt',
    'assets/' + MOD_ID + '/fonts/Inter-LICENSE.txt',
]

# Windows helpers shipped inside the JAR: archive path -> (runtime config, files that must be present).
BUNDLED_HELPERS = {
    'assets/' + MOD_ID + '/apple-player/windows-x64.zip': (
        'DangoApplePlayer.runtimeconfig.json',
        ['DangoApplePlayer.exe', 'DangoApplePlayer.dll', 'DangoApplePlayer.deps.json', 'WebView2Loader.dll',
         'licenses/DangoMusic-GPL-3.0.txt', 'licenses/WebView2-SDK-LICENSE.txt',
         'licenses/WebView2-SDK-NOTICE.txt'],
    ),
    'assets/' + MOD_ID + '/bilibili-live/windows-x64.zip': (
        'BilibiliLiveHelper.runtimeconfig.json',
        ['BilibiliLiveHelper.exe', 'BilibiliLiveHelper.dll', 'BilibiliLiveHelper.deps.json'],
    ),
}


def require_formal_version(version):
    if not FORMAL_VERSION.fullmatch(version):
        raise ValueError('Release assets are built for formal versions such as 0.6.7, not ' + repr(version))
    return version


def jar_name(version, target):
    return MOD_ID + '-' + version + TARGETS[target][1] + '.jar'


def jar_path(version, target):
    return Path(TARGETS[target][0]) / 'build/libs' / jar_name(version, target)


def source_bundle_name(version):
    return MOD_ID + '-' + version + '-source-bundle.zip'


def source_root(version):
    return 'DangoMusic-CE-' + version + '/'


def declares_version(build_script, version):
    """True when build.gradle.kts declares exactly this version."""
    return re.findall(r'^version[ \t]*=[ \t]*"([^"]*)"[ \t]*$', build_script, re.MULTILINE) == [version]


def check_packaged_resources(jar):
    """Verify the same licenses, runtime policy and helper files for every loader."""
    names = set(jar.namelist())
    missing = [name for name in JAR_LICENSES if name not in names]
    if missing:
        raise ValueError('JAR lacks license files: ' + ', '.join(missing))
    if any('DangoCodecRebuildProbe' in name for name in names):
        raise ValueError('JAR contains the codec rebuild probe; build without --probe')
    for path, (runtime_config, required) in BUNDLED_HELPERS.items():
        if path not in names:
            raise ValueError('JAR lacks the bundled helper ' + path)
        with zipfile.ZipFile(io.BytesIO(jar.read(path))) as helper:
            inside = set(helper.namelist())
            absent = [name for name in required + [runtime_config] if name not in inside]
            if absent:
                raise ValueError(path + ' lacks: ' + ', '.join(absent))
            options = json.loads(helper.read(runtime_config))['runtimeOptions']
            # Framework-dependent only: the release must not redistribute the .NET runtime.
            if 'includedFrameworks' in options or not ('framework' in options or 'frameworks' in options):
                raise ValueError(path + ' must be a framework-dependent build')
