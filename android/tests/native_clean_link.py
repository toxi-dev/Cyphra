#!/usr/bin/env python3
"""Real native menu → clipboard → address field on disposable emulator."""
import sys,time,threading,subprocess
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from native_ui_smoke import nodes,launch,click,shell,adb
class Fixture(BaseHTTPRequestHandler):
 def do_GET(self):
  self.send_response(200);self.send_header('Content-Type','text/html');self.end_headers();self.wfile.write(b'<title>Clean link test</title><p>Local test</p>')
 def log_message(self,*a):pass
server=ThreadingHTTPServer(('127.0.0.1',8765),Fixture);threading.Thread(target=server.serve_forever,daemon=True).start()
adb('reverse','tcp:8765','tcp:8765')
original='http://localhost:8765/a?utm_source=x&item=12%20x&fbclid=y#part'
expected='http://localhost:8765/a?item=12%20x#part'
package='org.cyphra.browser.public.debug'
launch(package,'personal',original)
def address():
 return next((n.get('text') for n in nodes() if n.get('content-desc')=='Address and search'),None)
end=time.monotonic()+35
while address()!=original:
 assert time.monotonic()<end,'Original address not displayed'
 time.sleep(1)
click('Menu')
click('Copy link without tracking')
assert address()==original,'Copy changed navigation'
click('Address and search')
shell('input keyevent KEYCODE_PASTE')
end=time.monotonic()+20
while address()!=expected:
 assert time.monotonic()<end,('Paste did not retain cleaned link',address())
 time.sleep(.5)
out=Path('artifacts');out.mkdir(exist_ok=True)
with (out/'native-clean-link.png').open('wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
print('PASS native menu copied exact cleaned URL to Android clipboard, original navigation unchanged')
server.shutdown()
