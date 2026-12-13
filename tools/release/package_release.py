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
import sys
import zipfile

from download_sources import SOURCES
import release_layout as layout

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'ci'))
from verify_artifact import verify


def sha(data):
    return hashlib.sha256(data).hexdigest()


def committed_text(revision, path):
    return subprocess.check_output(['git', 'show', revision + ':' + path]).decode('utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--revision', required=True)
    parser.add_argument('--version', required=True)
    parser.add_argument('--jars', type=Path, help='Directory of installable CI JARs. Defaults to the four builder outputs.')
    parser.add_argument('--dependency-sources', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if not re.fullmatch(r'[0-9a-f]{40}', args.revision):
        raise ValueError('Pass the exact 40-character release commit')
    version = layout.require_formal_version(args.version)
    # The tag, the Gradle version, the JAR and the source bundle must describe the same source.
    if not layout.declares_version(committed_text(args.revision, 'build.gradle.kts'), version):
        raise ValueError('build.gradle.kts at ' + args.revision + ' does not declare version ' + version)
    builds = '\n'.join(committed_text(args.revision, path) for path in ('core/build.gradle.kts', 'gradle/forge.gradle'))

    args.output.mkdir(parents=True, exist_ok=True)
    assets = []
    for target in layout.TARGETS:
        name = layout.jar_name(version, target)
        path = args.jars / name if args.jars else layout.jar_path(version, target)
        verify(target, version, path)
        dest = args.output / name
        dest.write_bytes(path.read_bytes())
        assets.append(dest)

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
            if coordinate in builds and coordinate + pinned not in builds:
                raise ValueError('download_sources.py pins ' + coordinate + pinned
                                 + ' but the build declares another version')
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

    assets.append(source_zip)
    checksums = '\n'.join(sha(path.read_bytes()) + '  ' + path.name for path in assets) + '\n'
    (args.output / 'SHA256SUMS.txt').write_text(checksums, encoding='utf-8')
    print(checksums, end='')


if __name__ == '__main__':
    main()
