"""Assemble explicit, credential-free release assets for one formal version from a committed tree.

Does not publish, modify git refs or recursively copy a game/browser directory.
Uses only the Python standard library. Run from the project root.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import zipfile

from download_sources import SOURCES
import release_layout as layout


def sha(data):
    return hashlib.sha256(data).hexdigest()


def committed_text(revision, path):
    return subprocess.check_output(['git', 'show', revision + ':' + path]).decode('utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--revision', required=True)
    parser.add_argument('--version', required=True)
    parser.add_argument('--jar', type=Path, required=True)
    parser.add_argument('--dependency-sources', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if not re.fullmatch(r'[0-9a-f]{40}', args.revision):
        raise ValueError('Pass the exact 40-character release commit')
    version = layout.require_formal_version(args.version)
    # The tag, the Gradle version, the JAR and the source bundle must describe the same source.
    if not layout.declares_version(committed_text(args.revision, 'build.gradle.kts'), version):
        raise ValueError('build.gradle.kts at ' + args.revision + ' does not declare version ' + version)
    core_build = committed_text(args.revision, 'core/build.gradle.kts')

    jar = args.jar.read_bytes()
    layout.check_jar(jar, version)
    args.output.mkdir(parents=True, exist_ok=True)
    target = args.output / layout.jar_name(version)
    target.write_bytes(jar)

    root = layout.source_root(version)
    dependencies = []
    source_zip = args.output / layout.source_bundle_name(version)
    committed = subprocess.check_output(['git', 'archive', '--format=zip', args.revision])
    with zipfile.ZipFile(source_zip, 'w', zipfile.ZIP_DEFLATED) as bundle:
        with zipfile.ZipFile(io.BytesIO(committed)) as tree:
            for name in tree.namelist():
                if not name.endswith('/'):
                    bundle.writestr(root + name, tree.read(name))
        for path, checksum in SOURCES:
            group, artifact, pinned, name = path.rsplit('/', 3)
            coordinate = group.replace('/', '.') + ':' + artifact + ':'
            # A dependency declared by the build must be bundled at the version it is declared at.
            if coordinate in core_build and coordinate + pinned not in core_build:
                raise ValueError('download_sources.py pins ' + coordinate + pinned
                                 + ' but core/build.gradle.kts declares another version')
            data = (args.dependency_sources / name).read_bytes()
            if sha(data) != checksum:
                raise ValueError('Source checksum mismatch: ' + name)
            with zipfile.ZipFile(io.BytesIO(data)) as dependency:
                assert any(entry.endswith(('.java', '.kt')) for entry in dependency.namelist())
            dependencies.append({'file': name, 'sha256': checksum,
                                 'url': 'https://repo.maven.apache.org/maven2/' + path})
            bundle.writestr(root + 'dependency-sources/' + name, data)
        bundle.writestr(root + 'SOURCE_MANIFEST.json', json.dumps(
            {'version': version, 'commit': args.revision, 'dependencies': dependencies}, indent=2) + '\n')

    assets = [target, source_zip]
    checksums = '\n'.join(sha(path.read_bytes()) + '  ' + path.name for path in assets) + '\n'
    (args.output / 'SHA256SUMS.txt').write_text(checksums, encoding='utf-8')
    print(checksums, end='')


if __name__ == '__main__':
    main()
