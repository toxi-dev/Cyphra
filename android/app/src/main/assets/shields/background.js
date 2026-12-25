/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
'use strict';

const TELEMETRY_HOSTS = Object.freeze([
  'google-analytics.com', 'app-measurement.com', 'analytics.google.com',
  'googletagmanager.com', 'stats.g.doubleclick.net', 'telemetry.mozilla.org',
  'telemetry.firefox.com', 'incoming.telemetry.mozilla.org', 'crash-stats.mozilla.org',
  'chromereporting-pa.googleapis.com', 'firebaselogging-pa.googleapis.com',
  'firebaseanalytics.googleapis.com', 'crashlytics.com', 'api.segment.io',
  'api.segment.com', 'cdn.segment.com', 'api.mixpanel.com', 'api-js.mixpanel.com',
  'api.amplitude.com', 'api2.amplitude.com', 'api.eu.amplitude.com',
  'analytics.amplitude.com', 'browser-intake-datadoghq.com',
  'browser-intake-datadoghq.eu', 'events.launchdarkly.com',
  'browser.events.data.microsoft.com', 'mobile.events.data.microsoft.com',
  'vortex.data.microsoft.com', 'dc.services.visualstudio.com',
  'crash.chromium.org', 'crash2.prod.chromium.org', 'csi.gstatic.com',
]);
const STRICT_TYPES = new Set(['script', 'sub_frame', 'object', 'ping', 'beacon', 'websocket', 'csp_report']);
const tabs = new Map();
const previousTabs = new Map();
let engine = null;
let threats=new Set(), threatPSL, threatUpdatedAt='';
let threatRefreshing=false;
const THREAT_CACHE='cyphra-threat-list-v1';
async function startThreats(){
  const m=await (await fetch(browser.runtime.getURL('filters/threat-manifest.json'))).json();
  const dec=new TextDecoder('utf-8',{fatal:true});
  const get=async name=>dec.decode(await checkedFile('filters/'+name,m.files[name].bytes,m.files[name].sha256));
  threatPSL=ThreatDomains.publicSuffixList(await get('threat-public-suffix.dat'));
  threats=ThreatDomains.parse(await get('threat-domains.txt'),threatPSL); threatUpdatedAt=m.updatedAt;
  try {
    const saved=(await browser.storage.local.get(THREAT_CACHE))[THREAT_CACHE];
    if(saved&&Date.parse(saved.updatedAt)>=Date.parse(threatUpdatedAt)&&Date.parse(saved.updatedAt)<=Date.now()+60000){
      const verified=ThreatDomains.parse(saved.list,threatPSL);threats=verified;threatUpdatedAt=saved.updatedAt;
    }
  }catch{}
}
async function refreshThreats(){
  const list=await ThreatDomains.download(), replacement=ThreatDomains.parse(list,threatPSL), date=new Date().toISOString();
  await browser.storage.local.set({[THREAT_CACHE]:{list,updatedAt:date}});
  threats=replacement; threatUpdatedAt=date;
}

let ready = false;
let work = false;
let disabledHosts = new Set();
let rules = 0;
let updatedAt = '';
let nativePort = null;
let configurationReceived = false;
let resolveConfiguration;
const configuration = new Promise(resolve => { resolveConfiguration = resolve; });

function hostOf(value) {
  try { return new URL(value).hostname.toLowerCase().replace(/\.$/, ''); }
  catch { return ''; }
}

// Match percent-escaped unreserved path characters as well. This second
// lookup never changes the channel, authority, query, or reserved separators.
function matchesLists(engine, Request, raw, request) {
  const result = engine.match(request);
  if (result.match || result.exception || raw.type === 'main_frame' || !raw.url.includes('%')) return result.match;
  const path = /^https?:\/\/[^/?#]*(\/[^?#]*)/i.exec(raw.url)?.[1];
  if (!path?.includes('%')) return false;
  const decoded = path.replace(/%([a-f0-9]{2})/gi, (escape, hex) => {
    const char = String.fromCharCode(parseInt(hex, 16));
    return /[a-z0-9._~-]/i.test(char) ? char : escape;
  });
  if (decoded === path) return false;
  const url = raw.url.replace(path, () => decoded);
  if (!engine.match(Request.fromRawDetails({ ...raw, url })).match) return false;
  // match() only looks up network exceptions when it finds a blocking
  // rule. Preserve exceptions specific to the original escaped spelling.
  for (const rule of engine.matchAll(request)) {
    if (rule.isException() && !rule.isGenericHide() && !rule.isSpecificHide()) return false;
  }
  return true;
}

function isTelemetryURL(value) {
  let url;
  try { url = new URL(value); } catch { return false; }
  const host = url.hostname.toLowerCase().replace(/\.$/, '');
  if (TELEMETRY_HOSTS.some(blocked => host === blocked || host.endsWith(`.${blocked}`))) return true;
  if (/(?:^|\.)ingest(?:\.us|\.de)?\.sentry\.io$/.test(host)) return true;
  if ((host === 'sentry.io' || host.endsWith('.sentry.io')) && /^\/api\/\d+\/(?:store|envelope|minidump|security|unreal)\/?$/i.test(url.pathname)) return true;
  if (/^\/api\/\d+\/(?:store|envelope)\/?$/i.test(url.pathname) && url.searchParams.has('sentry_key')) return true;
  if (/^clients\d*\.google\.com$/.test(host) && /^\/(?:cr\/report|chrome\/metrics|metrics|uma\/v\d+|domainreliability\/upload)(?:\/|$)/i.test(url.pathname)) return true;
  if (host === 'clientservices.googleapis.com' && /^\/uma\/v\d+(?:\/|$)/i.test(url.pathname)) return true;
  if (host === 'beacons.gvt2.com' && /^\/domainreliability\/upload(?:\/|$)/i.test(url.pathname)) return true;
  if ((host === 'www.google.com' || host === 'google.com') && /^\/(?:g\/collect|j\/collect|collect|gen_204|client_204|ccm\/collect|pagead)(?:\/|$)/i.test(url.pathname)) return true;
  if (host === 'play.googleapis.com' && /^\/log(?:\/|$)/i.test(url.pathname)) return true;
  return (host === 'graph.facebook.com' || host === 'www.facebook.com') && /^\/(?:tr|logging_client_events)\/?$/i.test(url.pathname);
}

function fresh(url, navigationId = '') {
  return {url, navigationId, documentId: null, blocked: 0, filters: 0, telemetry: 0, strict: 0, hosts: new Set(), timer: null};
}

function snapshot(tabId) {
  return pageSnapshot(tabs.get(tabId));
}

function pageSnapshot(page) {
  return {
    ready, rules, updatedAt, host: hostOf(page?.url), documentId: page?.documentId || '',
    blocked: page?.blocked || 0, filters: page?.filters || 0,
    telemetry: page?.telemetry || 0, strict: page?.strict || 0,
    hosts: page ? [...page.hosts] : [],
  };
}

function sameResource(first, second) {
  return typeof first === 'string' && typeof second === 'string' && first.split('#', 1)[0] === second.split('#', 1)[0];
}

function notify(tabId) {
  const page = tabs.get(tabId);
  if (!page || page.timer !== null) return;
  page.timer = setTimeout(() => {
    page.timer = null;
    if (tabs.get(tabId) !== page) return;
    const message = {type: 'stats', tabId, snapshot: snapshot(tabId)};
    try { nativePort?.postMessage(message); } catch { /* The native side fails closed on disconnect. */ }
    browser.tabs.sendMessage(tabId, message).catch(() => {});
  }, 80);
}

function record(details, category) {
  if (details.tabId < 0) return;
  let page = tabs.get(details.tabId);
  const prior = previousTabs.get(details.tabId);
  const source = details.frameAncestors?.find(frame => frame.frameId === 0)?.url || details.documentUrl;
  if(details.type !== 'main_frame' && prior && sameResource(prior.url, source)) page = prior;
  if (!page) {
    page = fresh(source || details.originUrl || '');
    tabs.set(details.tabId, page);
  }
  // Saturation prevents a malicious page from overflowing native integer counts.
  if (page.blocked < 1000000) { page.blocked++; page[category]++; }
  const host = hostOf(details.url);
  if (host && page.hosts.size < 32) page.hosts.add(host);
  notify(details.tabId);
}

// History restoration can replace a page without making a main-frame HTTP
// request. Its protection context and counters still belong to that new visit.
browser.webNavigation.onBeforeNavigate.addListener(details => {
  if (details.frameId !== 0 || details.tabId < 0) return;
  const old = tabs.get(details.tabId);
  if(old && !previousTabs.has(details.tabId)) previousTabs.set(details.tabId, old);
  if (old?.timer !== null) clearTimeout(old?.timer);
  if (old) old.timer = null;
  tabs.set(details.tabId, fresh(details.url));
});

browser.webRequest.onBeforeRequest.addListener(details => {
  if (details.type === 'main_frame' && details.tabId >= 0) {
    const old = tabs.get(details.tabId);
    // Redirects retain the request ID and the requests already cancelled for it.
    if (!old || old.navigationId !== details.requestId) {
      if(old?.documentId && !previousTabs.has(details.tabId)) previousTabs.set(details.tabId, old);
      if (old?.timer !== null) clearTimeout(old?.timer);
      if (old) old.timer = null;
      tabs.set(details.tabId, fresh(details.url, details.requestId));
    } else old.url = details.url;
  }
  // These denials precede exceptions. A website exception cannot enable reporting.
  if (isTelemetryURL(details.url)) { record(details, 'telemetry'); return {cancel: true}; }
  if (!ready) return {cancel: true};
  if (ThreatDomains.match(threats,details.url)) {
    // All frames, redirects, WebSockets and background requests are checked.
    return details.type === 'main_frame'
      ? {redirectUrl:browser.runtime.getURL('web-protection-blocked.html')} : {cancel:true};
  }
  // Subresources carry their actual document/ancestor origin even while a
  // navigation ends as an attachment and leaves the old document alive.
  const ancestor = details.frameAncestors?.find(frame => frame.frameId === 0)?.url;
  const actualDocument = details.frameId === 0 ? details.documentUrl : ancestor;
  const top = details.type === 'main_frame' ? details.url
    : actualDocument || tabs.get(details.tabId)?.url;
  const topURL = /^https?:\/\//i.test(top || '') ? top
    : /^https?:\/\//i.test(details.documentUrl || '') ? details.documentUrl
    : details.originUrl || '';
  // An unattributed resource must not inherit a bypass from its destination.
  // Only an explicit exception for the browsing site can disable the lists.
  if (topURL && disabledHosts.has(hostOf(topURL))) return {};
  const raw = {
    url: details.url, sourceUrl: topURL, type: details.type,
    requestId: String(details.requestId), tabId: details.tabId,
  };
  const request = CyphraAdblock.Request.fromRawDetails(raw);
  if (matchesLists(engine, CyphraAdblock.Request, raw, request)) { record(details, 'filters'); return {cancel: true}; }
  if (work && STRICT_TYPES.has(details.type) && request.isThirdParty) {
    record(details, 'strict'); return {cancel: true};
  }
  return {};
}, {urls: ['http://*/*', 'https://*/*', 'ws://*/*', 'wss://*/*']}, ['blocking']);

browser.tabs.onRemoved.addListener(tabId => {
  const page = tabs.get(tabId);
  if (page?.timer !== null) clearTimeout(page?.timer);
  tabs.delete(tabId);
  previousTabs.delete(tabId);
});

// These events change the live document's URL without replacing its JavaScript
// world. Verify that world before updating either an active or retained page.
function updateDocumentURL(details) {
  if(details.frameId !== 0 || details.tabId < 0) return;
  const current = tabs.get(details.tabId), prior = previousTabs.get(details.tabId);
  browser.tabs.sendMessage(details.tabId, {type:'document-context'}, {frameId:0}).then(document => {
    if(document?.url !== details.url || tabs.get(details.tabId) !== current || previousTabs.get(details.tabId) !== prior) return;
    const page = prior?.documentId === document.documentId ? prior
      : current?.documentId === document.documentId ? current : null;
    if(page) page.url = document.url;
  }).catch(() => {});
}
browser.webNavigation.onHistoryStateUpdated.addListener(updateDocumentURL);
browser.webNavigation.onReferenceFragmentUpdated.addListener(updateDocumentURL);

function safeTokens(tokens) {
  return Array.isArray(tokens) ? [...new Set(tokens.slice(0, 2048).filter(token =>
    typeof token === 'string' && token.length && token.length <= 128 && !/[\s\u0000-\u001f\u007f]/.test(token)))] : [];
}

browser.runtime.onMessage.addListener((message, sender) => {
  if (sender.id !== browser.runtime.id || !sender.tab || sender.frameId !== 0) return undefined;
  const tabId = sender.tab.id;
  if (message?.type === 'snapshot' && typeof message.documentId === 'string' && /^[a-f0-9]{32}$/i.test(message.documentId)) {
    const current = tabs.get(tabId), prior = previousTabs.get(tabId);
    // An old live document can report while an attachment is pending. Its
    // isolated-world identity cannot be supplied by the website itself.
    if(prior?.documentId === message.documentId && !sameResource(sender.url,current?.url)) {
      prior.url = sender.url;
      return Promise.resolve({tabId, snapshot:pageSnapshot(prior)});
    }
    if(current) { current.url=sender.url;current.documentId=message.documentId; }
    previousTabs.delete(tabId);
    return Promise.resolve({tabId, snapshot: snapshot(tabId)});
  }
  if (message?.type === 'cosmetics' && ready && !disabledHosts.has(hostOf(sender.url))) {
    // No arbitrary URLs or instructions from web pages are accepted.
    const parsed = new URL(sender.url);
    const request = CyphraAdblock.Request.fromRawDetails({url: sender.url, sourceUrl: sender.url, type: 'main_frame'});
    const {styles} = engine.getCosmeticsFilters({
      url: sender.url, hostname: parsed.hostname, domain: request.domain,
      getBaseRules: true, getInjectionRules: false, getExtendedRules: false,
      classes: safeTokens(message.classes), ids: safeTokens(message.ids),
      getRulesFromDOM: true, getRulesFromHostname: true,
      hidingStyle: 'display: none !important;',
    });
    return Promise.resolve({styles: typeof styles === 'string' && styles.length <= 262144 && !/@(?:import|namespace)|url\s*\(|\/\*/i.test(styles) ? styles : ''});
  }
  return undefined;
});

async function checkedFile(path, bytes, expectedHash) {
  const response = await fetch(browser.runtime.getURL(path));
  if (!response.ok) throw new Error('Bundled protection file is unavailable.');
  const data = await response.arrayBuffer();
  if (data.byteLength !== bytes) throw new Error('Bundled protection size check failed.');
  const digest = await crypto.subtle.digest('SHA-256', data);
  const hash = [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
  if (hash !== expectedHash) throw new Error('Bundled protection integrity check failed.');
  return new Uint8Array(data);
}

/* This Source Code Form is subject to the Mozilla Public License 2.0. */
'use strict';
const FILTER_URLS = Object.freeze([
  'https://easylist.to/easylist/easylist.txt',
  'https://easylist.to/easylist/easyprivacy.txt',
]);
const FILTER_CACHE = 'cyphra-filter-snapshot-v1';
const FILTER_LIMIT = 6 * 1024 * 1024;
const ENGINE_RULE_FLOOR = 50000;
const filterPolicy = Object.freeze({
  enableHtmlFiltering: false, loadCSPFilters: false, loadCosmeticFilters: true,
  loadExtendedSelectors: false, enableMutationObserver: false,
  enablePushInjectionsOnNavigationEvents: false,
});
const FORBIDDEN = /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/;
function safeListText(text) {
  if (typeof text !== 'string' || text.length < 200000 || text.length > FILTER_LIMIT ||
      !/^\[Adblock Plus(?: [\d.]+)?\]\r?\n/i.test(text) || FORBIDDEN.test(text)) throw new Error('Bad filter list');
  const accepted = [];
  let network = 0;
  for (const raw of text.split(/\r?\n/)) {
    if (raw.length > 1024) continue;
    const line = raw.trim();
    if (!line || line.startsWith('!') || line.startsWith('[')) continue;
    if (line.includes('#')) {
      const match = /^(.*?)#(@?)#([^#].*)$/.exec(line);
      if (!match || !/^[a-z0-9._,~*-]*$/i.test(match[1]) || /[{}\\]|@(?:import|namespace)|url\s*\(|\/\*|^\s*[+^]/i.test(match[3])) continue;
      const parsed = CyphraAdblock.CosmeticFilter.parse(line);
      if (!parsed || parsed.isScriptInject() || parsed.isExtended() || parsed.isHtmlFiltering() || parsed.hasCustomStyle()) continue;
    } else {
      if (/^(?:@@)?\/.*\/(?:\$|$)/.test(line) || /\$(?:[^,]*,)*(?:redirect(?:-rule)?|rewrite|replace|header|csp|removeparam|urltransform)(?:[=,]|$)/i.test(line)) continue;
      network++;
    }
    accepted.push(line);
  }
  if (network < 10000) throw new Error('Filter list looks incomplete');
  return accepted.join('\n');
}
function compileFilterLists(lists) {
  if (!Array.isArray(lists) || lists.length !== FILTER_URLS.length) throw new Error('Missing filter list');
  const replacement = CyphraAdblock.FiltersEngine.parse(lists.map(safeListText).join('\n'), filterPolicy);
  const count = replacement.getFilters().networkFilters.length;
  if (count < ENGINE_RULE_FLOOR || count > 300000) throw new Error('Unexpected rules count');
  return {replacement, count};
}
async function fetchFilterList(url) {
  if (!FILTER_URLS.includes(url)) throw new Error('Unapproved list URL');
  const controller = new AbortController();
  const clock = setTimeout(() => controller.abort(), 20000);
  try {
    const response = await fetch(url, { signal: controller.signal, credentials: 'omit',
      cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer' });
    if (response.status !== 200 || response.url !== url || !response.body) throw new Error('Filter download failed');
    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8', { fatal: true });
    let text = '', size = 0;
    for (;;) {
      const chunk = await reader.read();
      if (chunk.done) break;
      size += chunk.value.byteLength;
      if (size > FILTER_LIMIT) { await reader.cancel(); throw new Error('Filter download too large'); }
      text += decoder.decode(chunk.value, {stream:true});
    }
    return text + decoder.decode();
  } finally { clearTimeout(clock); }
}
async function applySavedFilterLists() {
  try {
    const saved = (await browser.storage.local.get(FILTER_CACHE))[FILTER_CACHE];
    if (!saved || typeof saved.updatedAt !== 'string' ||
      !Number.isFinite(Date.parse(saved.updatedAt)) ||
      Date.parse(saved.updatedAt) > Date.now() + 60000) return;
    const {replacement, count} = compileFilterLists(saved.lists);
    engine = replacement; rules = count; updatedAt = saved.updatedAt;
  } catch { /* Bundled lists remain active. */ }
}
let filterRefresh = null;
function refreshFilterLists(requestId) {
  if (!Number.isSafeInteger(requestId) || requestId < 1) return;
  if (!ready || filterRefresh) { nativePort.postMessage({type:'filter-update-result',requestId,ok:false}); return; }
  const destination = nativePort;
  filterRefresh = (async () => {
    try {
      const lists = [];
      for (const src of FILTER_URLS) lists.push(await fetchFilterList(src));
      const {replacement, count} = compileFilterLists(lists);
      const refreshedAt = new Date().toISOString();
      await browser.storage.local.set({[FILTER_CACHE]:{lists,updatedAt:refreshedAt}});
      engine = replacement; rules = count; updatedAt = refreshedAt;
      if (nativePort === destination) destination.postMessage({type:'filter-update-result',requestId,ok:true,rules,updatedAt});
      for (const tabId of tabs.keys()) notify(tabId);
    } catch {
      if (nativePort === destination) {
        try {destination.postMessage({type:'filter-update-result',requestId,ok:false});} catch {}
      }
    } finally { filterRefresh = null; }
  })();
}


async function start() {
  nativePort = browser.runtime.connectNative('cyphra');
  nativePort.onDisconnect.addListener(() => { ready = false; });
  nativePort.onMessage.addListener(message => {
    if(message?.type==='inspect-threat'){
      if(!Number.isSafeInteger(message.requestId)||message.requestId<1)return;
      nativePort.postMessage({type:'inspect-threat-result',requestId:message.requestId,result:ready?ThreatDomains.inspect(threats,message.input):'unavailable'});return;
    }
    if (message?.type === 'refresh-threat-list') {
      if(!Number.isSafeInteger(message.requestId)||message.requestId<1)return;
      const requestId=message.requestId,destination=nativePort;
      if(!ready||threatRefreshing){destination.postMessage({type:'threat-update-result',requestId,ok:false});return;}
      threatRefreshing=true;
      refreshThreats().then(()=>{
        if(nativePort===destination)destination.postMessage({type:'threat-update-result',requestId,ok:true,threatCount:threats.size,threatUpdatedAt});
      }).catch(()=>{if(nativePort===destination)destination.postMessage({type:'threat-update-result',requestId,ok:false});}).finally(()=>{threatRefreshing=false;});return;
    }
    if (message?.type === 'refresh-filter-lists') { refreshFilterLists(message.requestId); return; }
    if(message?.type === 'restore-document' && Number.isInteger(message.tabId) && /^https?:\/\//i.test(message.url || '')) {
      const previous = previousTabs.get(message.tabId);
      const pending = tabs.get(message.tabId);
      browser.tabs.sendMessage(message.tabId, {type:'document-context'}, {frameId:0}).then(document => {
        // A reply to an older download must never overwrite a newer navigation.
        if(tabs.get(message.tabId) !== pending || previousTabs.get(message.tabId) !== previous) return;
        if(!previous && pending?.documentId === document?.documentId && pending.url === message.url && document.url === message.url) {notify(message.tabId);return;}
        if(document?.url !== message.url || !previous || !previous.documentId || previous.documentId !== document.documentId) throw new Error('Document context mismatch');
        if(pending?.timer !== null) clearTimeout(pending?.timer);
        previous.timer = null;previous.url = document.url;
        tabs.set(message.tabId, previous);previousTabs.delete(message.tabId);notify(message.tabId);
      }).catch(() => nativePort.postMessage({type:'failure'}));
      return;
    }
    if (message?.type !== 'configuration' || typeof message.work !== 'boolean' || !Array.isArray(message.disabledHosts)) return;
    work = message.work;
    disabledHosts = new Set(message.disabledHosts.filter(host =>
      typeof host === 'string' && host.length <= 253 && /^[a-z0-9.:\[\]-]+$/.test(host)).slice(0, 2048));
    if (!configurationReceived) { configurationReceived = true; resolveConfiguration(); }
    for (const tabId of tabs.keys()) notify(tabId);
  });
  const manifest = await (await fetch(browser.runtime.getURL('filters/manifest.json'))).json();
  if (manifest.engine.sha256 !== 'fa1f37827ca284508b6ee3c307b8f40ef62e98dd9d5f5633ce229b38f079318c'
      || manifest.engine.bundleSHA256 !== 'e71f84a9655134165ba81117e09fba19a9b04ed8f42cf84635d841f13ec03008'
      || manifest.engine.rules !== 107582) throw new Error('Bundled protection manifest is invalid.');
  await checkedFile('vendor/adblock.js', 253166, manifest.engine.bundleSHA256);
  const binary = await checkedFile('filters/engine.bin', manifest.engine.bytes, manifest.engine.sha256);
  engine = CyphraAdblock.FiltersEngine.deserialize(binary);
  if (!engine.config.integrityCheck || Object.entries(manifest.engine.config).some(([key, value]) => engine.config[key] !== value)) throw new Error('Bundled protection policy is invalid.');
  rules = engine.getFilters().networkFilters.length;
  if (rules !== manifest.engine.rules) throw new Error('Bundled protection rule count is invalid.');
  updatedAt = manifest.updatedAt;
  // Only previously validated list data is restored; never fetch on startup.
  await applySavedFilterLists();
  await startThreats();
  await configuration;
  ready = true;
  nativePort.postMessage({type: 'ready', bundledRules: manifest.engine.rules, rules, updatedAt, warningURL:browser.runtime.getURL('web-protection-blocked.html'), threatCount:threats.size, threatUpdatedAt});
}

start().catch(() => {
  ready = false;
  try { nativePort?.postMessage({type: 'failure', message: 'Cyphra Shields could not verify its bundled protection.'}); } catch {}
});
