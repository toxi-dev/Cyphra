/* MPL-2.0. User-initiated URL cleaning only; never used to rewrite navigation. */
const names = new Set(['utm_source','utm_medium','utm_campaign','utm_term','utm_content','utm_id','utm_source_platform','utm_creative_format','utm_marketing_tactic','gclid','dclid','gbraid','wbraid','fbclid','msclkid','ttclid','twclid','li_fat_id','mc_cid','mc_eid','igshid','yclid','srsltid','_hsenc','_hsmi']);
const guarded = /^(?:sig(?:nature)?|token|access[_-]?token|id[_-]?token|auth(?:orization)?|key|api[_-]?key|secret|password|expires?|policy|hash|hmac|nonce|code|session(?:id)?|state|oauth.*|x-amz-.*|x-goog-.*|samlrequest|samlresponse|relaystate|credential|signed(?:url)?|security-token)$/i;
const valid = /^[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+$/;
const percent = /%(?![0-9a-f]{2})/i;
const invalid = () => ({status:'unsupported', url:null, removed:0});
export function cleanLink(raw) {
  if(typeof raw !== 'string'||raw.length>16384||!valid.test(raw)||percent.test(raw)||!/^https?:\/\/[^/?#]+/i.test(raw))return invalid();
  try {
    const u=new URL(raw);
    if(u.username||u.password||raw.match(/^https?:\/\/([^/?#]+)/i)[1].includes('@'))return invalid();
    if(!u.hostname||!['https:','http:'].includes(u.protocol))return invalid();
  } catch{return invalid();}
  const hash=raw.indexOf('#'), end=hash<0?raw.length:hash, q=raw.indexOf('?');
  const same=()=>({status:'unchanged',url:raw,removed:0});
  if(q<0||q>=end)return same();
  const parts=raw.slice(q+1,end).split('&');
  // Semicolons sometimes delimit query pairs. Don't guess their semantics.
  if(parts.some(p=>p.includes(';')))return invalid();
  const keys=[];
  for(const p of parts){
    const key=p.split('=',1)[0].replace(/%([0-9a-f]{2})/ig,(_,hex)=>String.fromCharCode(parseInt(hex,16))).toLowerCase();
    if(guarded.test(key))return {status:'sensitive',url:null,removed:0};
    keys.push(key);
  }
  const kept=parts.filter((p,i)=>!names.has(keys[i]));
  const removed=parts.length-kept.length;
  if(!removed)return same();
  return {status:'cleaned',url:raw.slice(0,q)+(kept.length?'?'+kept.join('&'):'')+raw.slice(end),removed};
}
