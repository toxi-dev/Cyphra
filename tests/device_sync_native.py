#!/usr/bin/env python3
"""Exercise the actual Cyphra Settings → Device sync entry point on two isolated native Gecko profiles."""
from pathlib import Path
import json, os, secrets, shutil, socket, ssl, subprocess, sys, tempfile, threading, time
from marionette_driver.marionette import Marionette
root=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(root/'server'))
from cyphra_sync import Server,Store
edition=json.loads((root/'cyphra.json').read_text())['edition']
assert edition=='public','Native sync UI fixture uses the public edition; other editions run source and UI fixtures.'
stage=root/'build'/edition/'linux/Cyphra'
def quiet(args):subprocess.run(args,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
def wait(predicate,label,seconds=35):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        if predicate():return
        time.sleep(.15)
    raise AssertionError(label)
with tempfile.TemporaryDirectory(prefix='cyphra-link-native-') as name:
    scratch=Path(name)
    ca=scratch/'ca.pem';ca_key=scratch/'ca.key';leaf=scratch/'leaf.pem';leaf_key=scratch/'leaf.key';csr=scratch/'leaf.csr'
    quiet(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=Cyphra disposable sync fixture CA','-addext','basicConstraints=critical,CA:TRUE','-keyout',str(ca_key),'-out',str(ca)])
    quiet(['openssl','req','-newkey','rsa:2048','-nodes','-subj','/CN=Cyphra local sync fixture','-keyout',str(leaf_key),'-out',str(csr)])
    ext=scratch/'leaf.ext';ext.write_text('subjectAltName=IP:127.0.0.1\nextendedKeyUsage=serverAuth\n')
    quiet(['openssl','x509','-req','-in',str(csr),'-CA',str(ca),'-CAkey',str(ca_key),'-CAcreateserial','-days','1','-extfile',str(ext),'-out',str(leaf)])
    invite=secrets.token_urlsafe(32)
    store=Store(scratch/'server-data',invite)
    server=Server(('127.0.0.1',0),store)
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(leaf,leaf_key);server.socket=ctx.wrap_socket(server.socket,server_side=True)
    thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    endpoint='https://127.0.0.1:'+str(server.server_port)
    # This display is used only for the two disposable browser processes.
    display=':96'
    xvfb=subprocess.Popen(['Xvfb',display,'-screen','0','1366x900x24'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    time.sleep(1)
    assert xvfb.poll() is None,'Native test display unavailable'
    wm=subprocess.Popen(['openbox','--sm-disable'],env=dict(os.environ,DISPLAY=display),stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    time.sleep(1)
    children=[];drivers=[]
    def browser(label):
        profile=scratch/label;profile.mkdir()
        quiet(['certutil','-N','--empty-password','-d','sql:'+str(profile)])
        quiet(['certutil','-A','-d','sql:'+str(profile),'-n','Cyphra disposable sync CA','-t','CT,,','-i',str(ca)])
        with socket.socket() as s:s.bind(('127.0.0.1',0));port=s.getsockname()[1]
        (profile/'user.js').write_text(f'user_pref("marionette.port",{port});\nuser_pref("browser.sessionstore.resume_from_crash", false);\nuser_pref("cyphra.home.welcomeDismissed", true);\n')
        env=dict(os.environ,HOME=str(profile),XDG_CONFIG_HOME=str(profile),XDG_CACHE_HOME=str(profile),DISPLAY=display,CYPHRA_MODE='personal',CYPHRA_EDITION='public',MOZ_CRASHREPORTER_DISABLE='1',MOZ_REMOTE_ALLOW_SYSTEM_ACCESS='1')
        for key in ('GH_TOKEN','GITHUB_TOKEN','GH_ENTERPRISE_TOKEN','GITHUB_ENTERPRISE_TOKEN'):env.pop(key,None)
        command=[str(stage/'runtime/librewolf'),'-app',str(stage/'runtime/browser/application.ini'),'-no-remote','-profile',str(profile),'--marionette','-remote-allow-system-access']
        child=subprocess.Popen(command,env=env,stdout=(profile/'process.log').open('wb'),stderr=subprocess.STDOUT,start_new_session=True)
        children.append(child)
        def ready():
            try:
                with socket.create_connection(('127.0.0.1',port),timeout=.2):return True
            except OSError:return False
        wait(ready,'Native Gecko did not listen for isolated test control',45)
        d=Marionette(host='127.0.0.1',port=port,socket_timeout=30);d.start_session();d.set_context(d.CONTEXT_CHROME);d.timeout.script=45
        drivers.append(d)
        wait(lambda:d.execute_script('return Services.prefs.getBoolPref("cyphra.ready",false) && !!document.getElementById("cyphra-settings-toolbar");'),'Browser chrome did not become ready')
        return d
    def open_sync(d):
        # The toolbar fallback may be hidden when the rail is visible. Click
        # the actual visible Settings control, as the user does.
        pos=d.execute_script('''const choices=[document.getElementById("cyphra-settings"),document.getElementById("cyphra-settings-toolbar")];
          const el=choices.find(e=>e&&e.getBoundingClientRect().width>0&&e.getBoundingClientRect().height>0&&getComputedStyle(e).display!=="none");
          const box=el?.getBoundingClientRect();return box?{id:el.id,x:Math.round((window.mozInnerScreenX+box.x+box.width/2)*window.devicePixelRatio),y:Math.round((window.mozInnerScreenY+box.y+box.height/2)*window.devicePixelRatio)}:null;''')
        assert pos,'No visible native Settings control'
        subprocess.run(['xdotool','mousemove',str(pos['x']),str(pos['y']),'click','1'],env=dict(os.environ,DISPLAY=display),check=True)
        wait(lambda:d.execute_script('return document.getElementById("cyphra-settings-panel")?.state === "open"'),'Device sync settings did not open')
        d.execute_script('document.getElementById("cyphra-settings-tab-device-sync").click();')
    def reopen_sync(d):
        # Same production entry point as the visible toolbar/rail, with the window focused.
        d.execute_script('window.focus(); const a=[document.getElementById("cyphra-settings"),document.getElementById("cyphra-settings-toolbar")].find(e=>e&&e.getBoundingClientRect().width>0&&e.getBoundingClientRect().height>0); window.CyphraSettings.open(a,"device-sync");')
        wait(lambda:d.execute_script('return document.getElementById("cyphra-settings-panel").state==="open";'),'Actual settings entry point failed to reopen')
    def extra_bookmark(d,guid,title,url):
        result=d.execute_async_script('const done=arguments[arguments.length-1]; const {PlacesUtils}=ChromeUtils.importESModule("resource://gre/modules/PlacesUtils.sys.mjs"); PlacesUtils.bookmarks.insert({guid:arguments[0], parentGuid:PlacesUtils.bookmarks.toolbarGuid,title:arguments[1],url:arguments[2]}).then(()=>done(true),()=>done(false));',script_args=[guid,title,url])
        assert result,'Could not create synthetic native bookmark'
    def info(d):return d.execute_script('const {Sync}=ChromeUtils.importESModule("resource://cyphra/modules/sync.sys.mjs"); return {configured:Sync.info().configured,lastSync:Sync.info().lastSync,revision:Sync.info().revision};')
    def close_profile(d,child):
        try:d.delete_session()
        except Exception:pass
        child.terminate()
        try:child.wait(timeout=15)
        except subprocess.TimeoutExpired:child.kill();child.wait()
        drivers.remove(d);children.remove(child)
    try:
        first=browser('first');extra_bookmark(first,'LinkNative01','Fixture first device','https://example.org/cyphra-first')
        open_sync(first)
        first.execute_script('document.getElementById("cyphra-sync-choose-create").click(); document.getElementById("cyphra-sync-server").value=arguments[0];document.getElementById("cyphra-sync-invite").value=arguments[1];document.getElementById("cyphra-sync-create").click();',script_args=[endpoint,invite])
        wait(lambda:info(first)['configured'] and info(first)['revision']==1,'First-device settings did not create an authenticated HTTPS vault')
        # The authenticated revision is written before the guarded action's
        # final UI refresh. Wait for that refresh and re-open if NSS changed focus.
        if first.execute_script('return document.getElementById("cyphra-settings-panel").state;') not in ('open','showing'):
            reopen_sync(first)
        def linked_controls():
            state=first.execute_script('return {panel:document.getElementById("cyphra-settings-panel").state,hidden:document.getElementById("cyphra-sync-connected").hidden,disabled:document.getElementById("cyphra-sync-copy-code").disabled,status:document.getElementById("cyphra-settings-status").textContent,info:document.getElementById("cyphra-sync-info").textContent};')
            if state['panel']=='closed':
                reopen_sync(first)
                return False
            return state['panel']=='open' and not state['hidden'] and not state['disabled']
        try: wait(linked_controls,'Linked device controls did not finish refreshing')
        except AssertionError:
            print('Safe UI state:',first.execute_script('return {panel:document.getElementById("cyphra-settings-panel").state,hidden:document.getElementById("cyphra-sync-connected").hidden,disabled:document.getElementById("cyphra-sync-copy-code").disabled,status:document.getElementById("cyphra-settings-status").textContent,info:document.getElementById("cyphra-sync-info").textContent};'),flush=True)
            raise
        # Actual native button retrieves and copies the secret. Never print it.
        first.execute_script('document.getElementById("cyphra-sync-copy-code").click();')
        try:
            wait(lambda:first.execute_script('return document.getElementById("cyphra-settings-status").textContent.startsWith("Code copied");'),'Native Copy linking code did not complete')
        except AssertionError:
            print('Copy state:',first.execute_script('return {panel:document.getElementById("cyphra-settings-panel").state,disabled:document.getElementById("cyphra-sync-copy-code").disabled,status:document.getElementById("cyphra-settings-status").textContent};'),flush=True)
            raise
        code=subprocess.check_output(['xclip','-o','-selection','clipboard'],env=dict(os.environ,DISPLAY=display),stderr=subprocess.DEVNULL,text=True).strip()
        assert code.startswith('cyphra-sync-v2.') and code.endswith('.public.personal'),'Unexpected linking code format'
        assert first.execute_script('return document.getElementById("cyphra-sync-code").hidden;'),'Copy unnecessarily exposed the code onscreen'
        close_profile(first,children[-1])
        second=browser('second');extra_bookmark(second,'LinkNative02','Fixture second device','https://example.org/cyphra-second')
        open_sync(second)
        def paste(value):
            return second.execute_script('const field=document.getElementById("cyphra-sync-pair");field.value=arguments[0];field.dispatchEvent(new Event("input"));return {disabled:document.getElementById("cyphra-sync-pair-device").disabled,preview:document.getElementById("cyphra-sync-pair-preview").textContent};',script_args=[value])
        wrong=paste(code.rsplit('.',2)[0]+'.team.work')
        assert wrong['disabled'] and 'matching Cyphra edition' in wrong['preview'] and not info(second)['configured'],'Wrong-scope input was not refused before linking'
        right=paste(code)
        assert not right['disabled'] and endpoint in right['preview'] and code not in right['preview'],'Code-only link preview is not safe or functional'
        second.execute_script('document.getElementById("cyphra-sync-pair-device").click();')
        wait(lambda:info(second)['revision']==2 and bool(info(second)['lastSync']),'One Link & sync action did not authenticate and complete first merge')
        checked=second.execute_async_script('const done=arguments[arguments.length-1];const {PlacesUtils}=ChromeUtils.importESModule("resource://gre/modules/PlacesUtils.sys.mjs"); Promise.all([PlacesUtils.bookmarks.fetch("LinkNative01"),PlacesUtils.bookmarks.fetch("LinkNative02")]).then(items=>done(items.every(Boolean)),()=>done(false));')
        assert checked,'Existing local and remote bookmarks were not both preserved'
        wait(lambda:second.execute_script('return document.getElementById("cyphra-sync-pair").value==="" && !document.getElementById("cyphra-sync-connected").hidden && document.getElementById("cyphra-sync-info").textContent.includes("Last successful sync") && !document.getElementById("cyphra-sync-reveal-code").disabled;'),'Native settings did not show confirmed synced state or clear secret input')
        second.execute_script('document.getElementById("cyphra-sync-reveal-code").click();')
        wait(lambda:second.execute_script('return !document.getElementById("cyphra-sync-code").hidden;'),'Existing linked device could not reveal code')
        second.execute_script('document.getElementById("cyphra-sync-reveal-code").click();')
        wait(lambda:second.execute_script('return document.getElementById("cyphra-sync-code").hidden && document.getElementById("cyphra-sync-code").value==="";'),'Hiding linking code did not clear it')
        with store.connect() as db:
            row=db.execute('SELECT revision,envelope FROM vaults').fetchone()
            assert row[0]==2 and 'cyphra-first' not in row[1] and 'cyphra-second' not in row[1],'Server did not retain only encrypted bookmark data'
        print('PASS: actual native Settings create, copy, wrong-profile rejection, code-only Link & sync, local/remote bookmarks merged via disposable HTTPS, success status, reveal/hide and opaque server ciphertext.',flush=True)
    finally:
        for d in drivers[:]:
            try:d.delete_session()
            except Exception:pass
        for child in children:
            child.terminate()
            try:child.wait(timeout=10)
            except subprocess.TimeoutExpired:child.kill()
        wm.terminate()
        xvfb.terminate()
        server.shutdown();server.server_close()

