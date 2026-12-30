// The browser tests' tools: Aether's own server, a scripted model server and a private headless Chrome, all started
// for the test run and stopped after it. No libraries: Node 22 brings a WebSocket client for Chrome's debugging port.
import { spawn } from 'node:child_process';
import { cpSync, mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { createServer as createPort } from 'node:net';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
export const ROOT = join(HERE, '..', '..', '..');
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const freePort = () => new Promise((ok) => { const s = createPort(); s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => ok(port)); }); });

// ---------- the scripted model: a test sets model.reply = (request, number of tool answers so far) => parts ----------
// parts: a text, { tool, args }, or a list of them; { wait: ms } pauses in between
export const model = { reply: () => 'Done.', requests: [], models: [{ id: 'scripted', object: 'model' }, { id: 'small', object: 'model' }, { id: 'ears', object: 'model', hemera: { kind: 'transcription', endpoint: '/v1/audio/transcriptions' } }], other: null };

async function startModel()
{
  const server = createServer(async (req, res) =>
  {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const body = Buffer.concat(chunks);
    if (req.url.startsWith('/v1/models'))
    {
      if (model.away) res.statusCode = 503;
      res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify({ object: 'list', data: model.models }));
    }
    if (req.url === '/api/show' && model.context)
    {
      res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify({ parameters: 'num_ctx ' + model.context }));
    }
    if (!req.url.startsWith('/v1/chat/completions'))
    {
      const answer = model.other ? await model.other(req, body) : null;
      res.statusCode = answer ? 200 : 404;
      res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify(answer || {}));
    }
    const ask = JSON.parse(body.toString());
    if (!ask.stream)
    {
      model.requests.push(ask);
      res.setHeader('Content-Type', 'application/json');
      const text = model.answer ? model.answer(ask) : 'A short title';
      return res.end(JSON.stringify({ choices: [{ index: 0, message: { role: 'assistant', content: text }, finish_reason: 'stop' }] }));
    }
    model.requests.push(ask);
    const lastUser = ask.messages.map((m) => m.role).lastIndexOf('user');
    const parts = [].concat(await model.reply(ask, ask.messages.slice(lastUser).filter((m) => m.role === 'tool').length));
    res.setHeader('Content-Type', 'text/event-stream');
    const say = (delta) => res.write('data: ' + JSON.stringify({ model: 'scripted', choices: [{ index: 0, delta }] }) + '\n\n');
    let calls = 0;
    for (const part of parts)
    {
      if (part.wait) await sleep(part.wait);
      else if (part.tool) say({ tool_calls: [{ index: calls, id: 'call_' + Date.now() + '_' + calls++, type: 'function', function: { name: part.tool, arguments: JSON.stringify(part.args || {}) } }] });
      else say({ content: String(part) });
    }
    res.write('data: ' + JSON.stringify({ choices: [], usage: { prompt_tokens: 100, completion_tokens: 20 } }) + '\n\ndata: [DONE]\n\n');
    res.end();
  });
  const port = await freePort();
  await new Promise((ok) => server.listen(port, '127.0.0.1', ok));
  return { port, stop: () => { server.closeAllConnections(); server.close(); } };
}

// ---------- Aether ----------
// Without a model it is a brand-new server: its data folder is empty
async function startAether(work, modelPort)
{
  const port = await freePort();
  const data = join(work, modelPort ? 'data' : 'new-' + port);
  mkdirSync(data);
  if (modelPort) writeFileSync(join(data, 'aether.json'), JSON.stringify({ Authentication: [{ Provider: 'G', ClientId: 'test', Secret: 'test', Scope: 'openid' }], Administrators: ['admin@example.org'], LlmProviders: [{ Name: 'Fake', Url: 'http://127.0.0.1:' + modelPort, ApiKey: '' }], InternalModel: ['Fake::scripted'], ModelFilters: ['.*'] }));
  const cp = [join(ROOT, 'build/test-classes'), join(ROOT, 'build/classes'), join(ROOT, 'build/war/WEB-INF/lib/jsch-2.28.4.jar')].join(':');
  const server = { port, base: 'http://127.0.0.1:' + port, data, log: '' };
  const waiting = [];
  let java, ready, line = '';
  const take = (chunk) =>
  {
    server.log += chunk;
    line += chunk;
    for (let at; (at = line.indexOf('\n')) >= 0; line = line.slice(at + 1))
    {
      const one = line.slice(0, at);
      if (one.startsWith('TEST-READY')) ready();
      if (one.startsWith('TEST-ANSWER ')) waiting.shift()(one.slice(12).trim());
    }
  };
  const begin = async () =>
  {
    line = '';
    java = spawn('java', ['-cp', cp, 'ing.aether.server.TestServer', join(ROOT, 'build/war'), String(port)], { cwd: data, env: { ...process.env, AETHER_KEY: 'test-key-not-real' }, stdio: ['pipe', 'pipe', 'pipe'] });
    const started = new Promise((ok, bad) => { ready = ok; java.on('exit', () => bad(new Error('the server ended:\n' + server.log.slice(-2000)))); });
    java.stdout.on('data', (c) => take(c.toString()));
    java.stderr.on('data', (c) => take(c.toString()));
    await started;
  };
  await begin();
  const ask = (command) => new Promise((ok) => { waiting.push(ok); java.stdin.write(command + '\n'); });
  server.login = (user, folder, admin) => ask('login ' + user + ' ' + folder + (admin ? ' admin' : ''));
  server.end = (session) => ask('end ' + session);
  server.wake = () => ask('wake');
  server.provider = (configuration) => ask('provider ' + configuration);
  server.drive = (user, state) => ask('drive ' + user + ' ' + state);
  server.settings = async (user) => JSON.parse(await ask('settings ' + user));
  server.dropbox = (address) => ask('dropbox ' + address);
  server.tokens = async (account) => JSON.parse(await ask('tokens ' + account));
  server.stop = () => java.kill();
  // Started again on the same data and address. crash: without a chance to put anything in order. between: while it is off
  server.restart = async ({ crash, between } = {}) =>
  {
    const ended = new Promise((ok) => java.on('exit', ok));
    java.kill(crash ? 'SIGKILL' : 'SIGTERM');
    await ended;
    if (between) await between();
    await begin();
  };
  return server;
}

// ---------- Chrome ----------
async function startChrome(work)
{
  const port = await freePort();
  const binary = process.env.CHROME || 'google-chrome';
  const chrome = spawn(binary, ['--headless=new', '--remote-debugging-port=' + port, '--user-data-dir=' + join(work, 'chrome'), '--no-first-run', '--no-default-browser-check', '--disable-gpu', '--mute-audio', '--ignore-certificate-errors', '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream', 'about:blank'], { stdio: 'ignore' });
  for (let i = 0; i < 80; i++)
  {
    try { await (await fetch('http://127.0.0.1:' + port + '/json/version')).json(); break; } catch (e) { await sleep(250); }
  }
  return { port, stop: () => chrome.kill() };
}

// A page with cookies of its own. All others share theirs, like the tabs of one browser: one login for all of them
async function pageApart(chrome)
{
  const { webSocketDebuggerUrl } = await (await fetch('http://127.0.0.1:' + chrome.port + '/json/version')).json();
  const ws = new WebSocket(webSocketDebuggerUrl);
  await new Promise((ok, bad) => { ws.onopen = ok; ws.onerror = bad; });
  const send = (id, method, params) => new Promise((ok) => { ws.onmessage = (m) => { const d = JSON.parse(m.data); if (d.id === id) ok(d.result); }; ws.send(JSON.stringify({ id, method, params })); });
  const { browserContextId } = await send(1, 'Target.createBrowserContext', {});
  const { targetId } = await send(2, 'Target.createTarget', { url: 'about:blank', browserContextId });
  ws.close();
  return { id: targetId, webSocketDebuggerUrl: 'ws://127.0.0.1:' + chrome.port + '/devtools/page/' + targetId };
}

// opts.apart: for another person than the one of the other pages
export async function openPage(chrome, opts = {})
{
  const info = opts.apart ? await pageApart(chrome) : await (await fetch('http://127.0.0.1:' + chrome.port + '/json/new?about:blank', { method: 'PUT' })).json();
  const ws = new WebSocket(info.webSocketDebuggerUrl);
  await new Promise((ok, bad) => { ws.onopen = ok; ws.onerror = bad; });
  let id = 0;
  const waiting = new Map();
  const page = { errors: [], dialogs: [], requests: [] };
  ws.onmessage = (m) =>
  {
    const d = JSON.parse(m.data);
    if (d.id && waiting.has(d.id))
    {
      const w = waiting.get(d.id);
      waiting.delete(d.id);
      if (d.error) w.bad(new Error(d.error.message)); else w.ok(d.result);
    }
    else if (d.method === 'Runtime.exceptionThrown') page.errors.push(d.params.exceptionDetails.exception?.description || d.params.exceptionDetails.text);
    else if (d.method === 'Network.requestWillBeSent') page.requests.push(d.params.request.url);
    else if (d.method === 'Page.javascriptDialogOpening') { page.dialogs.push(d.params.type); page.send('Page.handleJavaScriptDialog', { accept: true }); }
  };
  page.send = (method, params = {}) => new Promise((ok, bad) => { const n = ++id; waiting.set(n, { ok, bad }); ws.send(JSON.stringify({ id: n, method, params })); });
  for (const d of ['Page', 'Runtime', 'Network', 'DOM']) await page.send(d + '.enable');
  // Down by about so many points, with a finger or the wheel: unlike a script, that moves only what people can scroll. The
  // finger rests before it leaves, otherwise the page would run on
  page.scroll = async (down) =>
  {
    const [w, h, touch] = await page.eval('[innerWidth,innerHeight,navigator.maxTouchPoints]'), x = w / 2, from = h * 0.7;
    const at = () => page.eval('Array.from(document.querySelectorAll("*")).reduce(function(sum,e){return sum+e.scrollTop},0)');
    if (!touch) await page.send('Input.dispatchMouseEvent', { type: 'mouseWheel', x, y: h / 2, deltaX: 0, deltaY: down });
    else for (const [type, y, rest] of [['touchStart', from, 15], ...[0.2, 0.4, 0.6, 0.8, 1].map((part) => ['touchMove', from - down * part, 15 + 135 * (part === 1)]), ['touchMove', from - down, 15], ['touchEnd', undefined, 0]])
    {
      await page.send('Input.dispatchTouchEvent', { type, touchPoints: y === undefined ? [] : [{ x, y }] });
      await sleep(rest);
    }
    for (let last = null, now = await at(); last !== now; last = now, now = await at()) await sleep(200);
  };
  page.size = async (w, h, mobile) => { await page.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 1, mobile: !!mobile }); await page.send('Emulation.setTouchEmulationEnabled', { enabled: !!mobile }); };
  page.scheme = (v) => page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: v }] });
  page.offline = (v) => page.send('Network.emulateNetworkConditions', { offline: v, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
  page.cookie = (value, url) => page.send('Network.setCookie', { name: 'aether_session', value, url, httpOnly: true });
  page.goto = (url) => page.send('Page.navigate', { url });
  page.eval = async (code) =>
  {
    const r = await page.send('Runtime.evaluate', { expression: code, awaitPromise: true, returnByValue: true, userGesture: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text);
    return r.result.value;
  };
  // Waits until the expression is true. The limit is long because the server forces what it stores onto the disk: while
  // other programs keep that busy, a sign-in or an answer of the AI takes many seconds
  page.until = async (code, ms = 20000) =>
  {
    for (const end = Date.now() + ms; Date.now() < end; await sleep(60)) try { if (await page.eval(code)) return true; } catch (e) {}
    throw new Error('waited in vain for: ' + code);
  };
  page.shot = async (file) => { const r = await page.send('Page.captureScreenshot', { format: 'png' }); writeFileSync(file, Buffer.from(r.data, 'base64')); };
  page.place = async (sel) =>
  {
    const p = await page.eval('(function(){var e=' + (sel.startsWith('js:') ? sel.slice(3) : 'document.querySelector(' + JSON.stringify(sel) + ')') + ';if(!e)return null;e.scrollIntoView({block:"nearest"});var r=e.getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2,w:r.width,h:r.height};})()');
    if (!p) throw new Error('nothing there: ' + sel);
    return p;
  };
  page.click = async (sel, count = 1) =>
  {
    // Without its style sheet a page looks different: a click would miss when that arrives between the two halves of it
    await page.until('document.readyState === "complete"');
    const p = await page.place(sel);
    for (let i = 1; i <= count; i++) for (const type of ['mousePressed', 'mouseReleased']) await page.send('Input.dispatchMouseEvent', { type, x: p.x, y: p.y, button: 'left', clickCount: i });
  };
  page.type = (text) => page.send('Input.insertText', { text });
  page.key = async (key, opts = {}) =>
  {
    const codes = { Enter: 13, Escape: 27, Tab: 9, Backspace: 8, ArrowDown: 40, ArrowUp: 38, ArrowLeft: 37, ArrowRight: 39, End: 35, Home: 36, F3: 114 };
    const mods = (opts.alt ? 1 : 0) | (opts.ctrl ? 2 : 0) | (opts.meta ? 4 : 0) | (opts.shift ? 8 : 0);
    const vk = codes[key] || (key === '/' ? 191 : key.toUpperCase().charCodeAt(0));
    const base = { key, code: codes[key] ? key : key === '/' ? 'Slash' : 'Key' + key.toUpperCase(), windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk, modifiers: mods };
    if (key === 'Enter') base.text = '\r';
    await page.send('Input.dispatchKeyEvent', { type: opts.ctrl || !base.text ? 'rawKeyDown' : 'keyDown', ...base });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', ...base });
  };
  page.close = async () => { try { await fetch('http://127.0.0.1:' + chrome.port + '/json/close/' + info.id); } catch (e) {} ws.close(); };
  await page.send('Emulation.setFocusEmulationEnabled', { enabled: true });
  await page.size(...(opts.size || [1440, 900]));
  await page.scheme(opts.scheme || 'light');
  return page;
}

// ---------- a test's world: a fresh user with a fresh copy of the project ----------
const tests = [];
export function test(name, run) { tests.push({ name, run }); }
export function check(ok, text) { if (!ok) throw new Error(text || 'not so'); }
export function same(is, should, text) { if (is !== should) throw new Error((text || 'different') + '\n      is     ' + JSON.stringify(is)?.slice(0, 400) + '\n      should ' + JSON.stringify(should)?.slice(0, 400)); }

export async function runAll(filter)
{
  const work = mkdtempSync(join(tmpdir(), 'aether-test-'));
  const llm = await startModel();
  let aether, chrome, failed = 0, number = 0;
  try
  {
    [aether, chrome] = await Promise.all([startAether(work, llm.port), startChrome(work)]);
    for (const one of tests)
    {
      if (filter && !one.name.toLowerCase().includes(filter.toLowerCase())) continue;
      const user = 'user' + ++number;
      const files = join(work, user);
      mkdirSync(files);
      cpSync(join(HERE, 'project'), join(files, 'box'), { recursive: true });
      const pages = [];
      const t = { user, files, aether, model, session: await aether.login(user, files, false) };
      t.path = (f) => join(files, 'box', f);
      t.disk = (f) => readFileSync(t.path(f), 'utf8');
      t.write = (f, text) => writeFileSync(t.path(f), text);
      t.page = async (opts = {}) => { const p = await openPage(chrome, opts); await p.cookie(opts.session || t.session, aether.base); pages.push(p); return p; };
      t.newServer = () => startAether(work);
      t.address = (f) => aether.base + '/tree/Projects/box' + (f ? '/read/Projects/box/' + f : '');
      // A page with the file open and its text loaded
      t.open = async (f, opts) =>
      {
        const p = await t.page(opts);
        await p.goto(t.address(f));
        await p.until(f ? 'typeof openDoc !== "undefined" && openDoc && openDoc.url.endsWith(' + JSON.stringify(f) + ')' : 'document.querySelectorAll("#menu li").length > 0');
        // The page gives the editor the focus 10 ms after a file has opened: keys pressed before that can go astray
        await p.eval('new Promise(function(done) { setTimeout(done, 20); })');
        return p;
      };
      model.reply = () => 'Done.';
      model.answer = null;
      model.context = null;
      model.other = null;
      model.away = false;
      model.requests.length = 0;
      const began = Date.now();
      try
      {
        await one.run(t);
        const errors = pages.flatMap((p) => p.errors);
        if (errors.length) throw new Error('page error: ' + errors[0]);
        console.log('  ok    ' + one.name + '  (' + ((Date.now() - began) / 1000).toFixed(1) + ' s)');
      }
      catch (e)
      {
        failed++;
        console.log('  FAIL  ' + one.name + '\n    ' + (e.stack || e).toString().split('\n').slice(0, 6).join('\n    '));
        if (process.env.DEBUG) for (const p of pages) console.log('    state ', JSON.stringify(await p.eval('({url:location.href,open:typeof openDoc==="undefined"?null:openDoc&&{url:openDoc.url,halted:openDoc.halted,saving:openDoc.saving,failures:openDoc.failures,version:openDoc.version},current:currentFileUrl,status:document.getElementById("save-status").textContent,bar:document.getElementById("doc-bar").innerText,toasts:Array.from(document.querySelectorAll(".notification")).map(n=>n.textContent),drafts:Object.keys(localStorage).filter(k=>k.startsWith("aether.draft")),user:window.aetherUser,text:editor&&editor.getValue().slice(-80),chat:[wasAtBottom,document.getElementById("chat-history").scrollTop,document.getElementById("chat-history").scrollHeight,document.getElementById("chat-history").clientHeight,document.getElementById("chat-down").className,document.getElementById("chat-history").lastElementChild.className]})').catch((x) => String(x))));
        if (process.env.SHOTS) for (const [i, p] of pages.entries()) await p.shot(join(process.env.SHOTS, one.name.replace(/\W+/g, '-') + '-' + i + '.png')).catch(() => {});
      }
      for (const p of pages) await p.close();
    }
  }
  finally
  {
    chrome?.stop();
    aether?.stop();
    llm.stop();
    if (process.env.KEEP_LOG && aether) writeFileSync(process.env.KEEP_LOG, aether.log);
    await sleep(500);
    try { rmSync(work, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 }); } catch (e) {}
  }
  return failed;
}
