import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
const moduleText = fs.readFileSync(process.argv[2], 'utf8');
const source = moduleText.split('\n').filter(line => /^(const (updateDirectory|updateFilePath|statePath) =)/.test(line)).join('\n');
for (const [platform, profile, subdir] of [
  ['win32', String.raw`C:\Users\Test User\AppData\Roaming\librewolf\Profiles\test.default-release`, String.fromCharCode(92)+"cyphra-updates"+String.fromCharCode(92)],
  ['posix', '/home/Test User/.librewolf/test.default-release', '/cyphra-updates/']
]) {
  const name = 'Cyphra-Home-0.7.10-win-x64.exe';
  const actual = vm.runInNewContext(source + ';JSON.stringify([updateDirectory(), statePath(), updateFilePath(name), updateFilePath(name)+\'.part\'])', {
    PathUtils: path[platform], profilePath: () => profile, name
  });
  assert.deepEqual(JSON.parse(actual), [profile+subdir.slice(0,-1), profile+subdir+'state.json', profile+subdir+name, profile+subdir+name+'.part']);
}
assert(!/profilePath\(\)\}\/cyphra-updates|directory\}\/\$\{asset\.name\}/.test(moduleText));
console.log('NATIVE_PATH_FIX_REGRESSION_OK windows+linux directory, state, installer, partial');
