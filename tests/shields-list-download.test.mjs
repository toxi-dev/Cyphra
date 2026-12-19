import test from 'node:test';
import assert from 'node:assert/strict';
import {downloadFilterList} from '../browser/modules/shields-list-download.sys.mjs';
const url='https://easylist.to/easylist/easylist.txt';
const alt='https://easylist.to/easylist/easyprivacy.txt';

function fixture(chunks=[], overrides={}) {
 const events=[];
 let alarm, controllerSignal;
 const token={timer:1};
 const cfg={
  urls:[url,alt],limit:1024,timeout:20000,
  setTimeout(fn,ms){events.push(['set',ms]);alarm=fn;return token;},
  clearTimeout(t){assert.equal(t,token);events.push(['clear']);},
  async fetch(request,o) {
   controllerSignal=o.signal;events.push(['fetch',request,o]);
   let i=0;
   return {status:200,url:request,body:{getReader(){return {
    async read(){return i<chunks.length?{value:chunks[i++],done:false}:{done:true};},
    async cancel(){events.push(['cancel']);},
   };}},...overrides};
  },
 };
 return {cfg,events,fire(){alarm();},signal:()=>controllerSignal};
}
test('bounded normal refresh keeps strict fetch policy, UTF-8 and clears privileged timer',async()=>{
 const f=fixture([Uint8Array.of(65,0xe2),Uint8Array.of(0x82,0xac)]);
 assert.equal(await downloadFilterList(url,f.cfg),'A€');
 const [kind,requested,o]=f.events[1];assert.equal(kind,'fetch');assert.equal(requested,url);
 assert.equal(o.credentials,'omit');assert.equal(o.cache,'no-store');assert.equal(o.redirect,'error');assert.equal(o.referrerPolicy,'no-referrer');
 assert.equal(o.signal.aborted,false);
 assert.deepEqual(f.events[0],['set',20000]);
 assert.deepEqual(f.events.at(-1),['clear']);
});
test('unapproved URL never starts timer/fetch; bad status, final URL and body are rejected',async()=>{
 const gone=fixture();await assert.rejects(downloadFilterList('https://invalid.example/',gone.cfg),/Unapproved/);
 assert.deepEqual(gone.events,[]);
 for(const invalid of [{status:304},{url:alt},{body:null}]){
  const f=fixture([],invalid);
  await assert.rejects(downloadFilterList(url,f.cfg),/Filter download failed/);
  assert.deepEqual(f.events.at(-1),['clear']);
 }
});
test('oversize response cancels its reader; invalid UTF-8 and fetch failures still clear timeout',async()=>{
 const max=fixture([new Uint8Array(600),new Uint8Array(600)]);
 await assert.rejects(downloadFilterList(url,max.cfg),/too large/);
 assert.deepEqual(max.events.slice(-2),[['cancel'],['clear']]);
 const invalid=fixture([Uint8Array.of(0xc3,0x29)]);
 await assert.rejects(downloadFilterList(url,invalid.cfg), TypeError);
 assert.deepEqual(invalid.events.at(-1),['clear']);
 const fetchFail=fixture();
 fetchFail.cfg.fetch=async()=>{throw new Error('fixture down');};
 await assert.rejects(downloadFilterList(url,fetchFail.cfg),/fixture down/);
 assert.deepEqual(fetchFail.events.at(-1),['clear']);
});
test('deadline remains active past headers, aborts the stalled body and is always cleared',async()=>{
 const f=fixture();
 let consuming;
 const bodyEntered=new Promise(resolve=>{consuming=resolve;});
 let signal;
 f.cfg.fetch=async (request,o)=>{
  signal=o.signal;
  return {status:200,url:request,body:{getReader(){return {
   read(){return new Promise((resolve,reject)=>{signal.addEventListener('abort',()=>reject(signal.reason),{once:true});consuming();});},
  };}}};
 };
 const download=downloadFilterList(url,f.cfg);
 const bounded=assert.rejects(download,{name:'AbortError'});
 await bodyEntered;
 assert.equal(signal.aborted,false);
 f.fire();await bounded;
 assert.equal(signal.aborted,true);
 assert.deepEqual(f.events,[['set',20000],['clear']]);
});
