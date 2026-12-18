#!/usr/bin/env python3
"""MPL-2.0. Disposable clean emulator only. Never clears a profile."""
import argparse
import re
import time
from native_ui_smoke import click, nodes, ready, shell


def visible(label, attempts=8):
    for _ in range(attempts):
        for node in nodes():
            if label in (node.get('text'), node.get('content-desc')):
                return node
        time.sleep(.4)
    raise AssertionError('Missing control: ' + label)


def reach(label):
    for _ in range(12):
        tree = nodes()
        for node in tree:
            if node.get('text') == label:
                return node
        bounds = [list(map(int, re.findall(r'\d+', n.get('bounds')))) for n in tree]
        x = max(b[2] for b in bounds) // 2
        y = max(b[3] for b in bounds)
        shell(f'input swipe {x} {int(.68*y)} {x} {int(.36*y)} 350')
        time.sleep(.3)
    raise AssertionError('Scrollable control missing: ' + label)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('edition', choices=['home', 'public', 'team'])
    parser.add_argument('--defaults', action='store_true', help='Skip setup and verify an untouched cold restart')
    parser.add_argument('--debug', action='store_true')
    parser.add_argument('--review-and-cancel', action='store_true',
                        help='Explicitly download each package for review. Never approves.')
    args = parser.parse_args()
    assert shell('getprop ro.kernel.qemu') == '1', 'Requires an emulator'
    package = 'org.cyphra.browser.' + args.edition + ('.debug' if args.debug else '.preview074')
    launch = f'am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {package}/org.cyphra.browser.LauncherActivity'
    shell(launch)
    visible('Step 1 of 3', 40)
    if args.defaults:
        click('Skip')
        ready()
        shell('am force-stop ' + package)
        shell(launch)
        ready()
        tree = nodes()
        assert sum(n.get('content-desc') == 'Address and search' for n in tree) == 1
        assert not any(n.get('text') in ('Step 1 of 3', 'BBC News', 'Weather', 'Headlines') for n in tree)
        if args.edition == 'home':
            assert shell('pidof ' + package + ':personal')
            assert not shell('pidof ' + package + ':work || true')
        reach('Customize Home')
        click('Customize Home')
        visible('Done')
        click('Done')
        reach('Ads blocked')
        click('Home')
        click('Private tab')
        visible('Private tabs close when Cyphra exits.')
        assert not any(n.get('text') in ('Bookmarks', 'Quick links', 'History', 'Ads blocked', 'Customize Home')
                       for n in nodes())
        return
    choices = ('Bottom', 'Focused · links and bookmarks', 'Light', 'Teal', 'Compact')
    for choice in choices:
        if choice == "Light":
            reach("More style options")
            click("More style options")
        reach(choice)
        click(choice)
        assert reach(choice).get('checked') == 'true'
    visible('Step 1 of 3')
    click('Next, Bring your data')
    visible('Step 2 of 3')
    shell('input keyevent 4')
    visible('Step 1 of 3')
    assert reach('Bottom').get('checked') == 'true'
    click('Next')
    visible('Next, Choose your extensions')
    reach('Choose a local file')
    click('Choose a local file')
    assert any('Android password migration is unsupported' in n.get('text','') for n in nodes())
    click('Cancel')
    click('Back')
    visible('Step 1 of 3')
    click('Next')
    click('Next')
    visible('Step 3 of 3')
    for name in ('Dark Reader', 'ClearURLs', 'SponsorBlock'):
        reach('View ' + name)
        click('View ' + name)
        visible('Install ' + name)
        if args.review_and_cancel:
            click('Install ' + name)
            visible('Install ' + name + '?', 60)
            assert any(all(part in n.get('text', '') for part in
                           ('Permissions', 'Sites', 'Data collection', 'Private browsing access is off'))
                       for n in nodes())
            click('Cancel')
            time.sleep(1)
            click('View ' + name)
            visible('Install ' + name)
        click('Done')
    click('Finish')
    ready()
    shell('am force-stop ' + package)
    shell(launch)
    ready()
    assert all(n.get('text') != 'Step 1 of 3' for n in nodes())
    tree = nodes()
    bounds = [list(map(int, re.findall(r'\d+', n.get('bounds')))) for n in tree]
    assert sum(n.get('content-desc') == 'Address and search' for n in tree) == 1
    assert all(n.get('text') != 'Ads blocked' for n in tree)
    address = next(b for b,n in zip(bounds,tree) if n.get('content-desc')=='Address and search')
    assert address[1] > max(b[3] for b in bounds) / 2
    click('Menu')
    click('Settings')
    click('Run setup again')
    for choice in choices:
        if choice == "Light":
            reach("More style options")
            click("More style options")
        assert reach(choice).get('checked') == 'true'
    click('Skip')
    ready()


if __name__ == '__main__':
    main()
