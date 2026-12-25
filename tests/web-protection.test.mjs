import {ThreatDomains as T} from '../browser/modules/threat-domains.sys.mjs';
import fs from 'node:fs'; import assert from 'node:assert/strict'; import test from 'node:test';
const p=T.publicSuffixList(fs.readFileSync(new URL('../browser/filters/threat-public-suffix.dat',import.meta.url),'utf8'));
test('real bundled warning feed validates',()=>{const live=T.parse(fs.readFileSync(new URL('../browser/filters/threat-domains.txt',import.meta.url),'utf8'),p);assert(live.size>100000)});
test('domain and subdomains, exact label boundaries, URL authority, websocket',()=>{
const fake=T.parse('evil.example.invalid\nphish.example.org\nco.uk\nfoo.ck\nwww.ck',p,2);
assert.equal(T.match(fake,'https://evil.example.invalid/'), 'evil.example.invalid');
assert.equal(T.match(fake,'https://sub.evil.example.invalid./'), 'evil.example.invalid');
assert.equal(T.match(fake,'https://not-evil.example.invalid/'),'');
assert.equal(T.match(fake,'https://evil.example.invalid@safe.example/'),'');
assert.equal(T.match(fake,'https://evil.example.invalid.safe.example/'),'');
assert.equal(T.match(fake,'wss://evil.example.invalid/'),'evil.example.invalid');
assert(!fake.has('co.uk'));assert(!fake.has('foo.ck'));assert(fake.has('www.ck'));
assert.throws(()=>T.parse('<html>bad</html>',p));
});
test('IDN and malformed authority',()=>{const s=T.parse('bücher.example\nphish.example',p,2);assert.equal(T.match(s,'https://xn--bcher-kva.example/'),'xn--bcher-kva.example');assert.equal(T.domain('phish.example/a'),'');assert.equal(T.domain('phish.example:443'),'');assert.equal(T.match(s,'https://phish.example@safe.example/'),'')});

test('local inspection refuses ambiguous input and never claims safe',()=>{const set=new Set(['bad.example']); assert.equal(T.inspect(set,'bad.example'),'listed');assert.equal(T.inspect(set,'https://sub.bad.example/path'),'listed');assert.equal(T.inspect(set,'bad.example.safe.example'),'not-listed');assert.equal(T.inspect(set,'https://bad.example@safe.example'),'invalid');assert.equal(T.inspect(set,'file:///etc/passwd'),'invalid');assert.equal(T.inspect(set,'bad example'),'invalid');});

test('double trailing dots remain invalid',()=>{assert.equal(T.domain('bad.example..'),'');assert.equal(T.match(new Set(['bad.example']),'https://bad.example..'),'');});
