import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
test('native desktop tabs search remains reachable with shortcut rail hidden',()=>{
 const js=readFileSync(new URL('../browser/chrome/cyphra-ui.js',import.meta.url),'utf8');
 const css=readFileSync(new URL('../browser/chrome/cyphra.css',import.meta.url),'utf8');
 assert.match(js,/tabSearch\.id = 'cyphra-search-tabs-toolbar'/);
 assert.match(js,/tabSearch\.addEventListener\('command', \(\) => win\.gTabsPanel\.searchTabs\(\)\)/);
 assert.match(css,/:root:not\(\[cyphra-focus\]\):has\(#cyphra-rail:not\(\[hidden\]\)\) #cyphra-search-tabs-toolbar/);
});
test('Android local list search is transient, uses titles/hosts and retains scoped lists',()=>{
 const js=readFileSync(new URL('../android/app/src/main/java/org/cyphra/browser/MainActivity.java',import.meta.url),'utf8');
 assert.match(js,/field\.setSaveEnabled\(false\)/);
 assert.match(js,/IME_FLAG_NO_PERSONALIZED_LEARNING/);
 assert.match(js,/filter\.add\(item,name,domain\)/);
 assert.match(js,/filter\.add\(entry,title,site\)/);
 assert.match(js,/group!=0&&\(tab\.privateTab\|\|tab\.group!=group\)/);
 assert.match(js,/folder!=0&&item\.optInt\("folder"\)!=folder/);
});
