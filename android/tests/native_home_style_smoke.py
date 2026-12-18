"""MPL-2.0. Disposable Home debug emulator, setup complete, default empty Quick links."""
import re
import shutil
import time
from native_ui_smoke import adb, click, launch, nodes, shell
from native_appearance_smoke import scroll

PACKAGE = 'org.cyphra.browser.home.debug'


def find(label):
    for _ in range(8):
        for node in nodes():
            if node.get('text') == label or node.get('hint') == label or node.get('content-desc') == label:
                return node
        scroll(False)
    raise AssertionError('Missing ' + label)


def tap(label):
    find(label)
    click(label)


def check_rows():
    for _ in range(8):
        bounds = {n.get('text'): list(map(int, re.findall(r'\d+', n.get('bounds'))))
                  for n in nodes() if n.get('text') in ('AlphaPin', 'BetaPin')}
        if len(bounds) == 2:
            first, second = bounds['AlphaPin'], bounds['BetaPin']
            assert first[0] == second[0] and first[3] <= second[1], bounds
            return
        scroll(False)
    raise AssertionError('Both compact links must be visible together')


def main():
    if not shutil.which('adb'):
        raise SystemExit('adb unavailable, launcher test blocked')
    if not adb('get-serialno').startswith('emulator-') or shell('getprop ro.kernel.qemu') != '1':
        raise SystemExit('Requires disposable emulator')
    launch(PACKAGE, 'personal')
    click('Home')
    tap('Customize Home')
    tap('Hide Bookmarks')
    tap('Move Bookmarks up')
    click('Done')
    shell('am force-stop ' + PACKAGE)
    launch(PACKAGE, 'personal')
    click('Home')
    tap('Customize Home')
    find('1. Bookmarks · Hidden')
    tap('Show Bookmarks')
    tap('Move Bookmarks down')
    tap('Home background · Solid')
    click('Aurora')
    tap('Quick link layout · Cards')
    click('Tiles')
    scroll(True)
    tap('Home background · Aurora')
    click('Dot grid')
    tap('Quick link layout · Tiles')
    click('Compact list')
    for title in ('AlphaPin', 'BetaPin'):
        tap('Add a quick link')
        click('Link name')
        shell('input text ' + title)
        click('https://example.com')
        shell('input text ' + title.lower() + '.invalid')
        if 'mInputShown=true' in shell('dumpsys input_method'):
            shell('input keyevent 4')
        time.sleep(.4)
        click('Save')
    click('Done')
    check_rows()
    shell('am force-stop ' + PACKAGE)
    launch(PACKAGE, 'personal')
    click('Home')
    check_rows()
    click('Home')
    tap('Customize Home')
    find('Home background · Dot grid')
    find('Quick link layout · Compact list')
    click('Done')


if __name__ == '__main__':
    main()
