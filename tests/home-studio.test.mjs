import test from 'node:test';
import assert from 'node:assert/strict';
import { homeGradient, readAppearance, setAppearancePreference } from '../browser/modules/appearance.sys.mjs';

test('strictly validates gradient preference and computes blend endpoints', () => {
  assert.equal(homeGradient('#112233,#abcdef,135,100').css, 'linear-gradient(135deg, #112233 0%, #abcdef 100%)');
  assert.equal(homeGradient('#112233,#abcdef,90,0').css, 'linear-gradient(90deg, #112233 49%, #abcdef 51%)');
  for (const bad of [null, '#112233,#abcdef,135,101', '#112233,#abcdef,136,20', 'red,#abcdef,90,20', '#112233,#abcdef,90,20;url(x)']) assert.equal(homeGradient(bad), null);
});

test('older profiles keep solid preference and invalid or locked gradients cannot apply', () => {
  const values = new Map([['cyphra.home.backgroundColor', '#aa00ff']]);
  let locked = false;
  const prefs = { getStringPref: (key, def) => values.get(key) ?? def, prefIsLocked: () => locked, setStringPref: (key, value) => values.set(key, value) };
  assert.equal(readAppearance(prefs).backgroundColor, '#aa00ff');
  assert.equal(readAppearance(prefs).homeGradient, '');
  assert.throws(() => setAppearancePreference(prefs, 'homeGradient', 'url(a)'));
  setAppearancePreference(prefs, 'homeGradient', '#112233,#abcdef,135,100');
  assert.equal(readAppearance(prefs).homeGradient, '#112233,#abcdef,135,100');
  locked = true;
  assert.throws(() => setAppearancePreference(prefs, 'homeGradient', ''));
});
