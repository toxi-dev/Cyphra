#!/usr/bin/env python3
"""Native local-only web protection smoke; synthetic hosts, never real threat traffic."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import os,json,sys,tempfile,shutil,subprocess,socket,threading,time,ssl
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
server=ThreadingHTTPServer(('127.0.0.1',0),Fixture)
hosts='guard-test.invalid,sub.guard-test.invalid,not-guard-test.invalid,guard-test.invalid.safe.invalid'
with tempfile.TemporaryDirectory(prefix='cyphra-threat-native-') as name:
 scratch=Path(name);profile=scratch/'profile';profile.mkdir()
 # A disposable CA and HTTPS loopback fixture; no installed trust or DNS settings are changed.
 ca=scratch/'ca.pem';ca_key=scratch/'ca.key';leaf=scratch/'leaf.pem';leaf_key=scratch/'leaf.key';csr=scratch/'leaf.csr'
 def quiet(cmd):subprocess.run(cmd,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
 quiet(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=Cyphra disposable test CA','-addext','basicConstraints=critical,CA:TRUE','-keyout',str(ca_key),'-out',str(ca)])
 quiet(['openssl','req','-newkey','rsa:2048','-nodes','-subj','/CN=Cyphra fixture','-keyout',str(leaf_key),'-out',str(csr)])
 ext=scratch/'leaf.ext';ext.write_text('subjectAltName='+','.join('DNS:'+h for h in hosts.split(','))+'\nextendedKeyUsage=serverAuth\n')
 quiet(['openssl','x509','-req','-in',str(csr),'-CA',str(ca),'-CAkey',str(ca_key),'-CAcreateserial','-days','1','-extfile',str(ext),'-out',str(leaf)])
 quiet(['certutil','-N','--empty-password','-d','sql:'+str(profile)])
 quiet(['certutil','-A','-d','sql:'+str(profile),'-n','Cyphra disposable fixture','-t','CT,,','-i',str(ca)])
 ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(leaf,leaf_key);server.socket=ctx.wrap_socket(server.socket,server_side=True)
 threading.Thread(target=server.serve_forever,daemon=True).start()
 app=scratch/'Cyphra';shutil.copytree(stage,app,symlinks=True)
 with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
 (profile/'user.js').write_text(f'user_pref("marionette.port",{port});\nuser_pref("network.dns.localDomains","{hosts}");\nuser_pref("browser.sessionstore.resume_from_crash", false);\nuser_pref("cyphra.home.welcomeDismissed", true);\n')
 feed=(app/'runtime/cyphra/browser/filters/threat-domains.txt').read_text()
 (profile/'cyphra-web-threats-v1.json').write_text(json.dumps({'list':feed+'\nguard-test.invalid\n','updatedAt':datetime.now(timezone.utc).isoformat()}))
 env=dict(os.environ,HOME=name,XDG_CONFIG_HOME=name,XDG_CACHE_HOME=name,CYPHRA_MODE='personal',CYPHRA_EDITION=edition,MOZ_CRASHREPORTER_DISABLE='1',MOZ_REMOTE_ALLOW_SYSTEM_ACCESS='1')
 cmd=[str(app/'runtime/librewolf'),'-app',str(app/'runtime/browser/application.ini'),'-headless','-no-remote','-profile',str(profile),'--marionette','-remote-allow-system-access']
 if os.getuid()==0:
  scratch.chmod(0o755)
  for p in app.rglob('*'):
   if not p.is_symlink():p.chmod(p.stat().st_mode|0o444|(0o111 if p.is_dir() else 0))
  for p in (profile,*profile.iterdir()):os.chown(p,65534,65534)
  cmd=['runuser','-u','nobody','--']+cmd
 if edition=='home':
  # Drive only this isolated virtual display using ordinary keyboard input; never enable developer tools.
  display=':92';xvfb=subprocess.Popen(['Xvfb',display,'-screen','0','1366x900x24'])
  env['DISPLAY']=display;time.sleep(1)
  command=[str(app/'runtime/librewolf'),'-app',str(app/'runtime/browser/application.ini'),'-no-remote','-profile',str(profile)]
  if os.getuid()==0:command=['runuser','-u','nobody','--']+command
  with (scratch/'process.log').open('wb') as log:
   browser=subprocess.Popen(command,env=env,stdout=log,stderr=subprocess.STDOUT)
   try:
    time.sleep(6)
    for h,need in [('not-guard-test.invalid',('safe control',)),('guard-test.invalid',('deceptive','phishing','threat blocked')),('sub.guard-test.invalid',('deceptive','phishing','threat blocked'))]:
     url=f'https://{h}:{server.server_port}/probe'
     subprocess.run(['xdotool','key','ctrl+l'],env=env,check=True);subprocess.run(['xdotool','type',url],env=env,check=True);subprocess.run(['xdotool','key','Return'],env=env,check=True)
     deadline=time.monotonic()+20
     while True:
      picture=scratch/'screen.png'
      subprocess.run(['import','-window','root',str(picture)],env=env,check=True)
      text=subprocess.check_output(['tesseract',str(picture),'stdout'],stderr=subprocess.DEVNULL,text=True).lower()
      if any(x in text for x in need):break
      assert time.monotonic()<deadline,(h,text)
      time.sleep(1)
     print('PASS: Home native screenshot',h,text[:260],flush=True)
     proof=root/'artifacts';proof.mkdir(exist_ok=True);shutil.copyfile(picture,proof/('home-'+h+'.png'))
    assert not any(h.startswith('guard-test.invalid:') or h.startswith('sub.guard-test.invalid:') for h in hits),hits
   finally:
    browser.terminate()
    try:browser.wait(timeout=10)
    except subprocess.TimeoutExpired:browser.kill()
    xvfb.terminate()
  server.shutdown();sys.exit(0)
 # Real X11 clipboard needs a real display, not Gecko's headless clipboard stub.
 display=':93';native_display=subprocess.Popen(['Xvfb',display,'-screen','0','1366x900x24']);env['DISPLAY']=display;time.sleep(1)
 cmd=[arg for arg in cmd if arg!='-headless']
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
   # Native tab search stays reachable when Home/Appearance hides the rail.
   fallback=d.execute_script("""
     const r=document.getElementById('cyphra-rail'), b=document.getElementById('cyphra-search-tabs-toolbar');
     const old=Services.prefs.getBoolPref('cyphra.ui.toolRail',true);
     Services.prefs.setBoolPref('cyphra.ui.toolRail',false);
     return {old,rail:r.hidden,visible:getComputedStyle(b).display!=='none'};
   """)
   end=time.monotonic()+8
   while not d.execute_script("return document.getElementById('cyphra-rail').hidden && getComputedStyle(document.getElementById('cyphra-search-tabs-toolbar')).display!=='none';"):
    assert time.monotonic()<end,fallback;time.sleep(.1)
   calls=d.execute_script("""
     const original=gTabsPanel.searchTabs;let calls=0;
     try {gTabsPanel.searchTabs=function(...args){calls++;return original.apply(this,args);};
       document.getElementById('cyphra-search-tabs-toolbar').doCommand();
     } finally {gTabsPanel.searchTabs=original;}
     return calls;
   """)
   assert calls==1,calls
   subprocess.run(['xdotool','key','Escape'],env=env,check=True)
   d.execute_script("Services.prefs.setBoolPref('cyphra.ui.toolRail',arguments[0]);",script_args=[fallback['old']])
   print('PASS native desktop fallback tab search invokes native Gecko exactly once with rail hidden',flush=True)
   d.set_context(d.CONTEXT_CONTENT)
   def visit(host):
    try:d.navigate('https://'+host+':'+str(server.server_port)+'/probe')
    except Exception as exc:print('Navigation result',str(exc)[:160],flush=True)
    time.sleep(.5)
    return d.execute_script('return {uri:document.documentURI,title:document.title,text:document.body?.innerText?.slice(0,600)}')
   for host in ('not-guard-test.invalid','guard-test.invalid.safe.invalid'):
    s=visit(host)
    assert 'safe control' in (s.get('text') or ''),s
   original='https://not-guard-test.invalid:'+str(server.server_port)+'/probe?utm_source=x&item=12%20x&fbclid=y#part'
   expected=original.replace('utm_source=x&','').replace('&fbclid=y','')
   d.navigate(original)
   d.set_context(d.CONTEXT_CHROME)
   def physical_click(element):
    pos=d.execute_script('''const el=document.getElementById(arguments[0]);const box=el.getBoundingClientRect();
      return {x:Math.round((window.mozInnerScreenX+box.x+box.width/2)*window.devicePixelRatio),y:Math.round((window.mozInnerScreenY+box.y+box.height/2)*window.devicePixelRatio),w:box.width,h:box.height,disabled:!!el.disabled};''',script_args=[element])
    assert pos['w']>0 and pos['h']>0 and not pos['disabled'],(element,pos)
    print('Native UI click',element,pos,flush=True)
    subprocess.run(['xdotool','mousemove',str(pos['x']),str(pos['y']),'click','1'],env=env,check=True)
   physical_click('cyphra-shields')
   deadline=time.monotonic()+10
   while d.execute_script('return document.getElementById("cyphra-shields-panel").state;')!='open':
    assert time.monotonic()<deadline,'Shields did not open';time.sleep(.1)
   d.execute_script('document.getElementById("cyphra-copy-clean-link").click();')
   time.sleep(.25)
   check=d.execute_script('return {status:document.getElementById("cyphra-clean-link-status").textContent,uri:gBrowser.selectedBrowser.currentURI.spec};')
   assert check['uri']==original and '2 known tracking parameters removed' in check['status'],check
   copied=subprocess.check_output(['xclip','-selection','clipboard','-o'],env=env,timeout=10).decode()
   assert copied==expected,(copied,expected)
   print('PASS native Shields clipboard exactly retains raw query/fragment; navigation unchanged',flush=True)
   d.execute_script('document.getElementById("cyphra-shields-panel").hidePopup();')
   d.set_context(d.CONTEXT_CONTENT)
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
   d.set_context(d.CONTEXT_CHROME)
   end=time.monotonic()+15
   while not d.execute_script('return !!gBrowserInit?.delayedStartupFinished && !!window.CyphraWebProtection?.info?.ready;'):
    assert time.monotonic()<end,'Private browser initialization timed out';time.sleep(.2)
   d.set_context(d.CONTEXT_CONTENT)
   private=visit('guard-test.invalid')
   if private['uri']=='about:privatebrowsing':private=visit('guard-test.invalid')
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
   native_display.terminate()
server.shutdown()
