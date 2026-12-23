import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, statSync } from 'node:fs';
import { request } from 'node:http';
import { join } from 'node:path';
import { check, ROOT, same, sleep, test } from './lib.mjs';

const start = async (data, args) =>
{
  mkdirSync(data, { recursive: true });
  const java = spawn('java', ['-jar', join(ROOT, 'dist/aether.war'), '--port', '0', ...args], { cwd: data, env: { ...process.env, AETHER_KEY: 'test-key-not-real' } });
  const run = { out: '', stop: async () => { java.kill(); await new Promise((r) => java.on('exit', r)); } };
  java.stdout.on('data', (c) => { run.out += c; });
  java.stderr.on('data', (c) => { run.out += c; });
  for (let i = 0; i < 100 && !/http:\/\/\S+:\d+\//.test(run.out); i++) await sleep(100);
  run.port = Number(/http:\/\/[^:\s]+:(\d+)\//.exec(run.out)[1]);
  run.address = (/http:\/\/localhost:\d+\/local\?key=\w+/.exec(run.out) || [''])[0];
  // A plain request with headers of our choice
  run.get = (path, headers = {}, cookie) => new Promise((ok, bad) => request({ host: '127.0.0.1', port: run.port, path, headers: { Host: 'localhost:' + run.port, ...(cookie ? { Cookie: cookie } : {}), ...headers } }, (res) => { let body = ''; res.on('data', (c) => { body += c; }); res.on('end', () => ok({ status: res.statusCode, body, cookie: String(res.headers['set-cookie'] || '').split(';')[0], location: res.headers.location })); }).on('error', bad).end());
  return run;
};

test('--local opens one folder without a login, for this computer only', async (t) =>
{
  const data = join(t.files, 'data');
  const a = await start(data, ['--local', join(t.files, 'box')]);
  let cookie;
  try
  {
    check(a.address, a.out);
    check((await a.get('/')).body.includes('logged-out'), 'without the key nobody is signed in');
    const wrong = await a.get('/local?key=0000');
    check((await a.get('/', {}, wrong.cookie)).body.includes('logged-out'), 'a wrong key does nothing');
    check((await a.get('/setup')).body.includes('logged-out'), 'there is no setup to take over');
    const key = a.address.split('localhost:' + a.port)[1];
    same((await a.get(key, { Host: 'evil.example' })).status, 403, 'another host name');
    same((await a.get(key, { 'X-Forwarded-For': '1.2.3.4' })).status, 403, 'through a proxy');
    const right = await a.get(key);
    cookie = right.cookie;
    check((await a.get('/', {}, cookie)).body.includes('logged-in'), 'the printed key signs in');
    const p = await t.page();
    await p.goto(a.address);
    await p.until('document.querySelector(".start-page h2") && document.querySelector(".start-page h2").textContent === "box" && document.querySelectorAll("#menu li.file-item").length > 5');
    same(await p.eval('Array.from(document.querySelectorAll("#menu > ul > ul > li")).map(l=>l.title).join()'), 'box', 'nothing but the folder is shown');
    await p.eval('openFile("This computer/box/src/quick.sql")');
    await p.until('openDoc');
    await p.eval('editor.replaceRange("-- hi\\n",{line:0,ch:0});autoSave()');
    await p.until('document.getElementById("save-status").textContent === "(saved)"');
    check(t.disk('src/quick.sql').startsWith('-- hi'));
    await p.eval('openFile("This computer/data/aether.json")');
    await p.until('document.getElementById("doc-bar").offsetHeight > 0');
    same(await p.eval('openDoc'), null, 'what lies beside the folder cannot be opened');
    // Who works at this computer is its administrator, though no list names them
    await p.eval('showSettings()');
    await p.until('document.querySelector("#dialog input[value=saveConfig]")');
    await p.eval('document.getElementById("dialog").close()');
    // Settings survive a restart, beside aether.json
    await p.eval('makeRequest("mcp","action=addServer&mcpname=docs&mcpurl=" + encodeURIComponent("http://127.0.0.1:1/mcp"),false)');
    for (let i = 0; i < 30 && !existsSync(join(data, 'aether.ing.setting.json')); i++) await sleep(100);
    check(readFileSync(join(data, 'aether.ing.setting.json'), 'utf8').includes('docs'));
    same(statSync(join(data, 'aether.ing.setting.json')).mode & 0o077, 0, 'for its owner only');
  }
  finally { await a.stop(); }
  // The same data without --local: the login of before is worth nothing
  const b = await start(data, []);
  try
  {
    check((await b.get('/', {}, cookie)).body.includes('logged-out'), 'no way in after a normal start');
    check(b.out.includes('--local <folder>'), 'the way to try it is said');
    const p = await t.page();
    await p.goto('http://127.0.0.1:' + b.port + '/');
    await p.until('document.getElementById("prerequisitesSection") && document.getElementById("prerequisitesSection").innerText.includes("java -jar aether.war --local")');
  }
  finally { await b.stop(); }
});
