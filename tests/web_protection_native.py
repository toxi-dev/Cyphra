#!/usr/bin/env python3
"""Native local-only web protection smoke; synthetic hosts, never real threat traffic."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import os,json,sys,tempfile,shutil,subprocess,socket,threading,time
from pathlib import Path
from datetime import datetime,timezone
from marionette_driver.marionette import Marionette
root=Path(__file__).resolve().parents[1]
edition=json.loads((root/'cyphra.json').read_text())['edition']
stage=root/'build/linux/Cyphra' if edition=='team' else root/'build'/edition/'linux/Cyphra'
hits=[]
class Fixture(BaseHTTPRequestHandler):
 def do_GET(self):
  hits.append(self.headers.get('Host',''));self.send_response(200);self.send_header('Content-Type','text/html');self.end_headers();self.wfile.write(b'<title>Safe loopback control</title><p>safe control</p>')
 def log_message(self,*a):pass
server=ThreadingHTTPServer(('127.0.0.1',0),Fixture);threading.Thread(target=server.serve_forever,daemon=True).start()
hosts='guard-test.invalid,sub.guard-test.invalid,not-guard-test.invalid,guard-test.invalid.safe.invalid'
with tempfile.TemporaryDirectory(prefix='cyphra-threat-native-') as name:
 scratch=Path(name);profile=scratch/'profile';profile.mkdir()
 app=scratch/'Cyphra';shutil.copytree(stage,app,symlinks=True)
 with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
 (profile/'user.js').write_text(f'user_pref("marionette.port",{port});\nuser_pref("network.dns.localDomains","{hosts}");\nuser_pref("browser.sessionstore.resume_from_crash", false);\n')
 feed=(app/'runtime/cyphra/browser/filters/threat-domains.txt').read_text()
 (profile/'cyphra-web-threats-v1.json').write_text(json.dumps({'list':feed+'\nguard-test.invalid\n','updatedAt':datetime.now(timezone.utc).isoformat()}))
 env=dict(os.environ,HOME=name,XDG_CONFIG_HOME=name,XDG_CACHE_HOME=name,CYPHRA_MODE='personal',CYPHRA_EDITION=edition,MOZ_CRASHREPORTER_DISABLE='1')
 cmd=[str(app/'runtime/librewolf'),'-app',str(app/'runtime/browser/application.ini'),'-headless','-no-remote','-profile',str(profile),'--marionette','-remote-allow-system-access']
 if os.getuid()==0:
  scratch.chmod(0o755)
  for p in app.rglob('*'):
   if not p.is_symlink():p.chmod(p.stat().st_mode|0o444|(0o111 if p.is_dir() else 0))
  for p in (profile,*profile.iterdir()):os.chown(p,65534,65534)
  cmd=['runuser','-u','nobody','--']+cmd
 with (scratch/'process.log').open('wb') as log:
  child=subprocess.Popen(cmd,env=env,stdout=log,stderr=subprocess.STDOUT,start_new_session=True)
  d=None
  try:
   deadline=time.monotonic()+40
   while True:
    try:
     with socket.create_connection(('127.0.0.1',port),timeout=.2):break
    except OSError:
     assert child.poll() is None and time.monotonic()<deadline,'Gecko did not start'
     time.sleep(.2)
   d=Marionette(host='127.0.0.1',port=port,socket_timeout=30);d.start_session();d.set_context(d.CONTEXT_CHROME)
   def state():return d.execute_script('return {ready:Services.prefs.getBoolPref("cyphra.ready",false),error:Services.prefs.getStringPref("cyphra.startupError",""),threat:window.CyphraWebProtection?.info};')
   deadline=time.monotonic()+40
   while not state()['ready'] or not state().get('threat'):
    assert time.monotonic()<deadline,state();time.sleep(.2)
   assert state()['threat']['count']>100000,state()
   print('Live threat list verified in native Gecko',state()['threat'],flush=True)
   d.set_context(d.CONTEXT_CONTENT)
   def visit(host):
    try:d.navigate('http://'+host+':'+str(server.server_port)+'/probe')
    except Exception as exc:print('Navigation result',str(exc)[:160],flush=True)
    time.sleep(.5)
    return d.execute_script('return {uri:document.documentURI,title:document.title,text:document.body?.innerText?.slice(0,600)}')
   for host in ('not-guard-test.invalid','guard-test.invalid.safe.invalid'):
    s=visit(host)
    if 'about:httpsonlyerror' in s['uri']:
     # Native HTTPS-only fallback is an explicit action only for this synthetic loopback control.
     d.execute_script('const b=[...document.querySelectorAll("button")].find(x=>x.textContent.includes("Continue to HTTP"));if(!b)throw Error("Missing native safe control");b.click();')
     end=time.monotonic()+15
     while True:
      s=d.execute_script('return {uri:document.documentURI,title:document.title,text:document.body?.innerText?.slice(0,600)}')
      if 'safe control' in (s.get('text') or ''):break
      assert time.monotonic()<end,s
      time.sleep(.2)
    assert 'safe control' in (s.get('text') or ''),s
   for host in ('guard-test.invalid','sub.guard-test.invalid'):
    s=visit(host);print('Protected document',s,flush=True)
    assert 'about:blocked' in s['uri'] or ('phishing' in (s.get('text') or '').lower()) or ('deceptive' in (s.get('text') or '').lower()),s
   d.set_context(d.CONTEXT_CHROME)
   before=set(d.window_handles)
   d.execute_script('OpenBrowserWindow({private:true});')
   end=time.monotonic()+15
   while not (set(d.window_handles)-before):
    assert time.monotonic()<end,'Private window did not open';time.sleep(.2)
   d.switch_to_window(next(iter(set(d.window_handles)-before)))
   d.set_context(d.CONTEXT_CONTENT)
   private=visit('guard-test.invalid')
   assert 'about:blocked' in private['uri'] or ('phishing' in (private.get('text') or '').lower()) or ('deceptive' in (private.get('text') or '').lower()),private
   print('PASS: private window protected',flush=True)
   assert not any(h.startswith('guard-test.invalid:') or h.startswith('sub.guard-test.invalid:') for h in hits),hits
   print('PASS: native Gecko warning rendered; blocked traffic never reached loopback; safe controls passed.',flush=True)
  except Exception:
   print((scratch/'process.log').read_text(errors='replace')[-3000:],flush=True)
   raise
  finally:
   if d:
    try:d.delete_session()
    except Exception:pass
   child.terminate()
   try:child.wait(timeout=10)
   except subprocess.TimeoutExpired:child.kill()
server.shutdown()
