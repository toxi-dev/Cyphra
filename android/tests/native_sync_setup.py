#!/usr/bin/env python3
"""Check the real Android settings flow rejects a foreign-profile code before any network action."""
import base64,time
from native_ui_smoke import nodes,launch,click,shell
package='org.cyphra.browser.public'
try:
    launch(package,'personal','https://example.org/')
except Exception:
    print('Foreground activity:',shell('dumpsys activity activities | grep mResumedActivity | tail -2'),flush=True)
    print('Visible native controls:',[(n.get('text','')[:80],n.get('content-desc','')[:80],n.get('enabled')) for n in nodes() if n.get('text') or n.get('content-desc')][:35],flush=True)
    raise
click('Menu')
click('Settings')
click('Encrypted sync')
click('Link this device')
tree=nodes()
assert not any('HTTPS sync server' in n.get('text','') for n in tree),'Pairing requires redundant server entry'
def enabled():
    return next((n.get('enabled') for n in nodes() if n.get('text','').casefold()=='link & sync'),None)
assert enabled()=='false','Empty pairing code allowed an action'
click('Linking code')
server=base64.urlsafe_b64encode(b'https://127.0.0.1:9').decode().rstrip('=')
secret=base64.urlsafe_b64encode(bytes([7])*32).decode().rstrip('=')
wrong='cyphra-sync-v2.'+server+'.'+'1'*32+'.'+secret+'.team.work'
shell('input text '+wrong)
time.sleep(.4)
assert enabled()=='false','Foreign profile permitted linking'
assert any('Open the matching Cyphra edition and profile.' in n.get('text','') for n in nodes()),'Native UI did not explain foreign profile refusal'
shell('input keyevent KEYCODE_BACK')
click('Cancel')
assert any(n.get('text')=='Not linked' for n in nodes()),'Invalid code altered pairing state'
print('PASS: Android native Settings → Encrypted sync → Link this device uses one code, blocks blank/wrong-profile submissions, and keeps profile unlinked.')

