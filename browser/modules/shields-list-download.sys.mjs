/* MPL-2.0. Privileged refresh helper; does not persist or authorize a list. */
export async function downloadFilterList(url, { urls, limit, timeout, fetch, setTimeout, clearTimeout }) {
  if (!urls.includes(url)) throw new Error('Unapproved list URL');
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeout);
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
      if (size > limit) { await reader.cancel(); throw new Error('Filter download too large'); }
      text += decoder.decode(chunk.value, { stream: true });
    }
    return text + decoder.decode();
  } finally {
    clearTimeout(timer);
  }
}
