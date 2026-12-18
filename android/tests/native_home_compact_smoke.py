"""MPL-2.0. Disposable x86 AVD, unmodified display, setup complete, empty Home debug."""
from pathlib import Path
import re
import subprocess
import time
from native_ui_smoke import adb, shell, launch, click, nodes

PACKAGE = 'org.cyphra.browser.home.debug'


def bounds(node):
    return tuple(map(int, re.findall(r'-?\d+', node.get('bounds'))))


def check(width, scale):
    shell(f'wm size {width*2}x1440')
    shell(f'settings put system font_scale {scale}')
    time.sleep(2)
    shell('am force-stop ' + PACKAGE)
    launch(PACKAGE, 'personal')
    click('Home')
    tree = nodes()
    path = Path(f'home-{width}-{scale}')
    Path(str(path)+'.png').write_bytes(subprocess.check_output(['adb','exec-out','screencap','-p']))
    Path(str(path)+'.xml').write_text(shell('cat /sdcard/cyphra-window.xml'))
    app = [n for n in tree if n.get('package') == PACKAGE]
    labels = [n.get('text') for n in app]
    assert 'Cyphra Home' in labels, labels
    for label in ('History','Private tab','Customize Home','Add links','Import'):
        child = app[labels.index(label)]
        target = next(n for n in app if n.get('clickable') == 'true' and child in n.iter())
        x,y,r,b = bounds(target)
        assert r-x >= 96 and b-y >= 96, (label, bounds(target))
    if scale == 1:
        heading = labels.index('Ads blocked')
        count = next(n for n in app[heading+1:] if n.get('text'))
        assert count.get('text').isdigit() and bounds(count)[3]-bounds(count)[1] >= 52, labels


def main():
    assert adb('get-serialno').startswith('emulator-') and shell('getprop ro.kernel.qemu') == '1'
    assert shell('getprop ro.product.cpu.abi') in ('x86','x86_64')
    assert 'Override' not in shell('wm size') + shell('wm density')
    old = shell('settings get system font_scale')
    try:
        shell('wm density 320')
        for width in (360,420):
            for scale in (1,1.5):
                check(width, scale)
    finally:
        shell('wm size reset')
        shell('wm density reset')
        shell('settings delete system font_scale' if old == 'null' else 'settings put system font_scale '+old)


if __name__ == '__main__':
    main()
