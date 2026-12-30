import os,sys,subprocess,json,hashlib,importlib.util,tempfile,uuid,threading
from pathlib import Path
from http.server import HTTPServer
root=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('native',root/'tests/windows-release-native.py')
n=importlib.util.module_from_spec(spec);spec.loader.exec_module(n)
assert os.name=='nt' and os.environ.get('GITHUB_ACTIONS')=='true' and os.environ.get('RUNNER_ENVIRONMENT')=='github-hosted'
assert os.environ['GITHUB_REPOSITORY']=='toxi-dev/Cyphra'
tmp=Path(tempfile.mkdtemp(dir=os.environ['RUNNER_TEMP']));app=tmp/'Installed Cyphra';engine=app/'runtime/librewolf.exe';launcher=app/'Cyphra.exe'
repo='toxi-dev/Cyphra'
def gh(*args):return subprocess.check_output(['gh',*args]).decode().strip()
def installer(v):
 tag='v'+v
 # The hosted workflow credential stays inside gh; no credential inherited by installed browser.
 rel=json.loads(gh('release','view',tag,'-R',repo,'--json','isDraft,targetCommitish,assets,isPrerelease'))
 assert rel['isDraft']==(v=='0.9.2') and not rel['isPrerelease']
 if v=='0.9.2':assert rel['targetCommitish']==os.environ['CYPHRA_CANDIDATE_COMMIT']
 dst=tmp/v;dst.mkdir()
 manifest=dst/'cyphra-update.json'
 subprocess.run(['gh','release','download',tag,'-R',repo,'--pattern',manifest.name,'--dir',str(dst)],check=True)
 m=json.loads(subprocess.check_output(['node',str(root/'tests/verify-release-native.mjs'),str(manifest),v],env=n.public_environment()))
 assert m['repository']==repo and m['version']==v
 p=m['assets']['win-x64'];asset=next(a for a in rel['assets'] if a['name']==p['name'])
 assert asset['digest']=='sha256:'+p['sha256'] and asset['size']==p['size']
 subprocess.run(['gh','release','download',tag,'-R',repo,'--pattern',p['name'],'--dir',str(dst)],check=True)
 exe=dst/p['name'];assert exe.stat().st_size==p['size'] and hashlib.file_digest(exe.open('rb'),'sha256').hexdigest()==p['sha256']
 return exe
old=installer('0.9.1');new=installer('0.9.2')
profile=n.local_app_data()/'Cyphra/Profile-Personal';profiles={'personal':profile};ports={'personal':n.free_port()};drivers={}
assert not profile.exists()
n.create_automation_profiles(profiles,ports,uuid.uuid4().hex,'migration')
env=dict(n.public_environment(),MOZ_HEADLESS='1',MOZ_MARIONETTE='1',MOZ_REMOTE_ALLOW_SYSTEM_ACCESS='1')
server=HTTPServer(('127.0.0.1',0),n.Page);threading.Thread(target=server.serve_forever,daemon=True).start()
url=f'http://localhost:{server.server_port}/';value=uuid.uuid4().hex
try:
 n.native_command([str(old),'/S','/D='+str(app)],240)
 assert json.loads((app/'cyphra.json').read_text())['version']=='0.9.1'
 def start():
  subprocess.run([str(launcher),'--personal',url],env=env,timeout=25,check=True)
  d=drivers['personal']=n.connect(ports['personal']);info=n.mode_info(d)
  assert info['edition']=='public' and info['mode']=='personal' and info['locked'] and info['telemetry']==False and info['sandbox']>=4
  return d,info
 d,info=start();assert info['engine']['appVersion']=='158.0.1' and info['engine']['platformVersion']=='158.0.1'
 d.set_context(d.CONTEXT_CONTENT);d.navigate(url)
 d.execute_script("document.cookie='fixture='+arguments[0]+'; Path=/; Max-Age=86400; SameSite=Lax';localStorage.setItem('cyphra-fixture',arguments[0]);",script_args=[value])
 d.set_context(d.CONTEXT_CHROME)
 bookmark=n.async_call(d,"const {PlacesUtils}=ChromeUtils.importESModule('resource://gre/modules/PlacesUtils.sys.mjs');return (await PlacesUtils.bookmarks.insert({parentGuid:PlacesUtils.bookmarks.toolbarGuid,url:arguments[0],title:'Upgrade fixture'})).guid;",[url+'bookmark'])
 n.close_drivers(drivers,engine);n.profile_lock(profile,False)
 inventory=n.profile_hashes(profiles,include_lock=True);assert inventory
 n.native_command([str(new),'/S','/D='+str(app)],240)
 assert n.profile_hashes(profiles,include_lock=True)==inventory
 assert json.loads((app/'cyphra.json').read_text())['version']=='0.9.2'
 d,info=start();n.current_engine_identity(info['engine'],n.packaged_engine_identity(app))
 assert n.async_call(d,"const {PlacesUtils}=ChromeUtils.importESModule('resource://gre/modules/PlacesUtils.sys.mjs');return (await PlacesUtils.bookmarks.fetch(arguments[0])).title;",[bookmark])=='Upgrade fixture'
 d.set_context(d.CONTEXT_CONTENT);d.navigate(url)
 assert d.execute_script("return {cookie:document.cookie,storage:localStorage.getItem('cyphra-fixture')};")=={'cookie':'fixture='+value,'storage':value}
 print('PASS signed 0.9.1 to 0.9.2 installer upgrade; Gecko 158.0.1 to 162.0.1; closed profile exact; bookmark, cookie, storage and sandbox checked.',flush=True)
finally:
 n.close_drivers(drivers,engine);server.shutdown()
