import test from 'node:test';
import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { createRefreshCache, refreshCacheKey } from '../browser/modules/shields-refresh-cache.sys.mjs';
Object.defineProperty(globalThis, 'crypto', { value: globalThis.crypto || webcrypto, configurable: true });
const PREF = 'cyphra.shields.refreshCacheReceipt';
const file = '/fixture/profile/shields.bin';
const vendor = 'a'.repeat(64);
const urls = ['https://easylist.to/easylist/easylist.txt', 'https://easylist.to/easylist/easyprivacy.txt'];
const config = {loadExtendedSelectors:false,loadCSPFilters:false};
const now = Date.parse('2026-12-17T12:00:00Z');
const updatedAt = '2026-12-16T12:00:00Z';
const raw = new TextEncoder().encode('accepted refresh, fixture one');
const next = new TextEncoder().encode('accepted refresh, fixture two');

function fixture() {
  let deserialized=0, broken=false, locked=false, currentConfig={...config,integrityCheck:true}, count=107523;
  const files=new Map(), values=new Map(), events=[];
  const state={ config:currentConfig, count, serialize:()=>new Uint8Array(64).fill(5) };
  const io={
    async read(path,{maxBytes}) {
      events.push(['read',path,maxBytes]);
      if (!files.has(path)) throw new Error('missing');
      return files.get(path).slice(0,maxBytes);
    },
    async write(path,bytes,{tmpPath}) {
      events.push(['file',path,tmpPath]);
      if (broken) throw new Error('fixture write failure');
      files.set(path,bytes.slice());
    },
  };
  const prefs={
    prefIsLocked:()=>locked,
    getStringPref:(key,fallback)=>values.get(key)??fallback,
    setStringPref:(key,value)=>{events.push(['receipt',key]);values.set(key,value);},
  };
  const make=(key=refreshCacheKey(vendor,urls,config))=>createRefreshCache({
    io,prefs,path:()=>file,policy:key,config,now:()=>now,
    deserialize(bytes){deserialized++;return {
      config:state.config,
      got:bytes,
      getFilters(){return {networkFilters:{length:state.count}};},
    };},
  });
  return {make, files, values, events, state,
    get hits(){return deserialized;}, 
    badWrite(){broken=true;}, lock(){locked=true;},
    commit(cache,data=raw){return cache.write(data,{replacement:state,count,updatedAt});},
  };
}
test('only a validated refresh receipt authorizes the warm read, committed after its atomic binary write',async()=>{
 const f=fixture(),cache=f.make();
 assert.equal(await cache.read(raw),null);assert.equal(f.events.length,0);
 await f.commit(cache);
 assert.deepEqual(f.events,[['file',file,file+'.tmp'],['receipt',PREF]]);
 const got=await cache.read(raw);
 assert.equal(got.count,107523);assert.equal(got.updatedAt,updatedAt);
 assert.deepEqual(got.replacement.got,f.state.serialize());
 assert.equal(f.hits,1);
});
test('vendor, approved URLs, sanitizer config, digest, length and stale raw bytes invalidate without deserializing',async()=>{
 const f=fixture(),cache=f.make();await f.commit(cache);
 for(const bad of [
  refreshCacheKey('b'.repeat(64),urls,config),
  refreshCacheKey(vendor,[...urls].reverse(),config),
  refreshCacheKey(vendor,urls,{...config,loadCSPFilters:true}),
  null,
 ]) assert.equal(await f.make(bad).read(raw),null);
 assert.equal(await cache.read(next),null);
 f.files.set(file,new Uint8Array(65).fill(5));
 assert.equal(await cache.read(raw),null);
 f.files.set(file,new Uint8Array(64).fill(6));
 assert.equal(await cache.read(raw),null);
 assert.equal(f.hits,0);
});
test('future/corrupt/oversized receipt and mismatched deserialized settings fail closed',async()=>{
 const f=fixture(),cache=f.make();await f.commit(cache);
 const save=f.values.get(PREF);
 for(const bad of ['not json',' '.repeat(2049),JSON.stringify({...JSON.parse(save),updatedAt:'2027-12-16T12:00:00Z'}),JSON.stringify({...JSON.parse(save),bytes:32*1024*1024})]){
  f.values.set(PREF,bad);assert.equal(await cache.read(raw),null);
 }
 assert.equal(f.hits,0);f.values.set(PREF,save);
 f.state.config={...config,loadExtendedSelectors:true,integrityCheck:true};
 assert.equal(await cache.read(raw),null);
 f.state.config={...config,integrityCheck:false};
 assert.equal(await cache.read(raw),null);
 f.state.config={...config,integrityCheck:true};f.state.count=100000;
 assert.equal(await cache.read(raw),null);
});
test('replacement keeps old raw invalid and a failed atomic write never commits a new receipt',async()=>{
 const f=fixture(),cache=f.make();await f.commit(cache);
 const before=f.values.get(PREF);f.badWrite();
 await assert.rejects(f.commit(cache,next));
 assert.equal(f.values.get(PREF),before);
 assert.equal(await cache.read(next),null);
 assert.equal((await cache.read(raw)).count,107523);
 const g=fixture(),other=g.make();
 await g.commit(other);g.state.serialize=()=>new Uint8Array(64).fill(9);await g.commit(other,next);
 assert.equal(await other.read(raw),null);
 assert.equal((await other.read(next)).replacement.got[0],9);
});
test('missing opt-in refresh, unverified bundle, and locking cannot write a cache receipt',async()=>{
 const f=fixture();const disabled=f.make(null);
 await f.commit(disabled);assert.equal(f.events.length,0);
 f.lock();await f.commit(f.make());assert.equal(f.events.length,0);
});
