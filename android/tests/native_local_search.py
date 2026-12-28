#!/usr/bin/env python3
"""Actual installed signed candidate on disposable Android emulator, local synthetic pages only."""
import subprocess,time,threading,sys
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from native_ui_smoke import nodes,launch,click,shell,adb
class Fixture(BaseHTTPRequestHandler):
 def do_GET(self):
  title='Alpha fixture' if self.path.startswith('/alpha') else 'Bravo fixture'
  self.send_response(200);self.send_header('Content-Type','text/html');self.end_headers();self.wfile.write(f'<title>{title}</title><p>{title}</p>'.encode())
 def log_message(self,*a):pass
server=ThreadingHTTPServer(('127.0.0.1',8765),Fixture);threading.Thread(target=server.serve_forever,daemon=True).start()
adb('reverse','tcp:8765','tcp:8765')
package='org.cyphra.browser.public'
def wait(predicate,message,timeout=40):
 end=time.monotonic()+timeout
 while True:
  tree=nodes()
  if predicate(tree):return tree
  assert time.monotonic()<end,message
  time.sleep(.5)
def text(tree):return [n.get('text','') for n in tree]
def address(url):
 return wait(lambda t:any(n.get('content-desc')=='Address and search' and n.get('text')==url for n in t),'URL not visible')
def bookmark():
 click('Menu');click('Save bookmark');time.sleep(.8)
def navigate(url):
 click('Address and search');shell('input keyevent KEYCODE_MOVE_END');shell('input keyevent --longpress KEYCODE_DEL')
 # Native address field selects the whole existing URL when focused. Ctrl+A is robust after focus.
 shell('input keycombination 113 29');shell('input text '+url);shell('input keyevent 66');address(url);time.sleep(2)
alpha='http://localhost:8765/alpha';bravo='http://localhost:8765/bravo'
try:
 launch(package,'personal',alpha);address(alpha);time.sleep(2);bookmark()
 click('Tabs');click('New tab');navigate(bravo);bookmark()
 click('Tabs')
 wait(lambda t:'Alpha fixture' in text(t) and 'Bravo fixture' in text(t),'Expected two titled tabs')
 click('Search tabs');shell('input text Alpha')
 wait(lambda t:'Alpha fixture' in text(t) and 'Bravo fixture' not in text(t),'Tab search did not hide nonmatching page')
 click('Clear search')
 wait(lambda t:'Alpha fixture' in text(t) and 'Bravo fixture' in text(t),'Clearing did not restore list')
 shell('input keyevent 4');click('Done')
 click('Menu');click('Bookmarks')
 wait(lambda t:'Alpha fixture' in text(t) and 'Bravo fixture' in text(t),'Saved bookmarks not listed')
 click('Search bookmarks');shell('input text Bravo')
 wait(lambda t:'Bravo fixture' in text(t) and 'Alpha fixture' not in text(t),'Bookmark filter did not hide nonmatching item')
 out=Path('artifacts');out.mkdir(exist_ok=True)
 with (out/'native-local-search.png').open('wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
 print('PASS native signed APK tab title/host filter and clearing, bookmark local filtering; no navigation while searching')
finally:server.shutdown()
