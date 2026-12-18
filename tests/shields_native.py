"""Loopback traffic probes for a disposable Cyphra browser, independent of DNS and proxies."""
from contextlib import contextmanager, ExitStack
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
from urllib.parse import urlsplit, parse_qs

# EasyList includes /ads/cbr.js$script and /ads/banners/*$image.
# EasyPrivacy includes /__core/metrics.js and /api/adtracking$xmlhttprequest.
PROBES = {
    'clean': '/normal/probe.js',
    'cleanFetch': '/api/content',
    'ad': '/ads/cbr.js',
    'encodedAd': '/ads/%63br.js',
    'banner': '/ads/banners/spot.svg',
    'metrics': '/__core/metrics.js',
    'trackingFetch': '/api/adtracking',
    'thirdParty': '/third-party/probe.js',
    'telemetry': '/api/1/envelope',
}
HOSTS = ('127.0.0.1', '127.0.0.2')
PAGE = """<!doctype html><meta charset="utf-8"><title>Local Shields test</title>
<style>body{font:16px/1.5 sans-serif;color:#142436;background:#f3f6f9;margin:6vw}
h1{font-size:20px}pre{font:14px/1.6 monospace}</style>
<h1>Local Shields test</h1><pre id="results">Checking…</pre>
<script>
const probes = __PROBES__, run = __RUN__, other = __OTHER__;
const executed = new Set();
async function probe([name, path]) {
  const url = (name === 'thirdParty' ? other : '') + path + '?run=' + run
    + (name === 'telemetry' ? '&sentry_key=fixture' : '');
  if (name.endsWith('Fetch') || name === 'telemetry') {
    try { return (await (await fetch(url, {cache:'no-store'})).text()) === name; }
    catch { return false; }
  }
  return new Promise(resolve => {
    const node = document.createElement(name === 'banner' ? 'img' : 'script');
    node.onload = () => resolve(name === 'banner' ? node.naturalWidth === 1 : executed.has(name));
    node.onerror = () => resolve(false);
    node.src = url;
    document.body.appendChild(node);
  });
}
(async () => {
  const loaded = await Promise.all(Object.entries(probes).map(probe));
  const result = Object.fromEntries(Object.keys(probes).map((name,i) => [name,loaded[i]]));
  document.getElementById('results').textContent = Object.entries(result)
    .map(([n,v])=>n.padEnd(18)+(v?'loaded':'blocked')).join('\\n');
  await fetch('/result?run='+run, {method:'POST', body:JSON.stringify(result)});
})();
</script>"""


@contextmanager
def fixture(*, android_emulator=False):
    # On a disposable Android emulator, a reverse port reaches loopback and
    # 10.0.2.2 reaches host loopback. Keep the listener off external interfaces.
    hosts = ('127.0.0.1', '10.0.2.2') if android_emulator else HOSTS
    visits = []
    lock = threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def respond(self, mime, body):
            data = body.encode()
            self.send_response(200)
            self.send_header('Cache-Control', 'no-store')
            self.send_header('Content-Type', mime)
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            path = urlsplit(self.path).path
            host, port = self.server.server_address
            if android_emulator:
                host = self.headers.get('Host', '').partition(':')[0]
                if host not in hosts:
                    self.send_error(400)
                    return
            if path == '/':
                with lock:
                    run = len(visits)
                    visits.append(dict(host=host, hits=[], loaded=None))
                other = 'http://%s:%d' % (hosts[1-hosts.index(host)], port)
                html = PAGE.replace('__PROBES__', json.dumps(PROBES)).replace('__RUN__', str(run))
                self.respond('text/html', html.replace('__OTHER__', json.dumps(other)))
                return
            if path not in PROBES.values():
                self.send_error(404)
                return
            name = next(key for key, value in PROBES.items() if value == path)
            run = int(parse_qs(urlsplit(self.path).query)['run'][0])
            with lock:
                visits[run]['hits'].append(dict(name=name, host=host, path=self.path,
                                                dnt=self.headers.get('DNT'), gpc=self.headers.get('Sec-GPC')))
            if name == 'banner':
                self.respond('image/svg+xml', '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"/>')
            elif name.endswith('Fetch') or name == 'telemetry':
                self.respond('text/plain', name)
            else:
                self.respond('application/javascript', 'executed.add(' + json.dumps(name) + ');')

        def do_POST(self):
            if urlsplit(self.path).path != '/result':
                self.send_error(404)
                return
            run = int(parse_qs(urlsplit(self.path).query)['run'][0])
            result = json.loads(self.rfile.read(min(1024, int(self.headers['Content-Length']))))
            self.respond('text/plain', 'ok')
            with lock:
                visits[run]['loaded'] = result

    with ExitStack() as stack:
        port = 0
        for host in (hosts[:1] if android_emulator else hosts):
            server = stack.enter_context(ThreadingHTTPServer((host, port), Handler))
            port = server.server_port
            threading.Thread(target=server.serve_forever, daemon=True).start()
            stack.callback(server.shutdown)
        yield visits, [f'http://{host}:{port}/' for host in hosts]


def check_visit(visit, mode, *, original=False):
    """Require both server receipt and browser execution. No inference from elapsed time."""
    assert mode in ('standard', 'strict', 'off')
    expected = {'clean', 'cleanFetch'}
    if mode != 'strict':
        expected.add('thirdParty')
    if mode == 'off':
        expected.update(set(PROBES) - {'telemetry'})
    elif original:
        expected.add('encodedAd')
    assert sorted(hit['name'] for hit in visit['hits']) == sorted(expected), visit
    assert visit['loaded'] == {key: key in expected for key in PROBES}, visit
    for hit in visit['hits']:
        assert (hit['host'] != visit['host']) == (hit['name'] == 'thirdParty')
        assert hit['dnt'] == hit['gpc'] == '1', hit
