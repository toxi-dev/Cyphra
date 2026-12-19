"""Offline checks for wiring, parser constraints and package policy. No device I/O."""
import json
import re
import unittest
from pathlib import Path
from xml.etree import ElementTree

APP = Path(__file__).resolve().parents[1] / 'android/app'
SRC = APP / 'src/main/java/org/cyphra/browser'
UI = (SRC / 'MainActivity.java').read_text()
PARSER = (SRC / 'LocalImport.java').read_text()
STORE = (SRC / 'BrowserStore.java').read_text()


class ImportSource(unittest.TestCase):
    def test_user_route(self):
        for origin in ('welcome', 'body'):
            self.assertRegex(UI, rf'row\({origin},getString\(R.string.import_title\).*chooseImport')
        flow = UI[UI.index('private void chooseImport'):UI.index('private void showSettings')]
        for fragment in ('ACTION_OPEN_DOCUMENT', 'CATEGORY_OPENABLE', 'EXTRA_LOCAL_ONLY,true',
                         'application/json', 'isDocumentUri', '!"content".equals', 'reader.start()',
                         'setPositiveButton(R.string.import_confirm', 'store.preview(LocalImport.parse(input))',
                         'handler.postDelayed(timeout,15000)', 'if(!canImport())return;'):
            self.assertIn(fragment, flow)
        self.assertIn('if(request==PICK_IMPORT){importResult(result,data);return;}', UI)
        self.assertLess(flow.index('setPositiveButton(R.string.import_confirm'), flow.index('preview.confirm()'))
        self.assertEqual(UI.count('preview.confirm()'), 1)
        self.assertNotRegex(flow + PARSER, r'Log\.|getMessage\(|printStackTrace|takePersistable|openConnection|InetAddress|navigate\(')
        self.assertNotRegex((APP/'src/main/AndroidManifest.xml').read_text(), r'(READ|WRITE|MANAGE)_EXTERNAL_STORAGE')
        names = {node.attrib['name'] for node in ElementTree.parse(APP/'src/main/res/values/local_import.xml').getroot()}
        self.assertEqual(names, set(re.findall(r'R.string.(import_\w+|preview_updates)', UI)))

    def test_limits_and_import_scope(self):
        for token in ('128 * 1024','MAX_LINKS = 250','MAX_BYTES + 1','setLenient(false)',
                      'JsonToken.END_DOCUMENT','BrowserStore.isWebURL(url)','putIfAbsent',
                      'settings.put(k,v)!=null','JsonToken.NUMBER','!version || settings.isEmpty()'):
            self.assertIn(token,PARSER)
        rules = dict(re.findall(r'case "([^"]+)": return value.matches\("([^"]+)"\)',PARSER))
        self.assertEqual(set(rules),{'theme','accent','density','text-scale','home-layout',
                                     'home-alignment','home-bookmark-count'})
        appearance = (SRC/'Appearance.java').read_text()
        for key, pattern in rules.items():
            line = next(line for line in appearance.splitlines() if f'choice(store,"{key}"' in line)
            self.assertTrue(all(f'"{item}"' in line for item in pattern.split('|')))
            self.assertIsNone(re.fullmatch(pattern, '999'))
        preview = STORE[STORE.index('synchronized ImportPreview preview'):STORE.index('public synchronized void addBookmark')]
        for guard in ('Appearance.PREFIX+key','rows.length()>MAX_ITEMS','after.length()>MAX_DATA_CHARS',
                      '!before.equals','!seen.add(link.getKey())'):
            self.assertIn(guard,preview)
        self.assertNotIn('bounded(',preview)

    def test_synthetic_files_against_source_allowlist(self):
        fixture = Path(__file__).parent / 'fixtures/local-import'
        rules = dict(re.findall(r'case "([^"]+)": return value.matches\("([^"]+)"\)',PARSER))
        for filename, accepted in [('appearance.json', True), ('reject.json', False)]:
            data = json.loads((fixture / filename).read_text())
            self.assertEqual(data['version'], 1)
            self.assertEqual(all(k in rules and re.fullmatch(rules[k],v)
                                 for k,v in data['preferences'].items()), accepted)
        links = json.loads((fixture/'bookmarks.json').read_text())
        self.assertEqual(len(links), 3)
        self.assertTrue(all(set(link) <= {'url','title'} for link in links))

    def test_netscape_route_and_shared_limits(self):
        self.assertIn('EXTRA_MIME_TYPES,new String[]{"application/json","text/html"}', UI)
        self.assertIn('if (used == 0 || used > MAX_BYTES)', PARSER)
        self.assertLess(PARSER.index('used > MAX_BYTES'), PARSER.index('plan.readNetscape(text)'))
        self.assertIn('if(links.size()+duplicates>=MAX_LINKS||url==null)', PARSER)
        self.assertIn('addLink(decode(link.group(2))', PARSER)
        self.assertIn('addLink(url,title)', PARSER)
        self.assertIn('canonical=key(checked(url,2048))', PARSER)
        self.assertIn('if(comment||!closed||links.isEmpty())', PARSER)
        self.assertNotRegex(PARSER, r'WebView|Html\.fromHtml|XmlPullParser|DocumentBuilder|loadUrl|ScriptEngine|URLConnection')

    def test_netscape_record_patterns(self):
        # Exercise the actual pattern strings in Python's regex engine. Device
        # tests separately run Android's regex engine and the full file reader.
        patterns = {key: re.compile(json.loads(literal), re.ASCII) for key,literal in
                    re.findall(r'Pattern (\w+) = Pattern.compile\((".*")\);', PARSER)}
        sample = (Path(__file__).parent/'fixtures/local-import/bookmarks.html').read_text()
        lines = [text.strip() for text in sample.splitlines()]
        self.assertTrue(patterns['HEADER'].fullmatch(lines[0]))
        self.assertFalse(patterns['HEADER'].fullmatch('<!DOCTYPE html>'))
        records = []
        for line in lines[3:]:
            match = patterns['LINK'].fullmatch(line)
            if match:
                records.append((match[2], match[4]))
            else:
                self.assertTrue(any(patterns[k].fullmatch(line) for k in ('INFO','OPEN','CLOSE','FOLDER')))
        self.assertEqual(len(records), 3)
        self.assertEqual(records[0], ('https://example.org/guide','Guide &amp; notes'))
        self.assertEqual(records[-1], ('https://example.net/?a=1&amp;b=2','Reader&#39;s list'))
        anchor = '<DT><A HREF="https://example.org/">Safe</A>'
        for invalid in ['<script>bad()</script>', '<img src="x">', anchor[:-1],
                        anchor.replace('Safe','<script>bad()</script>'), anchor.replace('Safe','<b>x</b>'),
                        anchor.replace('">','" onclick="bad()">'),anchor.replace('">','" HREF="x">'),
                        anchor.replace('HREF="','HREF='), anchor+anchor,
                        anchor.replace('Safe','x'*131072+'<script>')]:
            self.assertFalse(any(patterns[k].fullmatch(invalid) for k in ('LINK','INFO','OPEN','CLOSE','FOLDER')))
        self.assertEqual(patterns['ENTITY'].findall('&amp; &#39; &#x3A;'), ['amp','#39','#x3A'])

    def test_preview_requires_both_conditions(self):
        gradle=(APP/'build.gradle').read_text()
        flag='PREVIEW074_DISABLE_STABLE_UPDATER'
        self.assertEqual(re.findall(r"buildConfigField 'boolean', '"+flag+r"', '(\w+)'",gradle),['false','true'])
        self.assertIn(flag,gradle.split('defaultConfig {')[1].split('ndk {')[0])
        preview=gradle.split('preview074 {')[1].split('}')[0]
        self.assertIn("applicationIdSuffix '.preview074'",preview)
        self.assertIn(flag,preview)
        policy=(SRC/'EditionPolicy.java').read_text()
        self.assertIn('enabled && validEdition(BuildConfig.EDITION)',policy)
        self.assertIn('("org.cyphra.browser."+BuildConfig.EDITION+".preview074").equals(packageName)',policy)
        self.assertIn('if(!EditionPolicy.previewWithoutUpdater(BuildConfig.'+flag+',getPackageName()))',UI)
        self.assertIn('if(updates==null||pendingInstall==null)return;',UI)
        client=(SRC/'UpdateClient.java').read_text()
        self.assertNotIn('preview074',client)
        for token in ('expectedPackage.equals(packageName)','config.releasePackageName.equals',
                      'config.packageName.equals(archive.packageName)','GET_SIGNING_CERTIFICATES'):
            self.assertIn(token,client)


if __name__ == '__main__':
    unittest.main()
