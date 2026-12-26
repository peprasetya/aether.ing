import { appendFileSync, chmodSync, existsSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const text = 'editor.getValue()';
const status = 'document.getElementById("save-status").textContent';
const saved = status + ' === "(saved)"';
const atEnd = async (p, what) => { await p.eval('showView("editor");editor.focus();editor.setCursor(editor.lineCount(),0)'); await p.type(what); };
const bar = 'document.getElementById("doc-bar").classList.contains("hidden") ? "" : document.getElementById("doc-bar").innerText';
const pressBar = (p, label) => p.click('js:Array.from(document.querySelectorAll("#doc-bar button")).find(b=>b.textContent===' + JSON.stringify(label) + ')');

test('a save changes only what was typed', async (t) =>
{
  t.write('latin.txt', '');
  writeFileSync(t.path('latin.txt'), Buffer.from('caf\xe9 au lait\nna\xefve\n', 'latin1'));
  t.write('mixed.txt', 'one\r\ntwo\nthree\r\nfour\x0cfive\n');
  for (const f of ['index.html', 'config.json', 'menu.xml', 'src/server.py', 'windows.txt', 'latin.txt', 'mixed.txt'])
  {
    const before = readFileSync(t.path(f));
    const p = await t.open(f);
    await p.eval('editor.focus();editor.setCursor(0,0)');
    await p.type('Z');
    await p.until(saved);
    same(readFileSync(t.path(f)).toString('latin1'), 'Z' + before.toString('latin1'), f);
    await p.close();
  }
  const p = await t.open('windows.txt');
  await p.eval('editor.focus();editor.setCursor(1,0)');
  await p.eval('editor.replaceSelection("a\\nb\\n")');
  await p.until(saved);
  same(t.disk('windows.txt'), 'Zline one\r\na\r\nb\r\nline two\r\nline three\r\n', 'new lines end like the others');
});

test('a character the file cannot hold is refused, not replaced', async (t) =>
{
  writeFileSync(t.path('latin.txt'), Buffer.from('caf\xe9\n', 'latin1'));
  const p = await t.open('latin.txt');
  await atEnd(p, '日本');
  await p.until(bar.replace(/^/, '(') + ').includes("windows-1252")');
  same(readFileSync(t.path('latin.txt')).toString('latin1'), 'caf\xe9\n');
  await pressBar(p, 'Store as UTF-8');
  await p.until(saved);
  same(t.disk('latin.txt'), 'café\n日本');
});

test('emoji of one family replace each other', async (t) =>
{
  t.write('mood.txt', 'I am 😀 today');
  const p = await t.open('mood.txt');
  await p.eval('editor.replaceRange("😁", {line:0,ch:5}, {line:0,ch:7})');
  await p.until(saved);
  same(t.disk('mood.txt'), 'I am 😁 today');
});

test('undo stays inside the open file', async (t) =>
{
  const p = await t.open('docs/ideas.md');
  const before = t.disk('src/quick.sql');
  await p.eval('openFile("Projects/box/src/quick.sql")');
  await p.until('openDoc && openDoc.url.endsWith("quick.sql")');
  await p.eval('editor.focus()');
  for (let i = 0; i < 3; i++) await p.key('z', { ctrl: true });
  await sleep(2600);
  same(await p.eval(text), before);
  same(t.disk('src/quick.sql'), before);
});

test('nothing is saved before the file has arrived, or when it could not be read', async (t) =>
{
  const before = t.disk('README.md');
  const p = await t.open('docs/ideas.md');
  await p.offline(true);
  await p.eval('openFile("Projects/box/README.md")');
  await p.until('(' + bar + ').includes("could not be opened")');
  await p.eval('showView("editor");editor.focus()');
  await p.type('lost?');
  await p.offline(false);
  await sleep(2600);
  same(t.disk('README.md'), before);
  await pressBar(p, 'Try again');
  await p.until('openDoc && openDoc.url.endsWith("README.md")');
  same(await p.eval(text), before);
});

test('text typed just before a reload is there afterwards', async (t) =>
{
  const p = await t.open('src/quick.sql');
  await atEnd(p, '-- typed just before the reload');
  await p.goto(t.address('src/quick.sql'));
  await sleep(500);
  await p.until('typeof openDoc !== "undefined" && openDoc && editor.getValue().includes("just before the reload")');
  await sleep(1500);
  check(t.disk('src/quick.sql').endsWith('-- typed just before the reload'), 'on disk');
});

test('text typed offline is saved when the connection is back', async (t) =>
{
  const p = await t.open('src/server.py');
  await p.offline(true);
  await atEnd(p, '# typed offline');
  await p.until(status + ' === "(not saved yet)"');
  await p.offline(false);
  await p.eval('window.dispatchEvent(new Event("online"))');
  await p.until(saved);
  check(t.disk('src/server.py').endsWith('# typed offline'));
});

test('text survives closing the tab while offline', async (t) =>
{
  const p = await t.open('src/server.py');
  await p.offline(true);
  await atEnd(p, '# written on the train');
  await p.until(status + ' === "(not saved yet)"');
  await p.eval('XMLHttpRequest.prototype.send=function(){};window.fetch=function(){return Promise.reject()}');
  await p.goto('about:blank');
  await p.until('location.href === "about:blank"');
  same(p.dialogs.join(), 'beforeunload', 'the browser asked first');
  await p.offline(false);
  const q = await t.open('src/server.py');
  await q.until(text + '.includes("on the train")');
  await q.until(saved);
  check(t.disk('src/server.py').endsWith('# written on the train'));
});

test('text survives the end of the login', async (t) =>
{
  const p = await t.open('docs/ideas.md');
  await atEnd(p, 'a paragraph I would hate to lose');
  await t.aether.end(t.session);
  await p.until('document.getElementById("logbuttons")', 9000);
  same(await p.eval(text), '', 'the signed-out page shows no text');
  check(!t.disk('docs/ideas.md').includes('hate to lose'));
  await sleep(500); // answers of the old login still under way
  const again = await t.aether.login(t.user, t.files);
  await p.cookie(again, t.aether.base);
  await p.eval('signalLoginCheck()');
  await p.until('openDoc && editor.getValue().includes("hate to lose")');
  await p.until(saved);
  await p.until('ws && ws.readyState === 1 && wsUser === window.aetherUser');
  check(t.disk('docs/ideas.md').includes('hate to lose'));
});

test('a change made elsewhere shows up', async (t) =>
{
  const p = await t.open('src/quick.sql');
  appendFileSync(t.path('src/quick.sql'), '-- added elsewhere\n');
  await p.eval('window.dispatchEvent(new Event("focus"))');
  await p.until(text + '.includes("added elsewhere")');
  await atEnd(p, 'mine');
  await p.until(saved);
  check(t.disk('src/quick.sql').endsWith('-- added elsewhere\nmine'));
});

test('two devices see each other type, and changes on different lines both stay', async (t) =>
{
  const a = await t.open('README.md');
  const b = await t.open('README.md', { session: await t.aether.login(t.user, t.files), size: [390, 780, true] });
  await atEnd(a, 'from the desktop');
  await a.until(saved);
  await b.until(text + '.includes("from the desktop")');
  await a.eval('editor.replaceRange("TOP ", {line:0,ch:2})');
  await b.eval('editor.replaceRange(" BOTTOM", {line:editor.lineCount()-1})');
  await sleep(5000);
  await a.until(text + '.includes("BOTTOM")');
  const disk = t.disk('README.md');
  check(disk.startsWith('# TOP Recipe') && disk.endsWith('from the desktop BOTTOM'), disk.slice(-60));
  same(await a.eval(text), disk);
  same(await b.eval(text), disk);
});

test('changes in the same place are the user\'s to decide', async (t) =>
{
  const p = await t.open('src/quick.sql');
  await atEnd(p, 'mine');
  appendFileSync(t.path('src/quick.sql'), 'theirs');
  await p.until('(' + bar + ').includes("Which one counts")');
  check(t.disk('src/quick.sql').endsWith('theirs'), 'nothing overwritten');
  await pressBar(p, 'Use the other one');
  await p.until(text + '.endsWith("theirs")');
  await p.eval('editor.undo()');
  await p.until(saved);
  check(t.disk('src/quick.sql').endsWith('mine'), 'undo brings mine back');
});

test('the open file follows a new name, on every device', async (t) =>
{
  const p = await t.open('src/quick.sql');
  const q = await t.open('src/quick.sql', { session: await t.aether.login(t.user, t.files) });
  await p.eval('treeOperation("rename/Projects/box/src/quick.sql","newname=slow.sql","Renaming",[])');
  for (const one of [p, q]) await one.until('currentFileUrl === "Projects/box/src/slow.sql" && document.getElementById("current-filename").textContent === "slow.sql"');
  await atEnd(q, '-- after');
  await q.until(saved);
  check(!existsSync(t.path('src/quick.sql')), 'the old name stays gone');
  check(t.disk('src/slow.sql').endsWith('-- after'));
  await p.eval('treeOperation("rename/Projects/box/src","newname=source","Renaming",[])');
  await p.until('currentFileUrl === "Projects/box/source/slow.sql"');
  await p.eval('treeOperation("rename/Projects/box/README.md","newname=config.json","Renaming",[])');
  await sleep(700);
  check(existsSync(t.path('README.md')) && t.disk('config.json').startsWith('{'), 'a rename never replaces another file');
});

test('a deleted file does not come back by itself', async (t) =>
{
  const p = await t.open('windows.txt');
  rmSync(t.path('windows.txt'));
  await atEnd(p, 'x');
  await p.until('(' + bar + ').includes("was deleted")');
  check(!existsSync(t.path('windows.txt')));
  await pressBar(p, 'Save it again');
  await p.until(saved);
  same(t.disk('windows.txt'), 'line one\r\nline two\r\nline three\r\nx');
  await p.eval('deletingHere([currentFileUrl]);treeOperation("deleteitem/Projects/box/windows.txt","","Deleting",[])');
  await p.until('currentFileUrl === null');
  await sleep(2500);
  check(!existsSync(t.path('windows.txt')));
});

test('an approved AI edit is one undo step', async (t) =>
{
  t.model.reply = (ask, tools) => tools ? 'Done.' : { tool: 'patchFile', args: { path: 'src/quick.sql', edits: [{ old_text: 'minutes < 60', new_text: 'minutes < 45 ORDER BY minutes' }], explain: 'faster' } };
  const before = t.disk('src/quick.sql');
  const p = await t.open('src/quick.sql');
  await p.until('ws && ws.readyState === 1 && document.getElementById("agent-select").options.length > 0');
  await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("chat-input").value="faster";sendChatMessage()');
  await p.until('document.querySelector("#edit-review-bar .review-approve:not(:disabled)")');
  await p.click('#edit-review-bar .review-approve:not(:disabled)');
  const after = before.replace('minutes < 60', 'minutes < 45 ORDER BY minutes');
  await p.until('!window.aiWorking');
  same(t.disk('src/quick.sql'), after);
  same(await p.eval(text), after);
  await p.eval('editor.focus()');
  await p.key('z', { ctrl: true });
  await p.until(saved);
  await sleep(2500);
  same(t.disk('src/quick.sql'), before);
});

test('names with # and + and % open their own file', async (t) =>
{
  t.write('a#b+c 100%.txt', 'odd name\n');
  const p = await t.page();
  await p.goto(t.address());
  await p.until('document.querySelectorAll("#menu li").length > 0');
  await p.eval('openFile("Projects/box/a#b+c 100%.txt")');
  await p.until('openDoc');
  await atEnd(p, 'x');
  await p.until(saved);
  same(t.disk('a#b+c 100%.txt'), 'odd name\nx');
  await p.goto(await p.eval('location.href'));
  await sleep(400);
  await p.until('typeof openDoc !== "undefined" && openDoc && editor.getValue() === "odd name\\nx"');
});

test('folders may be called read or files', async (t) =>
{
  const { mkdirSync } = await import('node:fs');
  mkdirSync(t.path('files/read'), { recursive: true });
  t.write('files/read/deep.txt', 'deep\n');
  const p = await t.page();
  await p.goto(t.aether.base + '/tree/Projects/box/files/read/read/Projects/box/files/read/deep.txt');
  await p.until('typeof openDoc !== "undefined" && openDoc && editor.getValue() === "deep\\n"');
  same(await p.eval('window.workingDir'), 'Projects/box/files/read');
});

test('typing on while saves are slow, and switching files at once, loses nothing', async (t) =>
{
  t.write('one.txt', 'one\r\n');
  t.write('two.txt', 'two\n');
  const p = await t.open('one.txt');
  // Every request takes 100 to 700 ms longer
  await p.eval('(function(){var send=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(b){var x=this;setTimeout(function(){send.call(x,b)},100+Math.random()*600)}})()');
  const should = { one: 'one\n', two: 'two\n' };
  let n = 0;
  for (let round = 0; round < 6; round++) for (const name of ['one', 'two'])
  {
    await p.eval('openFile("Projects/box/' + name + '.txt")');
    await p.until('openDoc && openDoc.url.endsWith("' + name + '.txt")');
    same(await p.eval(text), should[name], name + ' is shown as it was left, round ' + round);
    for (let i = 0; i < 4; i++)
    {
      const word = 'w' + n++ + ' ';
      await p.eval('editor.replaceRange(' + JSON.stringify(word) + ',{line:editor.lineCount(),ch:0})');
      should[name] += word;
      if (i === 1) await p.eval('autoSave()');
      await sleep(Math.random() * 250);
    }
  }
  await p.eval('autoSave()');
  await p.until('!draftUrls().length && ' + saved, 20000);
  same(t.disk('one.txt'), should.one.replace(/\n/g, '\r\n'));
  same(t.disk('two.txt'), should.two);
});

test('a save that hangs holds its file back for a moment only', async (t) =>
{
  t.write('one.txt', 'one\n');
  const p = await t.open('one.txt');
  // Saves stay on their way until the test lets them go
  await p.eval('leftWaitLimit=600;window.held=[];window.hold=true;(function(){var open=XMLHttpRequest.prototype.open,send=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.open=function(m,u){this.to=new URL(u,location.href).pathname;return open.apply(this,arguments)};XMLHttpRequest.prototype.send=function(b){var x=this;if(hold&&x.to.indexOf("/save/")===0)held.push(function(){send.call(x,b)});else send.call(x,b)}})()');
  const typed = async (what) => { await p.eval('editor.replaceRange(' + JSON.stringify(what) + ',{line:0,ch:0})'); await p.eval('autoSave()'); };
  await typed('first ');
  await p.eval('openFile("Projects/box/README.md")');
  await p.until('openDoc && openDoc.url.endsWith("README.md")');
  await p.eval('openFile("Projects/box/one.txt")');
  await sleep(200);
  check(await p.eval('!openDoc'), 'not opened with the text of before');
  await p.until('openDoc && openDoc.url.endsWith("one.txt")', 3000);
  same(await p.eval(text), 'first one\n', 'its text is there');
  await typed('second ');
  await p.until('held.length === 2');
  same(t.disk('one.txt'), 'one\n', 'nothing is stored so far');
  await p.eval('hold=false;held[0]()');
  await p.until('openDoc.base === "first one\\n"');
  await p.eval('held[1]()');
  await p.until(saved, 9000);
  same(t.disk('one.txt'), 'second first one\n');
  same(await p.eval(bar), '', 'and nobody was asked about it');
  same(await p.eval('draftUrls().length'), 0);
});

test('a page from before the update cannot overwrite a file it has not read', async (t) =>
{
  t.write('one.txt', 'one\n');
  t.write('two.txt', 'two\n');
  const p = await t.open('one.txt');
  // How its script saved: the changed part and, when that was refused, the whole text, without naming itself
  const old = (file, body) => p.eval('fetch("/save/Projects/box/' + file + '?ajaxcall=1",{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:' + JSON.stringify(body) + '}).then(r=>r.text())');
  const part = (base, put) => p.eval('"patchstart=0&patchdelete=0&baselen=' + base.length + '&basehash="+fnv1aHash(' + JSON.stringify(base) + ')+"&content=' + put + '"');
  check((await old('one.txt', await part('one\n', 'A'))).includes('<message>Saved successfully</message>'), 'a change that fits is stored');
  same(t.disk('one.txt'), 'Aone\n');
  check((await old('two.txt', await part('one\n', 'A'))).includes('reload this page'), 'one that does not fit is refused');
  check((await old('two.txt', 'content=A')).includes('reload this page'), 'so is a whole text');
  same(t.disk('two.txt'), 'two\n');
  // It opens a file: its script does not know the answer
  await p.eval('window.documentArrived=undefined;window.oldPage=true;history.replaceState(null,"","/tree/Projects/box/read/Projects/box/two.txt");makeRequest("read/Projects/box/two.txt",null,false)');
  await p.until('!window.oldPage && typeof openDoc !== "undefined" && openDoc && openDoc.url.endsWith("two.txt")');
  same(await p.eval(text), 'two\n', 'the page is a new one, with the file');
});

test('a picture whose layers cannot be read is not opened without them', async (t) =>
{
  const layer = (id) => ({ id, name: id, src: 'pic.png', x: 8, y: 8, scale: 1, rotation: 0, opacity: 1, visible: true });
  const layers = JSON.stringify({ version: 1, width: 16, height: 16, layers: [layer('base'), layer('two')] });
  t.write('pic.png', Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64'));
  t.write('pic.png.layers.json', layers);
  chmodSync(t.path('pic.png.layers.json'), 0);
  const p = await t.open('README.md');
  await p.eval('openFile("Projects/box/pic.png")');
  await p.until('(' + bar + ').includes("could not be opened")');
  check(await p.eval('!imgDoc && !imgUrl'), 'its viewer does not show it as a picture without layers');
  chmodSync(t.path('pic.png.layers.json'), 0o644);
  await pressBar(p, 'Try again');
  await p.until('imgDoc && imgDoc.layers.length === 2');
  same(await p.eval(bar), '');
  same(t.disk('pic.png.layers.json'), layers);
});
