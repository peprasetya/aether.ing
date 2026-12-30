// Two things at once: tabs, devices, the AI and the user working on the same files, and answers that come late
import { existsSync } from 'node:fs';
import { createServer } from 'node:http';
import { check, same, sleep, test } from './lib.mjs';

const text = 'editor.getValue()';
const saved = 'document.getElementById("save-status").textContent === "(saved)"';
const bar = '(document.getElementById("doc-bar").classList.contains("hidden") ? "" : document.getElementById("doc-bar").innerText)';
const chat = 'document.getElementById("chat-history").innerText';
const toasts = 'document.getElementById("notification-container").innerText';
const ready = 'ws && ws.readyState === 1 && wsUser && document.getElementById("agent-select").options.length > 0';
const atEnd = async (p, what) => { await p.eval('showView("editor");editor.focus();editor.setCursor(editor.lineCount(),0)'); await p.type(what); };
const ask = async (p, words) => { await p.until(ready); await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("chat-input").value=' + JSON.stringify(words) + ';sendChatMessage()'); };
const PIXEL = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64');
const layers = (name, n) => JSON.stringify({ version: 1, width: 16, height: 16, layers: Array.from({ length: n }, (_, i) => ({ id: 'l' + i, name, src: name + '.png', x: 8, y: 8, scale: 1, rotation: 0, opacity: 1, visible: true })) });

test('half an emoji does not stop the saving', async (t) =>
{
  const p = await t.open('docs/ideas.md');
  await p.eval('editor.replaceRange("a \\ud83d b \\ud83d\\ude00",{line:editor.lineCount(),ch:0})');
  await p.until(saved);
  check(t.disk('docs/ideas.md').endsWith('a � b \u{1f600}'), t.disk('docs/ideas.md').slice(-20));
  await atEnd(p, ' and on');
  await p.until(saved);
  check(t.disk('docs/ideas.md').endsWith(' and on'));
});

test('what one tab could not save yet is not thrown away by another', async (t) =>
{
  const a = await t.open('docs/ideas.md'), b = await t.open('docs/ideas.md');
  check(await a.eval('aiClientId') !== await b.eval('aiClientId'), 'two tabs');
  await a.eval('autoSave=function(){}'); // its line is dead
  await atEnd(a, 'only here');
  await a.until('draftUrls().length === 1');
  await atEnd(b, 'from the other');
  await b.until(saved);
  check((await b.eval('readDraft("Projects/box/docs/ideas.md").raw')).includes('only here'), 'it is still kept');
  // That tab is closed: the next one that opens the file has its text
  await a.eval('saveBeforeLeaving=function(){return true}');
  await a.goto('about:blank');
  await b.eval('openFile("Projects/box/README.md")');
  await b.until('openDoc && openDoc.url.endsWith("README.md")');
  await b.eval('openFile("Projects/box/docs/ideas.md")');
  await b.until(bar + '.includes("Which one counts") && ' + text + '.endsWith("only here")');
  same(await b.eval('draftKeys().length'), 1, 'it is kept once');
});

test('a kept text that was stored already is not offered again', async (t) =>
{
  const p = await t.open('docs/ideas.md'), url = '"Projects/box/docs/ideas.md"';
  // The save arrives, its answer does not: the text stays in the browser
  await atEnd(p, 'first');
  await p.eval('keepDraft();window.__kept=localStorage.getItem(draftKey(' + url + '))');
  await p.until(saved);
  await atEnd(p, ' second');
  await p.until(saved);
  const put = 'localStorage.setItem(draftPrefix()+' + url + ',JSON.stringify(Object.assign(JSON.parse(window.__kept),{time:Date.now()-60000})))';
  const now = t.disk('docs/ideas.md');
  check(now.endsWith('first second'));
  // The file is not open: nothing is stored over the newer text, and the kept one goes
  await p.eval('openFile("Projects/box/README.md")');
  await p.until('openDoc && openDoc.url.endsWith("README.md")');
  await p.eval(put + ';storeDrafts()');
  await p.until('!draftUrls().length');
  same(t.disk('docs/ideas.md'), now);
  // It is opened: no question
  await p.eval(put + ';openFile(' + url + ')');
  await p.until('openDoc && openDoc.url === ' + url);
  await sleep(300);
  same(await p.eval(text), now);
  same(await p.eval(bar), '');
  await p.until('!draftUrls().length');
  // A text nobody has stored is still offered
  await p.eval('openFile("Projects/box/README.md")');
  await p.until('openDoc && openDoc.url.endsWith("README.md")');
  await p.eval('window.__kept=JSON.stringify(Object.assign(JSON.parse(window.__kept),{raw:"never stored"}));' + put + ';openFile(' + url + ')');
  await p.until(bar + '.includes("Which one counts")');
  same(t.disk('docs/ideas.md'), now);
});

test('a kept text does not bring a deleted file back', async (t) =>
{
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1');
  const draft = { raw: 'old words', version: null, charset: 'UTF-8', baseLen: 3, baseHash: 'x', conflict: false, client: 'gone', time: 1 };
  await p.eval('localStorage.setItem(draftPrefix()+"Projects/box/gone.txt",' + JSON.stringify(JSON.stringify(draft)) + ');storeDrafts()');
  await sleep(1500);
  check(!existsSync(t.path('gone.txt')), 'it stays gone');
  await p.eval('localStorage.setItem(draftPrefix()+"Projects/box/windows.txt",' + JSON.stringify(JSON.stringify(draft)) + ');storeDrafts()');
  await sleep(1500);
  check(t.disk('windows.txt').startsWith('line one'), 'nor does one without a version replace a file');
});

test('a file moved while it is being saved goes on being saved', async (t) =>
{
  const p = await t.open('docs/ideas.md');
  // The save leaves only when the file has its new name
  await p.eval('(function(){var send=XMLHttpRequest.prototype.send,open=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){this.u=u;return open.apply(this,arguments)};XMLHttpRequest.prototype.send=function(b){var x=this;if(!window.__held&&x.u.indexOf("save/")>=0){window.__held=true;window.__go=function(){send.call(x,b)}}else send.call(x,b)}})()');
  await atEnd(p, 'on the way');
  await p.until('window.__held');
  await p.eval('treeOperation("rename/Projects/box/docs/ideas.md","newname=thoughts.md","Renaming",[])');
  await p.until('openDoc && openDoc.url.endsWith("thoughts.md")');
  await p.eval('window.__go()');
  await p.until(saved);
  check(t.disk('docs/thoughts.md').endsWith('on the way') && !existsSync(t.path('docs/ideas.md')));
  same(await p.eval(bar), '');
});

test('line ends that were changed elsewhere are followed', async (t) =>
{
  const p = await t.open('windows.txt');
  t.write('windows.txt', 'line one\nline two\nline three\n');
  await p.eval('window.dispatchEvent(new Event("focus"))');
  await p.until('openDoc.raw.indexOf("\\r") < 0');
  await p.eval('editor.replaceRange("four\\nfive\\n",{line:editor.lineCount(),ch:0})');
  await p.until(saved);
  same(t.disk('windows.txt'), 'line one\nline two\nline three\nfour\nfive\n');
});

test('the AI does not take the keyboard away', async (t) =>
{
  let n = 0;
  t.model.reply = (a, done) => done ? 'Written ' + n + '.' : { tool: 'createFile', args: { path: 'made' + ++n + '.md', content: '# Made\n', edits: [{ old_text: 'harmless', new_text: 'harmless too' }] } };
  const p = await t.open('README.md'), yes = '.patch-actions .review-approve:not(:disabled)';
  await ask(p, 'one');
  await p.until('document.querySelector("' + yes + '")');
  const card = await p.eval('document.querySelector(".patch-actions").parentNode.innerText');
  check(card.includes('# Made') && !card.includes('harmless'), 'the card shows what will be written, and nothing else: ' + card);
  await atEnd(p, 'I am ');
  await p.eval('document.querySelector("' + yes + '").click()');
  await p.until(chat + '.includes("Written 1.") && !window.aiWorking');
  await p.type('typing');
  await p.until(saved);
  check(t.disk('README.md').endsWith('I am typing'), 'the sentence stays in one file');
  same(t.disk('made1.md'), '# Made\n');
  check((await p.eval(toasts)).includes('The AI has made made1.md'));
  // A user who only watches sees the new file, and keys still go where they went
  await p.eval('lastTyped=0;document.getElementById("chat-input").focus();(function(){var was=editor.focus;editor.focus=function(){window.__who=new Error().stack;was.call(editor)}})()');
  await ask(p, 'two');
  await p.until('document.querySelector("' + yes + '")');
  await p.eval('document.querySelector("' + yes + '").click()');
  await p.until('currentFileUrl === "Projects/box/made2.md" && !window.aiWorking && openDoc && openDoc.url === currentFileUrl');
  await sleep(200);
  check(await p.eval('!editor.hasFocus()'), 'the text does not take the focus: ' + await p.eval('window.__who'));
});

test('a text of the AI goes into the file it was asked for', async (t) =>
{
  t.model.reply = () => ['Once ', { wait: 1200 }, 'upon a time'];
  const p = await t.open('docs/ideas.md');
  await p.until(ready);
  const before = t.disk('config.json');
  await p.eval('document.getElementById("agent-select").value="co-writer";onAgentChange()');
  const command = await p.eval('(currentAgent.commands||[]).filter(function(c){return (c.response||"")==="plaintext"}).map(function(c){return c.id})[0]');
  await p.eval('sendChatMessage("go on",' + JSON.stringify(command) + ',"Go on")');
  await p.until(text + '.includes("Once")');
  await p.eval('openFile("Projects/box/config.json")');
  await p.until('openDoc && openDoc.url.endsWith("config.json")');
  await p.until('!window.aiWorking && ' + chat + '.includes("upon a time")');
  await sleep(2500);
  same(t.disk('config.json'), before, 'the other file has nothing of it');
  check(t.disk('docs/ideas.md').includes('Once'), 'what came before stays');

  // And only once, when it stays open
  await p.eval('openFile("Projects/box/docs/ideas.md")');
  await p.until('openDoc && openDoc.url.endsWith("ideas.md")');
  t.model.reply = () => ['A new ', { wait: 300 }, 'line.'];
  await p.eval('sendChatMessage("more",' + JSON.stringify(command) + ',"More")');
  await p.until('editor.getValue().includes("A new line.") && !window.aiWorking');
  await sleep(500);
  same((await p.eval('editor.getValue()')).split('A new line.').length, 2, 'the text is there once');
});

test('words typed while an edit of the AI is shown are not lost', async (t) =>
{
  t.model.reply = (a, done) => done ? 'Done.' : { tool: 'patchFile', args: { path: 'src/quick.sql', edits: [{ old_text: '60', new_text: '45' }] } };
  const p = await t.open('src/quick.sql');
  await p.until(ready);
  // Typed at the worst time: when the edit has arrived and the text before it is being saved
  await p.eval('(function(){var was=autoSave,n=0;autoSave=function(cb){if(typeof cb!=="function"||n>1)return was(cb);n++;return was(function(ok){editor.replaceRange("w"+n+" ",{line:editor.lineCount(),ch:0});cb(ok)})}})()');
  await ask(p, 'faster');
  const yes = '#edit-review-bar .review-approve:not(:disabled), .patch-actions .review-approve:not(:disabled)';
  await p.until('document.querySelector("' + yes + '")');
  await p.eval('document.querySelector("' + yes + '").click()');
  await p.until('!window.aiWorking && ' + chat + '.includes("Done.")');
  await sleep(2500);
  await p.until(saved);
  check(/< 45/.test(t.disk('src/quick.sql')) && t.disk('src/quick.sql').endsWith('w1 w2 '), t.disk('src/quick.sql'));
  same(await p.eval(text), t.disk('src/quick.sql'));
});

test('pictures of other sites are shown when the user wants them', async (t) =>
{
  let asked = 0;
  const other = createServer((req, res) => { asked++; res.setHeader('Content-Type', 'image/png'); res.end(PIXEL); });
  await new Promise((ok) => other.listen(0, '127.0.0.1', ok));
  try
  {
    // Aether is "127.0.0.1" here, so this name is another host
    const at = 'http://localhost:' + other.address().port;
    t.write('own.png', PIXEL);
    t.write('pics.md', '# Pictures\n\n![mine](own.png)\n\n![theirs](' + at + '/a.png?secret=1)\n\n<video poster="' + at + '/p.png"><source src="' + at + '/v.mp4"></video>\n');
    const p = await t.page();
    await p.goto(t.address('pics.md'));
    await p.until('openDoc && openDoc.url.endsWith("pics.md")');
    await p.eval('if(document.getElementById("markdown-container").classList.contains("hidden"))toggleMarkdownView()');
    await p.until('document.querySelector("#markdown-view .md-foreign")');
    await sleep(700);
    same(asked, 0, 'nothing was asked for');
    check(await p.eval('document.querySelector("#markdown-view img").naturalWidth') === 1, 'the own picture is there');
    if (process.env.SHOTS) await p.shot(process.env.SHOTS + '/foreign-pictures.png');
    await p.click('#markdown-view .md-foreign');
    await p.until('!document.querySelector("#markdown-view .md-foreign") && Array.from(document.querySelectorAll("#markdown-view img")).every(i=>i.naturalWidth===1) && document.querySelectorAll("#markdown-view img").length === 2');
    check(asked > 0, 'now it was');
  }
  finally { other.close(); }
});

test('layers stay with their picture', async (t) =>
{
  for (const [name, n] of [['one', 1], ['two', 2]]) { t.write(name + '.png', PIXEL); t.write(name + '.png.layers.json', layers(name, n)); }
  const p = await t.open('README.md');
  // The answer for the first picture comes when the user is at the second
  await p.eval('openFile("Projects/box/one.png");openFile("Projects/box/two.png")');
  await p.until('imgUrl === "Projects/box/two.png" && imgDoc');
  await sleep(800);
  same(await p.eval('imgDoc.layers.map(l=>l.src).join()'), 'two.png,two.png');
  // Changes one after the other: never two saves at once, and the last one is what stays
  await p.eval('window.__now=0;window.__most=0;(function(){var was=uploadBytes;uploadBytes=function(a,b,c,cb){window.__most=Math.max(window.__most,++window.__now);was(a,b,c,function(ok){setTimeout(function(){window.__now--;cb(ok)},250)})}})()');
  await p.eval('new Promise(function(done){var n=0;var t=setInterval(function(){imgDoc.layers[0].x=++n;saveImageDoc();if(n===8){clearInterval(t);done()}},60)})');
  await p.until('!imgSaving && !imgSaveQueue.length');
  same(await p.eval('window.__most'), 1);
  same(JSON.parse(t.disk('two.png.layers.json')).layers[0].x, 8);
  same(t.disk('one.png.layers.json'), layers('one', 1));
  // A layer's file is a file: its name cannot become another command
  t.write('three.png', PIXEL);
  t.write('three.png.layers.json', layers('x', 1).replace('x.png', '../../../../tree/Projects/box/docs'));
  const before = await p.eval('window.workingDir');
  same(await p.eval('imageUrlFor(siblingPath("Projects/box/three.png","../../../../tree/Projects/box/docs")).split("?")[0].split("/").includes("..")'), false);
  check((await p.eval('imageUrlFor(siblingPath("Projects/box/three.png","../../../../tree/Projects/box/docs"))')).startsWith('/image/Projects/'));
  await p.eval('openFile("Projects/box/three.png")');
  await p.until('imgUrl === "Projects/box/three.png"');
  await sleep(500);
  await p.goto(t.address('README.md').replace(/\/tree\/.*/, '/'));
  await p.until('window.workingDir');
  same(await p.eval('window.workingDir'), before, 'the project is the same');
});

test('two tabs with one picture do not undo each other', async (t) =>
{
  t.write('pic.png', PIXEL);
  t.write('pic.png.layers.json', layers('pic', 2).replace('{', '{\n  ') + '\n');
  const p = await t.open('README.md'), q = await t.open('README.md', { session: await t.aether.login(t.user, t.files) });
  const now = () => JSON.parse(t.disk('pic.png.layers.json')).layers.map((l) => l.x + ',' + l.y).join(' ');
  const move = async (one, code) => { await one.eval(code + ';afterLayerChange()'); await one.until('!imgSaveTimer && !imgSaving && !imgSaveQueue.length'); };
  for (const one of [p, q]) { await one.eval('openFile("Projects/box/pic.png")'); await one.until('imgDoc && imgDoc.layers.length === 2'); }
  await move(p, 'imgDoc.layers[0].x=1');
  await move(p, 'imgDoc.layers[0].y=2');
  same(now(), '1,2 8,8', 'one tab alone goes on saving');
  await move(q, 'imgDoc.layers[1].x=3');
  same(now(), '1,2 8,8', 'the older state does not come back');
  await q.until('imgDoc && imgDoc.layers[0].x === 1 && imgDoc.layers[1].x === 8');
  check((await q.eval(toasts)).includes('changed somewhere else'));
  await move(q, 'imgDoc.layers[1].x=3');
  same(now(), '1,2 3,8', 'and now it counts');
});

test('a message waits for the one who wrote it', async (t) =>
{
  const p = await t.open('README.md');
  await p.until(ready);
  await p.eval('ws.close()');
  await p.eval('window.__own=window.aetherUser;wsUser=null;wsOutbox.push({user:"somebody else",text:JSON.stringify({type:"chat",message:"not mine",agent_id:"general",model_id:"Fake::scripted"})});wsOutbox.push({user:window.aetherUser,text:JSON.stringify({type:"chat",message:"mine",agent_id:"general",model_id:"Fake::scripted"})});webDisconnect();webConnect()');
  await p.until('!wsOutbox.length');
  for (let i = 0; i < 100 && !t.model.requests.length; i++) await sleep(50);
  await sleep(500);
  const all = JSON.stringify(t.model.requests.map((r) => r.messages));
  check(all.includes('mine') && !all.includes('not mine'), all.slice(0, 300));
});
