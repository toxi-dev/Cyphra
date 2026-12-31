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
# Input through the real keyboard, in bounded chunks to avoid emulator key loss.
for i in range(0,len(wrong),24):
    shell('input text '+wrong[i:i+24])
    time.sleep(.15)
shell('input keyevent KEYCODE_BACK')  # dismiss IME, not dialog
time.sleep(.4)
def labels():
    return [n.get('text','') for n in nodes() if n.get('password')!='true']
def visible_input_lengths():
    return [(n.get('class'),len(n.get('text','')),n.get('focused')) for n in nodes() if n.get('password')=='true']
assert enabled()=='false','Foreign profile permitted linking'
if not any('Open the matching Cyphra edition and profile.' in value for value in labels()):
    print('Non-password UI labels:',labels()[:25], 'masked input lengths:',visible_input_lengths(),flush=True)
    raise AssertionError('Native UI did not explain foreign profile refusal')
# Replace the inactive wrong-scope code with a matching synthetic code and
# verify validation enables submission without actually sending the code.
click('Linking code') if not visible_input_lengths() else None
for node in nodes():
    if node.get('password')=='true':
        import re
        x1,y1,x2,y2=map(int,re.findall(r'\\d+',node.get('bounds')))
        shell(f'input tap {(x1+x2)//2} {(y1+y2)//2}')
        break
# Move to the end and delete only synthetic text via key events.
shell('input keyevent KEYCODE_MOVE_END')
shell('input keyevent '+' '.join(['KEYCODE_DEL']*len(wrong)))
right=wrong.rsplit('.',2)[0]+'.public.personal'
for i in range(0,len(right),24):
    shell('input text '+right[i:i+24])
    time.sleep(.15)
shell('input keyevent KEYCODE_BACK');time.sleep(.4)
assert enabled()=='true','Matching profile did not enable link action'
assert any('Code format matches' in value for value in labels()),'Valid code did not show server preview'
click('Cancel')
assert any(n.get('text')=='Not linked' for n in nodes()),'Input validation altered pairing state'
print('PASS: Android native Settings → Encrypted sync → Link this device uses one code, blocks blank/wrong-profile submissions, and keeps profile unlinked.')

