"""Run desktop entry-point fixtures without staging an engine or signing material."""
import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def exercise(edition):
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        modules = root / 'runtime/cyphra/browser/modules'
        modules.mkdir(parents=True)
        chrome = modules.parent / 'chrome'
        chrome.mkdir()
        for name in ('cyphra-ui.js', 'settings-ui.js', 'settings.css', 'tools-ui.js'):
            (chrome / name).write_bytes((ROOT / 'browser/chrome' / name).read_bytes())
        for name in ('setup', 'appearance', 'news-policy', 'search', 'CyphraHomeParent', 'CyphraHomeChild'):
            filename = name + '.sys.mjs'
            (modules / filename).write_bytes((ROOT / 'browser/modules' / filename).read_bytes())
        source = json.loads((ROOT / 'editions' / (edition + '.json')).read_text())
        fields = ('id', 'displayName', 'organization', 'public', 'defaultMode', 'defaultDNS')
        fixture = {key: source[key] for key in fields if key in source}
        (modules / 'edition.sys.mjs').write_text('export const EDITION = ' + json.dumps(fixture))
        (root / 'cyphra.json').write_text(json.dumps(dict(edition=edition, version='1.0')))
        home = root / 'runtime/cyphra-home'
        home.mkdir()
        template = 'newtab-home.xhtml' if edition == 'home' else 'newtab.xhtml'
        (home / 'newtab.xhtml').write_bytes((ROOT / 'browser/chrome' / template).read_bytes())
        subprocess.run(['node', 'tests/desktop-ui.test.mjs'], cwd=ROOT, check=True,
                       env=dict(os.environ, CYPHRA_TEST_DESKTOP_APP=directory))


if __name__ == '__main__':
    for name in ('home', 'public', 'team'):
        exercise(name)
