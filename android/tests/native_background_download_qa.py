#!/usr/bin/env python3
"""Real Gecko attachment, background/lock, progress, file integrity; isolated API35 AVD only."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import hashlib,os,re,shlex,subprocess,sys,threading,time
from pathlib import Path
import xml.etree.ElementTree as ET
assert len(sys.argv)==3 and sys.argv[1]=="--disposable-acer-api35"
out=Path(sys.argv[2]);out.mkdir(mode=0o700,parents=True,exist_ok=False)
assert os.environ.get('ANDROID_ADB_SERVER_PORT')=='15037'
adb='/var/tmp/cyphra-android-074/sdk/platform-tools/adb'
serial='127.0.0.1:5575';pkg='org.cyphra.browser.home.debug'
def ad(*args,timeout=24,check=True):
    r=subprocess.run([adb,'-s',serial,*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout,check=check)
    return r.stdout.decode(errors='replace').strip()
assert ad('shell','getprop','ro.kernel.qemu')=='1' and ad('shell','getprop','ro.build.version.sdk')=='35'
PORT=15798; uri=f'http://127.0.0.1:{PORT}'
RUN=str(time.time_ns()); names={x:f'Cyphra-{x}-{RUN}.bin' for x in ('known','unknown','cancel')}
chunk=bytes(range(256))*128; expected=hashlib.sha256(chunk*400).hexdigest()
requests={x:0 for x in names}; lock=threading.Lock()
class Fixture(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def do_GET(self):
        if self.path=='/':
            body=('<!doctype html><meta name="viewport" content="width=device-width, initial-scale=1"><title>Cyphra download test</title>'
                  '<h1>Transfer test</h1>'+''.join(f'<p><a style="font-size:22px;display:block;padding:16px" href="/{x}">Start {x} attachment</a></p>' for x in names)).encode()
            self.send_response(200);self.send_header('Content-Type','text/html');self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body);return
        kind=self.path[1:]
        if kind not in names:return self.send_error(404)
        with lock:requests[kind]+=1
        self.send_response(200);self.send_header('Content-Type','application/octet-stream')
        self.send_header('Content-Disposition',f'attachment; filename="{names[kind]}"')
        if kind=='unknown':self.send_header('Transfer-Encoding','chunked')
        else:self.send_header('Content-Length',str(len(chunk)*400))
        self.end_headers()
        try:
            for i in range(400):
                self.wfile.write((b'8000\r\n'+chunk+b'\r\n') if kind=='unknown' else chunk)
                self.wfile.flush();time.sleep(.17)
            if kind=='unknown':self.wfile.write(b'0\r\n\r\n');self.wfile.flush()
        except (BrokenPipeError,ConnectionResetError):
            pass
    def log_message(self,*a):pass
server=ThreadingHTTPServer(('127.0.0.1',PORT),Fixture)
threading.Thread(target=server.serve_forever,daemon=True).start()
xp='/sdcard/cyphra081-download-testing.xml'
def read_nodes():
    ad('shell','rm','-f',xp)
    ad('shell','uiautomator','dump',xp,timeout=17)
    raw=ad('shell','cat',xp)
    return raw,list(ET.fromstring(raw).iter('node'))
def options(n):return [(n.get(k) or '').strip().casefold() for k in ('text','content-desc')]
def tap(n):
    x1,y1,x2,y2=map(int,re.findall(r'\d+',n.attrib['bounds']))
    if x2<=x1 or y2<=y1:raise RuntimeError('Empty UI node')
    ad('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
def find(text,stamp,timeout=55,prefix=False):
    end=time.monotonic()+timeout
    seen=[]
    while time.monotonic()<end:
        try:
            raw,nodes=read_nodes()
            seen=[v for n in nodes for v in options(n) if v]
            for n in nodes:
                if n.get('package')==pkg and ((any(v.startswith(text.casefold()) for v in options(n))) if prefix else text.casefold() in options(n)):
                    (out/(stamp+'.xml')).write_text(raw);return n
            if any("isn't responding" in x or "isn’t responding" in x for x in seen):
                q=next((x for x in nodes if x.get('package') in ('android','com.android.systemui') and 'wait' in options(x)),None)
                if q is not None:tap(q)
        except (ET.ParseError,subprocess.SubprocessError,RuntimeError):pass
        time.sleep(1)
    raise RuntimeError(f'No {text!r}. UI: {seen[:35]}')
def show(kind):
    tap(find(f'Start {kind} attachment',f'{kind}-page'))
    find('Download file?',f'{kind}-confirmation')
    find(names[kind],f'{kind}-filename',prefix=True)
    tap(find('Download',f'{kind}-action'))
    # The native progress dialog keeps changing while the network is active.
    # Its matching Android foreground notification is sampled independently.

def wait_file(kind,timeout=100):
    path='/sdcard/Download/Cyphra/'+names[kind]
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        if ad('shell','test','-f',path,check=False)=='': # empty also for test failure; sha succeeds only when published
            row=ad('shell','sha256sum',path,check=False)
            if row.startswith(expected+' '): return path
        time.sleep(1.5)
    raise AssertionError('No confirmed complete publication: '+names[kind])
def notice():
    raw=ad('shell','dumpsys','notification','--noredact')
    matches=re.split(r'(?=NotificationRecord\()',raw)
    for record in matches:
        if f'pkg={pkg} ' not in record or 'id=15201 ' not in record:continue
        progress=re.search(r'android\.progress=(?:(?:Integer|int)\s*\()?([0-9]+)',record)
        indefinite=re.search(r'android\.progressIndeterminate=(?:(?:Boolean|boolean)\s*\()?(true|false)',record)
        if progress and indefinite:return int(progress[1]),indefinite[1]=='true'
    raise RuntimeError('No matching notification progress values')
def wait_notice(pred,seconds=32):
    end=time.monotonic()+seconds
    last=None
    while time.monotonic()<end:
        try:
            last=notice()
            if pred(last):return last
        except RuntimeError:pass
        time.sleep(1)
    raise AssertionError(f'Notification predicate did not pass; last={last}')
try:
    ad('reverse',f'tcp:{PORT}',f'tcp:{PORT}')
    ad('shell','pm','grant',pkg,'android.permission.POST_NOTIFICATIONS')
    ad('shell','am','start','-W','-a','android.intent.action.VIEW','-d',uri+'/',
       '-n',pkg+'/org.cyphra.browser.LauncherActivity')
    show('known')
    first=wait_notice(lambda n: 0<n[0]<85 and not n[1])
    ad('shell','am','start','-W','-a','android.settings.SETTINGS')
    app_background=ad('shell','dumpsys','activity','activities')
    foreground=[l for l in app_background.splitlines() if 'topResumedActivity=' in l]
    assert foreground and all(pkg not in l for l in foreground),foreground
    view=ad('shell','dumpsys','activity','services',pkg)
    assert 'WebsiteDownloads$Personal' in view and 'isForeground=true' in view,view
    ad('shell','input','keyevent','223')  # KEYCODE_SLEEP, not power-off.
    power=ad('shell','dumpsys','power')
    assert re.search(r'mWakefulness=(Asleep|Dozing)',power),power[:500]
    later=wait_notice(lambda n: n[0]>first[0] and not n[1])
    (out/'background-progress.txt').write_text(f'Before app switch: {first[0]}%; after app switch + screen sleep: {later[0]}%\n')
    wait_file('known')
    print(f'PASS known download advanced after app switch and sleep ({first[0]}% → {later[0]}%), exact SHA-256',flush=True)
    ad('shell','input','keyevent','224');ad('shell','input','keyevent','82')
    ad('shell','am','start','-W','-a','android.intent.action.VIEW','-d',uri+'/',
       '-n',pkg+'/org.cyphra.browser.LauncherActivity')
    ad('shell','input','keyevent','4') # dismiss the completed known-file progress card
    show('unknown')
    wait_notice(lambda n:n[1])
    wait_file('unknown')
    print('PASS unknown-size attachment used indeterminate progress and correct bytes',flush=True)
    try:tap(find('Hide','hide-unknown',timeout=6))
    except RuntimeError:ad('shell','input','keyevent','4')
    show('cancel')
    tap(find('Cancel download','cancel-control'))
    find('Download canceled','cancelled',timeout=32)
    expression=f"_display_name='{names['cancel']}'"
    result=ad('shell','content query --uri content://media/external/downloads '
              '--projection _display_name:is_pending --where '+shlex.quote(expression))
    assert 'No result found' in result, result
    ad('shell','test ! -e '+shlex.quote('/sdcard/Download/Cyphra/'+names['cancel']))
    assert requests=={'known':1,'unknown':1,'cancel':1},requests
    tap(find('Close','close-cancel'))
    tap(find('Menu','menu-downloads'))
    tap(find('Downloads','open-downloads'))
    system_seen=False
    for _ in range(10):
        state=ad('shell','dumpsys','activity','activities')
        if any('topResumedActivity=' in l and ('documentsui' in l or 'downloads' in l) for l in state.splitlines()):
            system_seen=True;break
        time.sleep(1)
    assert system_seen,'Android Downloads UI did not open'
    print('PASS Android Downloads opened from Cyphra; canceled attachment unpublished and all three responses requested once',flush=True)
    (out/'PASS').write_text(f'Foreground service / background / locked / real progress / size unknown / cancel / Android Downloads / no refetch; SHA-256 {expected}\n')
finally:
    ad('shell','input','keyevent','224',check=False)
    ad('reverse','--remove',f'tcp:{PORT}',check=False)
    server.shutdown()
