/* MPL-2.0. Local acceleration only; receipts are not a new filter source. */
const SHA = /^[a-f\d]{64}$/;
const PREF = 'cyphra.shields.refreshCacheReceipt';
const SCHEMA = 1;
const MAX = 16 * 1024 * 1024;
// Bump with refresh sanitizer or acceptance-policy changes.
const SANITIZER = 'cyphra-strict-refresh-policy-v1';

export function refreshCacheKey(vendor, urls, config) {
  return SHA.test(vendor) ? JSON.stringify([SANITIZER, vendor, urls, config]) : null;
}

function dateOK(date, now) {
  const t = typeof date === 'string' ? Date.parse(date) : NaN;
  return Number.isFinite(t) && t <= now + 60000;
}
const countOK = n => Number.isSafeInteger(n) && n >= 50000 && n <= 300000;
const sizeOK = n => Number.isSafeInteger(n) && n >= 20 && n <= MAX;
async function hash(bytes) {
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
}

export function createRefreshCache({ io, prefs, path, policy, config, deserialize, now = Date.now }) {
  return Object.freeze({
    async read(raw) {
      if (!policy) return null;
      try {
        // Trusted chrome writes this receipt only after a validated refresh.
        // This detects stale/tampered cache files, not full profile compromise.
        const text = prefs.getStringPref(PREF, '');
        if (!text || text.length > 2048) return null;
        const m = JSON.parse(text);
        if (m?.schema !== SCHEMA || m.policy !== policy || !countOK(m.count) || !sizeOK(m.bytes) ||
            !dateOK(m.updatedAt, now()) || !SHA.test(m.rawHash) || !SHA.test(m.binHash) ||
            await hash(raw) !== m.rawHash) return null;
        const bytes = await io.read(path(), { maxBytes: m.bytes + 1 });
        if (bytes.byteLength !== m.bytes || await hash(bytes) !== m.binHash) return null;
        const replacement = deserialize(bytes);
        if (!replacement.config.integrityCheck ||
            Object.entries(config).some(([key, value]) => replacement.config[key] !== value) ||
            replacement.getFilters().networkFilters.length !== m.count) return null;
        return { replacement, count: m.count, updatedAt: m.updatedAt };
      } catch { return null; }
    },
    async write(raw, { replacement, count, updatedAt }) {
      if (!policy || prefs.prefIsLocked(PREF) || !countOK(count) || !dateOK(updatedAt, now())) return;
      const bytes = replacement.serialize();
      if (!sizeOK(bytes.byteLength)) return;
      const [rawHash, binHash] = await Promise.all([hash(raw), hash(bytes)]);
      const file = path();
      await io.write(file, bytes, { tmpPath: file + '.tmp' });
      // Commit only after both raw and compiled files have been written.
      prefs.setStringPref(PREF, JSON.stringify({
        schema: SCHEMA, policy, count, bytes: bytes.byteLength, updatedAt, rawHash, binHash,
      }));
    },
  });
}
