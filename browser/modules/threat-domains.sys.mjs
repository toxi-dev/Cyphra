/* Local malicious-domain matching. Source: CERT Polska Warning List; independent, no endorsement. */
const ThreatDomains = (() => {
const SOURCE='https://hole.cert.pl/domains/v2/domains.txt', LIMIT=16*1024*1024;
function canonicalHost(value) {
  const host=value.toLowerCase().replace(/\.$/,'');
  if(host.length>253||!host.includes('.')||/^[\d.]+$/.test(host)||!host.split('.').every(x=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(x)))return '';
  return host;
}
function domain(value) {
  if(typeof value!=='string'||value.length>253||!value||/[\s:/@?#%\\\[\]]/.test(value))return '';
  try {
    return canonicalHost(new URL('https://'+value.replace(/\.$/,'')+'/').hostname);
  }catch{return '';}
}
function publicSuffixList(text) {
  if(typeof text!=='string'||text.length<10000||text.length>1000000||!text.includes('BEGIN ICANN DOMAINS')||!text.includes('BEGIN PRIVATE DOMAINS'))throw Error('Invalid public suffix data');
  const normal=new Set(),wild=new Set(),except=new Set();
  for(let raw of text.split(/\r?\n/)){
    raw=raw.trim(); if(!raw||raw.startsWith('//'))continue;
    const target=raw.startsWith('!')?except:raw.startsWith('*.')?wild:normal;
    raw=raw.replace(/^!|^\*\./,'');
    // Single-label rules are handled by default wildcard.
    const host=domain(raw)||(/^[a-z0-9-]+$/i.test(raw)?raw.toLowerCase():''); if(host)target.add(host);
  }
  return host=>{
    const labels=host.split('.');
    if(except.has(host))return false;
    return normal.has(host)||wild.has(labels.slice(1).join('.'));
  };
}
function parse(text,isPublicSuffix,min=10000){
  if(typeof text!=='string'||text.length>LIMIT)throw Error('Invalid threat list size');
  const set=new Set();let malformed=0;
  for(const raw of text.split(/\r?\n/)){
    const row=raw.trim();if(!row||row.startsWith('#'))continue;
    const host=domain(row);if(!host||isPublicSuffix(host)){malformed++;continue;}
    set.add(host);if(set.size>400000)throw Error('Threat list is too large');
  }
  if(set.size<min||malformed>Math.max(20,set.size/100))throw Error('Incomplete or malformed threat list');
  return set;
}
function match(set,url){
  try{
    const u=new URL(url);if(!['http:','https:','ws:','wss:'].includes(u.protocol))return '';
    let h=canonicalHost(u.hostname); while(h.includes('.')){if(set.has(h))return h;h=h.slice(h.indexOf('.')+1);}
  }catch{}return '';
}
// Only parse user-entered text locally; never perform a request or store it.
function inspect(set, input){
 if(typeof input!=='string'||input.length>2048)return 'invalid';
 const value=input.trim();if(!value||/\s/.test(value))return 'invalid';
 try {
   const url=new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(value)?value:'https://'+value);
   if(!['http:','https:'].includes(url.protocol)||url.username||url.password||!domain(url.hostname))return 'invalid';
   return match(set,url.href)?'listed':'not-listed';
 }catch{return 'invalid';}
}
async function download(fetcher=fetch){
  const ctrl=new AbortController(),timer=setTimeout(()=>ctrl.abort(),30000);
  try{
    const r=await fetcher(SOURCE,{signal:ctrl.signal,credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer'});
    if(r.status!==200||r.url!==SOURCE||!r.body)throw Error('Threat feed unavailable');
    const reader=r.body.getReader(),dec=new TextDecoder('utf-8',{fatal:true});
    let text='',n=0;
    for(;;){const c=await reader.read();if(c.done)break;n+=c.value.byteLength;if(n>LIMIT){await reader.cancel();throw Error('Threat feed too large');}text+=dec.decode(c.value,{stream:true});}
    return text+dec.decode();
  }finally{clearTimeout(timer);}
}
return Object.freeze({SOURCE,LIMIT,domain,publicSuffixList,parse,match,inspect,download});
})();


export { ThreatDomains };
