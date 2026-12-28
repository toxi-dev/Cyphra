#!/usr/bin/env python3
'''Disposable hosted Android emulator: actual download progress sheet, speed, ETA and stall.'''
import argparse,subprocess,threading,time
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from native_ui_smoke import nodes,launch,click,shell,adb
p=argparse.ArgumentParser();p.add_argument('--package',required=True);args=p.parse_args()
chunk=b'x'*32768
class Fixture(BaseHTTPRequestHandler):
 def do_GET(self):
  if self.path=='/':
   body=b'<html><title>Transfer timing</title><a style="font-size:30px" href="/file">Download sample</a></html>'
   self.send_response(200);self.send_header('Content-Type','text/html');self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body);return
  self.send_response(200);self.send_header('Content-Type','application/octet-stream');self.send_header('Content-Disposition','attachment; filename="cyphra-timing-fixture.bin"');self.send_header('Content-Length',str(len(chunk)*600));self.end_headers()
  try:
   for i in range(600):
    if i==90:time.sleep(10)
    self.wfile.write(chunk);self.wfile.flush();time.sleep(.12)
  except (BrokenPipeError,ConnectionResetError):pass
 def log_message(self,*a):pass
def wait_for(predicate,timeout):
 end=time.monotonic()+timeout
 while time.monotonic()<end:
  labels=[n.get('text','') for n in nodes()]
  if predicate(labels):return
  time.sleep(.5)
 raise AssertionError('Expected native progress text not found')
server=ThreadingHTTPServer(('127.0.0.1',8765),Fixture);threading.Thread(target=server.serve_forever,daemon=True).start()
try:
 adb('reverse','tcp:8765','tcp:8765')
 launch(args.package,'personal','http://localhost:8765/')
 click('Download sample')
 wait_for(lambda labels:'Download file?' in labels,30);click('Download')
 wait_for(lambda labels:any('/s' in v and ' left' in v for v in labels),30)
 wait_for(lambda labels:any('Waiting for data' in v for v in labels),35)
 wait_for(lambda labels:any('/s' in v and ' left' in v for v in labels),30)
 click('Cancel download')
 wait_for(lambda labels:'Download canceled' in labels,30)
 print('PASS native Android download speed, estimated time, stall, resumed speed and cancel')
finally:
 adb('reverse','--remove','tcp:8765');server.shutdown()
