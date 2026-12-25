/* Device-local web protection. No URL telemetry. */
import { ThreatDomains } from './threat-domains.sys.mjs';
import { downloadFilterList } from './shields-list-download.sys.mjs';
let active = new Set(), isSuffix, updatedAt='', ready=false, refresh, request=false;
const cache=()=>PathUtils.join(PathUtils.profileDir,'cyphra-web-threats-v1.json');
function input(file){
 const {classes:Cc,interfaces:Ci}=Components;
 const stream=Cc['@mozilla.org/network/file-input-stream;1'].createInstance(Ci.nsIFileInputStream);
 stream.init(file,0x01,0,0);return stream;
}
function read(file,max){
 if(file.fileSize>max)throw Error('Threat list is too large');
 const {classes:Cc,interfaces:Ci}=Components;
 const stream=input(file),reader=Cc['@mozilla.org/intl/converter-input-stream;1'].createInstance(Ci.nsIConverterInputStream);
 let result='';
 try{reader.init(stream,'UTF-8',0,0);const chunk={};while(reader.readString(65536,chunk))result+=chunk.value;return result;}finally{reader.close();}
}
function sha256(file){
 const {classes:Cc,interfaces:Ci}=Components,stream=input(file);
 try{const hash=Cc['@mozilla.org/security/hash;1'].createInstance(Ci.nsICryptoHash);hash.init(Ci.nsICryptoHash.SHA256);hash.updateFromStream(stream,0xffffffff);return Array.from(hash.finish(false),b=>b.charCodeAt(0).toString(16).padStart(2,'0')).join('');}finally{stream.close();}
}
export const WebProtection=Object.freeze({
 start(root){
   const f=(...parts)=>{let file=root.clone();for(const part of parts)file.append(part);return file;};
   const dir=(name)=>f('browser','filters',name);
   const meta=JSON.parse(read(dir('threat-manifest.json'),16384));
   function checked(name){
     const file=dir(name),entry=meta.files[name];
     if(!entry||file.fileSize!==entry.bytes||file.fileSize>ThreatDomains.LIMIT||sha256(file)!==entry.sha256)throw Error('Threat list integrity check failed');
     return read(file,ThreatDomains.LIMIT);
   }
   isSuffix=ThreatDomains.publicSuffixList(checked('threat-public-suffix.dat'));
   if(!Number.isFinite(Date.parse(meta.updatedAt)))throw Error('Invalid bundled threat date');
   active=ThreatDomains.parse(checked('threat-domains.txt'),isSuffix);updatedAt=meta.updatedAt;
   try{
      const path=cache(),file=Components.classes['@mozilla.org/file/local;1'].createInstance(Components.interfaces.nsIFile);file.initWithPath(path);
      if(file.exists()&&file.fileSize<=ThreatDomains.LIMIT+1048576){
         const saved=JSON.parse(read(file,ThreatDomains.LIMIT+1048576));
         if(Date.parse(saved.updatedAt)>=Date.parse(updatedAt)&&Date.parse(saved.updatedAt)<=Date.now()+60000){
           const verified=ThreatDomains.parse(saved.list,isSuffix);active=verified;updatedAt=saved.updatedAt;
         }
      }
   }catch{}
   ready=true;
 },
 get info(){return {ready,count:active.size,updatedAt};},
 match(url){return ThreatDomains.match(active,url);},
 inspect(input){return ready?ThreatDomains.inspect(active,input):"unavailable";},
 isActiveFeedRequest(url,method){return request&&method==='GET'&&url===ThreatDomains.SOURCE;},
 async update({isPrivate=false}={}){
   if(isPrivate)throw Error('Update threat lists from a normal window.');
   if(!ready)throw Error('Web protection is still starting.');
   if(refresh)return refresh;
   refresh=(async()=>{
     const {setTimeout,clearTimeout}=ChromeUtils.importESModule('resource://gre/modules/Timer.sys.mjs');
     request=true;
     try{
       const list=await downloadFilterList(ThreatDomains.SOURCE,{urls:[ThreatDomains.SOURCE],limit:ThreatDomains.LIMIT,timeout:30000,fetch,setTimeout,clearTimeout});
       const replacement=ThreatDomains.parse(list,isSuffix), date=new Date().toISOString();
       const path=cache();await IOUtils.write(path,new TextEncoder().encode(JSON.stringify({list,updatedAt:date})),{tmpPath:path+'.tmp'});
       active=replacement;updatedAt=date;return this.info;
     }finally{request=false;}
   })();
   try{return await refresh;}catch{throw Error('Threat list update failed. Your previous list is still active.');}finally{refresh=undefined;}
 }
});
