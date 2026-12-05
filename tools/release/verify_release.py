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

import release_layout as layout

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
    jar_name = layout.jar_name(version)
    bundle_name = layout.source_bundle_name(version)
    listed = []
    for row in (directory / 'SHA256SUMS.txt').read_text().splitlines():
        checksum, name = row.split('  ', 1)
        if Path(name).name != name:
            raise ValueError('Unsafe checksum path')
        data = (directory / name).read_bytes()
        assert hashlib.sha256(data).hexdigest() == checksum, name
        inspect(data, name)
        listed.append(name)
        print('Verified checksum and archive scan:', name)
    if sorted(listed) != sorted([jar_name, bundle_name]):
        raise ValueError('SHA256SUMS.txt must list exactly ' + jar_name + ' and ' + bundle_name)
    layout.check_jar((directory / jar_name).read_bytes(), version)
    with zipfile.ZipFile(directory / bundle_name) as archive:
        prefix = layout.source_root(version)
        manifest = json.loads(archive.read(prefix + 'SOURCE_MANIFEST.json'))
        assert manifest['version'] == version
        for source in manifest['dependencies']:
            data = archive.read(prefix + 'dependency-sources/' + source['file'])
            assert hashlib.sha256(data).hexdigest() == source['sha256']
        assert layout.declares_version(archive.read(prefix + 'build.gradle.kts').decode('utf-8'), version)
    print('Release JAR, source and dependency manifests verified for ' + version)


if __name__ == '__main__':
    main()
