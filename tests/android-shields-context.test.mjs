import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { webcrypto } from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const assets = process.env.CYPHRA_TEST_ANDROID_SHIELDS
  ? pathToFileURL(resolve(process.env.CYPHRA_TEST_ANDROID_SHIELDS) + '/')
  : new URL('../android/app/src/main/assets/shields/', import.meta.url);
const extensionId = 'android-shields@cyphra.org';
const oldURL = 'http://localhost:8765/page';
const downloadURL = 'http://127.0.0.1:8765/download';
const oldId = 'a'.repeat(32), newId = 'b'.repeat(32);

async function harness({work=true, disabledHosts=[], filterStorage={}, filterFeeds=null}={}) {
  const listeners = {}, events = [], live = new Map(), timers = new Map();
  let timerId = 0, contextReply;
  const event = name => ({addListener(fn, filter, flags) {
    if (name === 'request') {
      assert.deepEqual([...flags], ['blocking']);
      assert.ok(filter.urls.includes('http://*/*') && filter.urls.includes('https://*/*'));
    }
    listeners[name] = fn;
  }});
  const native = {onMessage:event('native'), onDisconnect:event('disconnect'), postMessage:value=>events.push(value)};
  const sandbox = vm.createContext({URL, TextEncoder, TextDecoder, AbortController, Response, crypto:webcrypto,
    setTimeout(fn) { const id=++timerId;timers.set(id,fn);return id; }, clearTimeout:id=>timers.delete(id),
    fetch:async(url, options)=>{if(String(url).startsWith('https://')){
      assert.ok(filterFeeds && Object.prototype.hasOwnProperty.call(filterFeeds,url));
      assert.equal(options.credentials,'omit');assert.equal(options.redirect,'error');
      assert.equal(options.referrerPolicy,'no-referrer');
      const value=filterFeeds[url];
      const response=new Response(value?.text??'',{status:value?.status??500});
      Object.defineProperty(response,'url',{value:url});
      return response;
    }
    assert.match(url, /^moz-extension:\/\/fixture\/(filters|vendor)\//);
      const file=new URL(String(url).replace('moz-extension://fixture/', ''),assets);
      const bytes=fs.readFileSync(file);return {ok:true,json:async()=>JSON.parse(bytes),arrayBuffer:async()=>Uint8Array.from(bytes).buffer};},
    browser:{storage:{local:{get:async k=>({[k]:filterStorage[k]}),
      set:async object=>Object.assign(filterStorage,JSON.parse(JSON.stringify(object)))}},
      webNavigation:{onBeforeNavigate:event('navigate'),onHistoryStateUpdated:event('history'),onReferenceFragmentUpdated:event('fragment')},
      webRequest:{onBeforeRequest:event('request')}, tabs:{onRemoved:event('remove'),
        sendMessage:async(id,message)=>message.type==='document-context'?(contextReply?contextReply():live.get(id)):undefined},
      runtime:{id:extensionId,onMessage:event('message'),connectNative:()=>native,getURL:path=>'moz-extension://fixture/'+path}}});
  const manifest=JSON.parse(fs.readFileSync(new URL('manifest.json',assets)));
  assert.equal(manifest.browser_specific_settings.gecko.id,extensionId);
  for (const permission of ['<all_urls>', 'webRequest', 'webRequestBlocking', 'nativeMessaging']) {
    assert.ok(manifest.permissions.includes(permission));
  }
  for (const file of manifest.background.scripts) {
    vm.runInContext(fs.readFileSync(new URL(file,assets),'utf8'),sandbox);
  }
  assert.equal(listeners.request({type:'script',tabId:-1,url:oldURL}).cancel,true);
  listeners.native({type:'configuration',work,disabledHosts});
  const deadline=Date.now()+5000;
  while(!events.some(value=>value.type==='ready')) {
    assert.ok(Date.now()<deadline,'Actual bundled matcher did not verify/start.');
    await new Promise(resolve=>setImmediate(resolve));
  }
  let requestId=0;
  const request=(url,documentUrl,type='script')=>listeners.request({tabId:1,frameId:0,type,url,documentUrl,requestId:String(++requestId)});
  const navigate=url=>{listeners.navigate({tabId:1,frameId:0,url});return request(url,undefined,'main_frame');};
  const commit=async(url,documentId=oldId)=>{live.set(1,{url,documentId});
    await listeners.message({type:'snapshot',documentId},{id:extensionId,tab:{id:1},frameId:0,url});};
  const tick=async()=>{await new Promise(resolve=>setImmediate(resolve));for(const [id,fn] of [...timers]){timers.delete(id);fn();}};
  const snapshot=()=>JSON.parse(vm.runInContext('JSON.stringify(snapshot(1))',sandbox));
  const restore=async url=>{listeners.native({type:'restore-document',tabId:1,url});await tick();};
  return {listeners,events,live,request,navigate,commit,tick,snapshot,restore,
    configure:disabledHosts=>listeners.native({type:'configuration',work,disabledHosts}),
    hold:fn=>{contextReply=fn;}};
}

test('Personal and Work apply bundled lists by default, bypass only the chosen host and resume immediately',async()=>{
  const site='http://127.0.0.1:8765/';
  const other='http://127.0.0.2:8765/';
  for (const work of [false,true]) {
    const h=await harness({work});
    h.navigate(site);await h.commit(site);
    assert.equal(h.request(site+'normal/probe.js',site).cancel,undefined);
    assert.equal(h.request(site+'api/content',site,'xmlhttprequest').cancel,undefined);
    assert.equal(h.request(site+'ads/cbr.js',site).cancel,true);
    assert.equal(h.request(site+'ads/%63br.js',site).cancel,true);
    assert.equal(h.request(site+'ads/banners/spot.svg',site,'image').cancel,true);
    assert.equal(h.request(site+'__core/metrics.js',site).cancel,true);
    assert.equal(h.request(site+'api/adtracking',site,'xmlhttprequest').cancel,true);
    assert.equal(h.request(other+'third-party/probe.js',site).cancel,work || undefined);
    assert.equal(h.snapshot().filters,5);
    assert.equal(h.snapshot().strict,Number(work));
    h.configure(['127.0.0.1']);
    assert.equal(h.request(site+'ads/cbr.js',site).cancel,undefined);
    assert.equal(h.request(site+'api/1/envelope?sentry_key=fixture',site,'ping').cancel,true);
    assert.equal(h.request(site+'ads/cbr.js',other).cancel,true);
    assert.equal(h.request(site+'ads/cbr.js',undefined).cancel,undefined,'known tab keeps its own site policy');
    const restored=await harness({work,disabledHosts:['127.0.0.1']});
    for (let i=0;i<2;i++) {
      assert.equal(restored.request(site+'ads/cbr.js',undefined).cancel,true,'a destination cannot grant itself an exception');
    }
    restored.navigate(site);await restored.commit(site);
    assert.equal(restored.request(site+'ads/%63br.js',site).cancel,undefined);
    restored.configure([]);
    assert.equal(restored.request(site+'ads/%63br.js',site).cancel,true);
    assert.equal(restored.request(site+'normal/probe.js',site).cancel,undefined);
    restored.listeners.disconnect();
    assert.equal(restored.request(site+'normal/probe.js',site).cancel,true);
  }
});

test('Android attachment retains real cancellations from the old live document',async()=>{
  const h=await harness();h.navigate(oldURL);await h.commit(oldURL);
  assert.equal(h.request('http://localhost:8765/ads/cbr.js',oldURL).cancel,true);
  h.navigate(downloadURL);
  assert.equal(h.request('http://localhost:8765/ads/cbr.js?pending=1',oldURL).cancel,true);
  assert.equal(h.request('http://localhost:8765/api/1/envelope?sentry_key=fixture',oldURL,'ping').cancel,true);
  await h.restore(oldURL);
  assert.equal(h.snapshot().host,'localhost');assert.equal(h.snapshot().blocked,3);
  assert.equal(h.snapshot().filters,2);assert.equal(h.snapshot().telemetry,1);
  await h.restore(oldURL);assert.equal(h.snapshot().blocked,3,'A duplicate restore must not clear or invent counters.');
  assert.equal(h.events.some(value=>value.type==='failure'),false);
  assert.equal(h.request('http://localhost:8765/ads/cbr.js?after=1',oldURL).cancel,true);
  assert.equal(h.snapshot().blocked,4);
});

test('Android cross-host attachment exceptions keep the actual document policy in both directions',async()=>{
  for(const disabled of ['localhost','127.0.0.1']) {
    const h=await harness();h.configure([disabled]);h.navigate(oldURL);await h.commit(oldURL);h.navigate(downloadURL);
    const expected=disabled==='localhost'?undefined:true;
    assert.equal(h.request('http://localhost:8765/ads/cbr.js',oldURL).cancel,expected,'Pending attachment must not supply the site exception.');
    assert.equal(h.request('http://127.0.0.1:8765/third-party/probe.js',oldURL).cancel,expected);
    assert.equal(h.request('http://localhost:8765/api/1/envelope?sentry_key=fixture',oldURL,'ping').cancel,true);
    await h.restore(oldURL);
    assert.equal(h.request('http://localhost:8765/ads/cbr.js?after=1',oldURL).cancel,expected);
    assert.equal(h.snapshot().blocked,disabled==='localhost'?1:4);
    assert.equal(h.snapshot().telemetry,1);
  }
});

test('An asynchronous attachment restore cannot overwrite a newer committed document',async()=>{
  const h=await harness();h.navigate(oldURL);await h.commit(oldURL);h.navigate(downloadURL);
  let resolve;h.hold(()=>new Promise(done=>{resolve=done;}));
  h.listeners.native({type:'restore-document',tabId:1,url:oldURL});
  h.navigate('https://new.example.org/page');await h.commit('https://new.example.org/page',newId);
  resolve({url:oldURL,documentId:oldId});await h.tick();
  assert.equal(h.snapshot().host,'new.example.org');assert.equal(h.snapshot().blocked,0);
  assert.equal(h.events.some(value=>value.type==='failure'),false,'Superseded replies are ignored, not turned into browser failures.');
});

test('Trusted same-document history changes retain identity and genuine counts across an attachment',async()=>{
  const h=await harness();h.navigate(oldURL);await h.commit(oldURL);
  h.request('http://localhost:8765/ads/cbr.js',oldURL);
  const changed='http://localhost:8765/updated-route#section';h.live.set(1,{url:changed,documentId:oldId});
  h.listeners.history({tabId:1,frameId:0,url:changed});await h.tick();h.navigate(downloadURL);
  await h.restore(changed);assert.equal(h.snapshot().host,'localhost');assert.equal(h.snapshot().blocked,1);
  assert.equal(h.events.some(value=>value.type==='failure'),false);
});

test('Website messages cannot assert a document identity or restore counters',async()=>{
  const h=await harness();h.navigate(oldURL);await h.commit(oldURL);h.navigate(downloadURL);
  await h.listeners.message({type:'snapshot',documentId:oldId},{id:'website.example',tab:{id:1},frameId:0,url:oldURL});
  await h.listeners.message({type:'restore-document',tabId:1,url:oldURL},{id:extensionId,tab:{id:1},frameId:0,url:oldURL});
  assert.equal(h.snapshot().host,'127.0.0.1');
});

test('The isolated document identity works on ordinary HTTP without the secure-context randomUUID API',async()=>{
  let listener;const native=[];
  const sandbox=vm.createContext({crypto:{getRandomValues:array=>webcrypto.getRandomValues(array)},location:{href:'http://ordinary.example/page'},
    document:{readyState:'loading',addEventListener(){}},window:{addEventListener(){}},
    browser:{runtime:{onMessage:{addListener:value=>{listener=value;}},sendMessage:async()=>({tabId:1,snapshot:{ready:true}}),
      sendNativeMessage:async(_name,message)=>native.push(message)}}});
  vm.runInContext(fs.readFileSync(new URL('content.js',assets),'utf8'),sandbox);
  const context=await listener({type:'document-context'});await new Promise(resolve=>setImmediate(resolve));
  assert.match(context.documentId,/^[a-f0-9]{32}$/);assert.equal(context.url,'http://ordinary.example/page');
  assert.equal(native[0].documentId,context.documentId);assert.equal(vm.runInContext('window.documentId',sandbox),undefined);
});


test('manual Android refresh applies both lists, persists and preserves old rules after partial or invalid downloads', async()=>{
  const storage = {};
  const easylist = 'https://easylist.to/easylist/easylist.txt';
  const easyprivacy = 'https://easylist.to/easylist/easyprivacy.txt';
  const marker = 'https://new-filter-fixture.invalid/cyphra-refresh-proof.js';
  const site = 'https://normal-page.invalid/';
  const feeds = {
    [easylist]: {status:200,text:fs.readFileSync(new URL('filters/easylist.txt', assets),'utf8')+'\n||new-filter-fixture.invalid/cyphra-refresh-proof.js\n'},
    [easyprivacy]: {status:200,text:fs.readFileSync(new URL('filters/easyprivacy.txt', assets),'utf8')},
  };
  async function update(h,id) {
    h.listeners.native({type:'refresh-filter-lists',requestId:id});
    const deadline=Date.now()+10000;
    let r;
    while(!(r=h.events.find(value=>value.type==='filter-update-result'&&value.requestId===id))){
      assert.ok(Date.now()<deadline,'Filter update did not return');
      await new Promise(resolve=>setImmediate(resolve));
    }
    return r;
  }
  const h=await harness({work:false,filterStorage:storage,filterFeeds:feeds});
  h.navigate(site);await h.commit(site);
  assert.notEqual(h.request(marker,site).cancel,true);
  assert.equal((await update(h,31)).ok,true);
  assert.equal(h.request(marker,site).cancel,true);
  assert.equal(h.request(site+'normal/probe.js',site).cancel,undefined);
  assert.equal(h.request(site+'ads/%63br.js',site).cancel,true);
  assert.equal(h.request(site+'__core/metrics.js',site).cancel,true);
  h.configure(['normal-page.invalid']);
  assert.notEqual(h.request(marker,site).cancel,true);
  h.configure([]);
  feeds[easyprivacy]={status:503,text:''};
  assert.equal((await update(h,32)).ok,false);
  assert.equal(h.request(marker,site).cancel,true);
  feeds[easyprivacy]={status:200,text:'[Adblock Plus 1.1]\n||truncated.invalid^\n'};
  assert.equal((await update(h,33)).ok,false);
  assert.equal(h.request(marker,site).cancel,true);
  const reopened=await harness({work:false,filterStorage:storage,filterFeeds:feeds});
  reopened.navigate(site);await reopened.commit(site);
  assert.equal(reopened.request(marker,site).cancel,true);
});
test('live threat protection cancels before transport and survives malformed refresh, independently of exceptions',async()=>{
  const base=fs.readFileSync(new URL('filters/threat-domains.txt',assets),'utf8');
  const snapshot={list:base+'\nguard-test.invalid\n',updatedAt:new Date().toISOString()};
  const storage={'cyphra-threat-list-v1':snapshot};
  const source='https://hole.cert.pl/domains/v2/domains.txt';
  const feeds={[source]:{text:'<html>not a list</html>',status:200}};
  const h=await harness({work:false,disabledHosts:['guard-test.invalid'],filterStorage:storage,filterFeeds:feeds});
  const ready=h.events.find(v=>v.type==='ready');
  assert.ok(ready.threatCount>100000);
  assert.equal(h.navigate('https://guard-test.invalid/').redirectUrl,'moz-extension://fixture/web-protection-blocked.html');
  assert.equal(h.navigate('https://sub.guard-test.invalid/').redirectUrl,'moz-extension://fixture/web-protection-blocked.html');
  assert.equal(h.navigate('https://not-guard-test.invalid/').redirectUrl,undefined);
  assert.equal(h.navigate('https://guard-test.invalid.safe.invalid/').redirectUrl,undefined);
  assert.equal(h.request('https://guard-test.invalid/','https://safe.invalid/','script').cancel,true);
  assert.equal(h.request('wss://guard-test.invalid/','https://safe.invalid/','websocket').cancel,true);
  h.listeners.native({type:'refresh-threat-list',requestId:101});
  let end=Date.now()+5000;
  while(!h.events.some(v=>v.type==='threat-update-result'&&v.requestId===101)){
    assert.ok(Date.now()<end);await new Promise(r=>setImmediate(r));
  }
  assert.equal(h.events.find(v=>v.requestId===101).ok,false);
  assert.equal(h.navigate('https://guard-test.invalid/').redirectUrl,'moz-extension://fixture/web-protection-blocked.html');
  assert.deepEqual(storage['cyphra-threat-list-v1'],snapshot);
  feeds[source]={text:base+'\nguard-replacement.invalid\n',status:200};
  h.listeners.native({type:'refresh-threat-list',requestId:102});
  end=Date.now()+5000;
  while(!h.events.some(v=>v.type==='threat-update-result'&&v.requestId===102)){
    assert.ok(Date.now()<end);await new Promise(r=>setImmediate(r));
  }
  assert.equal(h.events.find(v=>v.requestId===102).ok,true);
  assert.equal(h.navigate('https://guard-test.invalid/').redirectUrl,undefined);
  assert.equal(h.navigate('https://guard-replacement.invalid/').redirectUrl,'moz-extension://fixture/web-protection-blocked.html');
});
