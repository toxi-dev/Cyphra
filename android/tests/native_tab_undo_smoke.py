"""MPL-2.0. Disposable Home debug emulator only. Clears its browsing data."""
import time
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
from native_download_smoke import assert_address
from native_home_style_smoke import PACKAGE, tap
from native_ui_smoke import adb, click, launch, nodes, shell

UNDO = 'Undo close tab'


def check_list(count, undo=False):
    tree = nodes()
    assert any(n.get('text') == 'Done' for n in tree)
    close = [n.get('content-desc') for n in tree if n.get('content-desc', '').startswith('Close tab ')]
    assert close == [f'Close tab {i+1}' for i in range(count)], close
    assert any(n.get('text') == UNDO for n in tree) == undo
    return [n.get('text', '') for n in tree]


class Page(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'text/html')
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(b'<title>Undo fixture</title>Local page')


def visit(url):
    click('Address and search')
    shell('input text ' + url)
    shell('input keyevent ENTER')
    assert_address(url)


def preferences():
    return shell(f"run-as {PACKAGE} sh -c 'cat shared_prefs/cyphra-data-*.xml'")


def saved_tabs():
    return ET.fromstring(preferences()).findtext("./string[@name='tabs']")


def main():
    if not adb('get-serialno').startswith('emulator-') or shell('getprop ro.kernel.qemu') != '1':
        raise SystemExit('Requires a disposable emulator')
    with ThreadingHTTPServer(('127.0.0.1', 0), Page) as server:
        Thread(target=server.serve_forever, daemon=True).start()
        port = adb('reverse', 'tcp:0', f'tcp:{server.server_port}')
        try:
            exercise('http://localhost:' + str(int(port)) + '/')
        finally:
            adb('reverse', '--remove', 'tcp:' + port)
            server.shutdown()


def exercise(base):
    launch(PACKAGE, 'personal')
    click('Tabs')
    check_list(1)
    for _ in range(3):
        click('Close tab 1')
        check_list(1, True)
        click(UNDO)
        click('Tabs')
        check_list(1)

    click('New tab')
    visit(base + 'standardmarker')
    click('Tabs')
    assert 'Undo fixture' in check_list(2)
    click('Close tab 2')
    check_list(1, True)
    assert 'standardmarker' not in saved_tabs()
    click(UNDO)
    assert_address(base + 'standardmarker')
    assert 'standardmarker' in saved_tabs()
    click('Tabs')
    click('Close tab 2')
    click('New private tab')
    click('Tabs')
    click('Close tab 1')
    check_list(1, True)
    click(UNDO)
    click('Tabs')
    assert 'Current · Private · Home' in check_list(2)
    click('Done')
    visit(base + 'privatemarker')
    click('Tabs')
    assert 'Undo fixture' in check_list(2)
    assert 'privatemarker' not in preferences()
    click('Close tab 2')
    assert 'privatemarker' not in preferences()
    assert 'Current · Home' in check_list(1)

    click('New tab')
    click('Tabs')
    click('Close tab 2')
    check_list(1, True)
    shell('input keyevent BACK')
    click('Tabs')
    check_list(1)
    click('Close tab 1')
    time.sleep(13)
    check_list(1)
    click('Done')
    click('Menu')
    click('Settings')
    tap('Clear browsing data')
    click('Clear')
    time.sleep(2)
    shell('input keyevent BACK')
    click('Tabs')
    check_list(1)
    assert 'standardmarker' not in preferences()
    assert 'privatemarker' not in preferences()
    shell('am force-stop ' + PACKAGE)
    launch(PACKAGE, 'personal')
    click('Tabs')
    check_list(1)


if __name__ == '__main__':
    main()
