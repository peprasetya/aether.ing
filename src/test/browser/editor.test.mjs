import { mkdirSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const saved = 'document.getElementById("save-status").textContent === "(saved)"';
const classOf = (p, line, ch) => p.eval('editor.getTokenTypeAt({line:' + line + ',ch:' + ch + '})');

test('nothing is fetched from other sites', async (t) =>
{
  const p = await t.open('src/app.js');
  await sleep(800);
  same(p.requests.filter((u) => !u.startsWith(t.aether.base) && !u.startsWith('data:') && !u.startsWith('blob:')).join(' '), '');
  await p.eval('loadLibrary("terminal.js")');
  check(await p.eval('typeof Terminal === "function" && typeof FitAddon === "object"'), 'the terminal is there');
  same(await p.eval('Promise.all([import("three"),import("three/addons/loaders/GLTFLoader.js"),import("three/addons/loaders/DRACOLoader.js"),import("three/addons/controls/OrbitControls.js"),import("three/addons/environments/RoomEnvironment.js"),import("three/addons/libs/meshopt_decoder.module.js")]).then(m=>m.length)'), 6, 'three.js is there');
  same(await p.eval('fetch("/resources/lib/three/draco/draco_decoder.wasm").then(r=>r.status)'), 200);
});

test('languages are known', async (t) =>
{
  t.write('conf.toml', '[a]\nb = "c"\n');
  t.write('lib.rs', 'fn main() {}\n');
  t.write('odd.xyz', 'some data\n');
  for (const [f, line, ch, type] of [['src/types.ts', 0, 3, 'keyword'], ['src/main.go', 0, 3, 'keyword'], ['src/quick.sql', 0, 3, 'keyword'], ['compose.yaml', 0, 3, 'atom'], ['Dockerfile', 0, 2, 'keyword'], ['conf.toml', 1, 6, 'string'], ['lib.rs', 0, 1, 'keyword'], ['src/server.py', 0, 2, null], ['odd.xyz', 0, 1, null], ['src/Card.vue', 0, 2, null]])
  {
    const p = await t.open(f);
    if (type) await p.until('String(editor.getTokenTypeAt({line:' + line + ',ch:' + ch + '})).includes("' + type + '")', 4000);
    same(await p.eval('editor.getOption("lineNumbers") && !editor.getOption("spellcheck")'), true, f + ' is code');
    await p.close();
  }
  const p = await t.open('README.md');
  same(await p.eval('editor.getOption("lineWrapping") && editor.getOption("spellcheck")'), true, 'prose stays prose');
});

test('a binary file is not opened as text', async (t) =>
{
  t.write('data.xyz', 'a\u0000b');
  const p = await t.page();
  await p.goto(t.address());
  await p.until('document.querySelectorAll("#menu li").length > 0');
  await p.eval('openFile("Projects/box/data.xyz")');
  await p.until('document.getElementById("doc-bar").innerText.includes("not a text file")');
  same(await p.eval('editor.getOption("readOnly")'), true);
});

test('find, replace and go to line', async (t) =>
{
  t.write('list.js', 'let cat = 1;\nlet Cat = 2;\ncat += Cat;\nlast();\n');
  const p = await t.open('list.js');
  await p.eval('editor.focus()');
  await p.key('f', { ctrl: true });
  await p.type('cat');
  await p.until('document.getElementById("find-count").textContent === "1 of 4"');
  await p.key('Enter');
  same(await p.eval('document.getElementById("find-count").textContent'), '2 of 4');
  await p.click('#find-case');
  await p.until('document.getElementById("find-count").textContent.endsWith("2")');
  check(await p.eval('document.querySelectorAll(".cm-searching").length') === 2, 'both are marked');
  await p.key('h', { ctrl: true });
  await p.eval('document.getElementById("replace-text").value = "$1dog"');
  await p.click('js:Array.from(document.querySelectorAll("#find-replace-row button"))[1]');
  await p.until(saved);
  same(t.disk('list.js'), 'let $1dog = 1;\nlet Cat = 2;\n$1dog += Cat;\nlast();\n');
  await p.eval('document.getElementById("find-regex").checked=true;document.getElementById("find-text").value="(\\\\w+) = (\\\\d)";document.getElementById("replace-text").value="$2: $1";findInText(false);replaceMatch(true)');
  same(await p.eval('editor.getLine(1)'), 'let 2: Cat;');
  await p.eval('editor.undo();document.getElementById("find-regex").checked=false');
  same(await p.eval('editor.getLine(1)'), 'let Cat = 2;', 'one undo');
  await p.key('g', { ctrl: true });
  await p.type('3');
  await p.until('editor.getCursor().line === 2');
  await p.key('Escape');
  same(await p.eval('document.getElementById("find-bar").classList.contains("hidden") && editor.hasFocus()'), true);
});

test('Ctrl+S saves at once', async (t) =>
{
  const p = await t.open('src/quick.sql');
  await p.eval('editor.focus();editor.setCursor(editor.lineCount(),0)');
  await p.type('-- now');
  await p.key('s', { ctrl: true });
  await p.until(saved, 1200);
  check(t.disk('src/quick.sql').endsWith('-- now'));
});

test('the Tab key indents as the file does, and Escape lets it go', async (t) =>
{
  t.write('tabs.js', 'function a()\n{\n\treturn 1;\n}\n');
  t.write('four.py', 'def a():\n    return 1\n');
  mkdirSync(t.path('m'));
  t.write('m/Makefile', 'all:\n');
  for (const [f, line, is] of [['tabs.js', 4, '\tx'], ['four.py', 2, '    x'], ['m/Makefile', 1, '\tx']])
  {
    const p = await t.open(f);
    await p.eval('editor.focus();editor.setCursor(' + line + ',0)');
    await p.key('Tab');
    await p.type('x');
    same(await p.eval('editor.getLine(' + line + ')'), is, f);
    await p.key('Escape');
    await p.key('Tab');
    same(await p.eval('editor.getLine(' + line + ')'), is, 'nothing typed after Escape');
    same(await p.eval('editor.hasFocus()'), false, 'the focus has moved on');
    await p.close();
  }
});

test('comments and brackets', async (t) =>
{
  const p = await t.open('src/server.py');
  const first = await p.eval('editor.getLine(1)');
  await p.eval('editor.focus();editor.setCursor(1,0)');
  await p.key('/', { ctrl: true });
  same(await p.eval('editor.getLine(1)'), '# ' + first);
  await p.key('/', { ctrl: true });
  same(await p.eval('editor.getLine(1)'), first);
});
