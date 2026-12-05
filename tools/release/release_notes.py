"""Write the CHANGELOG.md section of one version to a file, for the draft release notes.

Usage: release_notes.py <version> <output file>
"""
from pathlib import Path
import re
import sys

import release_layout as layout


def section(changelog, version):
    """The body under '## <version>' or '## <version> · title', up to the next '## ' heading."""
    lines = changelog.splitlines()
    heading = re.compile(r'## ' + re.escape(version) + r'(?:\s.*)?')
    starts = [index for index, line in enumerate(lines) if heading.fullmatch(line)]
    if len(starts) != 1:
        raise ValueError('CHANGELOG.md needs exactly one "## %s" section, found %d' % (version, len(starts)))
    body = []
    for line in lines[starts[0] + 1:]:
        if line.startswith('## '):
            break
        body.append(line)
    text = '\n'.join(body).strip()
    if not text:
        raise ValueError('The CHANGELOG.md section for ' + version + ' is empty')
    return text + '\n'


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    version = layout.require_formal_version(sys.argv[1])
    notes = section(Path('CHANGELOG.md').read_text(encoding='utf-8'), version)
    Path(sys.argv[2]).write_text(notes, encoding='utf-8')


if __name__ == '__main__':
    main()
