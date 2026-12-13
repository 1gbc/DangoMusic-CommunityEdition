"""Verify final release checksums, nested archives, metadata and the bundled helpers.

Usage: verify_release.py <assets directory> <version>

The secret rules are a bounded check, not a complete security audit. Only paths
and rule names are reported; matching content is never printed.
"""
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import zipfile

from download_sources import SOURCES
import release_layout as layout

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'ci'))
from verify_artifact import verify

RULES = {
    'private-key': rb'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----',
    'github-token': rb'gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,}',
    'jwt': rb'eyJ[A-Za-z0-9_-]{12,}\.[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}',
    'cookie': rb'MUSIC_U\s*[=:]\s*[\"\x27][A-Za-z0-9%+/_-]{30,}',
}


def inspect(data, name, depth=0):
    for rule, pattern in RULES.items():
        if re.search(pattern, data):
            raise ValueError('Sensitive-data candidate: ' + name + ' (' + rule + ')')
    if depth < 4 and name.lower().endswith(('.jar', '.zip')):
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            for path in archive.namelist():
                if path.endswith('/'):
                    continue
                if path.lower().endswith(('.p8', '.pem', '.mp3', '.flac', '.ogg', '.m4a', '.wav', '.pyc')):
                    raise ValueError('Unexpected release resource: ' + name + '/' + path)
                if 'apple-webview/' in path or path.startswith(('accounts/', 'logs/', 'crash-reports/')):
                    raise ValueError('Unexpected private directory: ' + path)
                inspect(archive.read(path), name + '/' + path, depth + 1)


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    directory = Path(sys.argv[1])
    version = layout.require_formal_version(sys.argv[2])
    jars = {layout.jar_name(version, target): target for target in layout.TARGETS}
    bundle_name = layout.source_bundle_name(version)
    expected = set(jars) | {bundle_name}
    if {p.name for p in directory.iterdir()} != expected | {'SHA256SUMS.txt'}:
        raise ValueError('Release directory must contain only the installable JARs, source bundle and checksums')
    listed = set()
    for row in (directory / 'SHA256SUMS.txt').read_text().splitlines():
        checksum, name = row.split('  ', 1)
        if name not in expected or name in listed:
            raise ValueError('Unexpected or duplicate checksum entry: ' + name)
        data = (directory / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != checksum:
            raise ValueError('Checksum mismatch: ' + name)
        inspect(data, name)
        listed.add(name)
        print('Verified checksum and archive scan:', name)
    if listed != expected:
        raise ValueError('Missing checksum entries: ' + ', '.join(sorted(expected - listed)))
    for name, target in jars.items():
        verify(target, version, directory / name)
    with zipfile.ZipFile(directory / bundle_name) as archive:
        prefix = layout.source_root(version)
        manifest = json.loads(archive.read(prefix + 'SOURCE_MANIFEST.json'))
        if manifest['version'] != version or not re.fullmatch(r'[0-9a-f]{40}', manifest['commit']):
            raise ValueError('Wrong source version or commit')
        if sorted((s['file'], s['sha256']) for s in manifest['dependencies']) != sorted(
                (path.rsplit('/', 1)[1], checksum) for path, checksum in SOURCES):
            raise ValueError('Unexpected dependency source manifest')
        for source in manifest['dependencies']:
            data = archive.read(prefix + 'dependency-sources/' + source['file'])
            if hashlib.sha256(data).hexdigest() != source['sha256']:
                raise ValueError('Dependency checksum mismatch: ' + source['file'])
        if not layout.declares_version(archive.read(prefix + 'build.gradle.kts').decode('utf-8'), version):
            raise ValueError('Wrong version in source bundle')
    print('Release JARs, source and dependency manifests verified for ' + version)


if __name__ == '__main__':
    main()
