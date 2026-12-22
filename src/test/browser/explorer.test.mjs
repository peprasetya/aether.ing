import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const start = async (t, opts) =>
{
  const p = await t.page(opts);
  await p.goto(t.address());
  await p.until('document.querySelectorAll("#menu li.file-item").length > 5 && window.aetherUser');
  return p;
};
const row = (name) => 'js:Array.from(document.querySelectorAll("#menu li")).find(l=>l.getAttribute("title")===' + JSON.stringify(name) + ').querySelector("span")';

test('a search by name or text leads to the file', async (t) =>
{
  t.write('docs/odd <b>name.md', 'x\n');
  const p = await start(t);
  await p.eval('document.getElementById("file-search").focus()');
  await p.type('APP');
  await p.key('Enter');
  await p.until('document.querySelectorAll(".search-hit").length > 0');
  await p.click('.search-hit');
  await p.until('openDoc && openDoc.url === "Projects/box/src/app.js"');
  await p.click('#search-in-text');
  await p.eval('document.getElementById("file-search").value="send_response";searchFiles("send_response")');
  await p.until('document.querySelectorAll(".search-hit").length === 1 && document.querySelector(".search-hit b").textContent === "12"');
  await p.click('.search-hit');
  await p.until('openDoc && openDoc.url.endsWith("server.py") && editor.getSelection() === "send_response"');
  await p.click('#search-in-text');
  await p.eval('searchFiles("<b>")');
  await p.until('document.querySelector(".search-hit") && document.querySelector(".search-hit").innerText.includes("odd <b>name.md")');
  await p.eval('document.getElementById("file-search").value="";document.getElementById("file-search").dispatchEvent(new Event("input"))');
  check(await p.eval('!document.getElementById("menu").classList.contains("hidden") && document.querySelectorAll("#menu li.file-item").length > 5'), 'the tree is back as it was');
});

test('Ctrl+P opens a file by a few letters', async (t) =>
{
  const p = await start(t);
  await p.key('p', { ctrl: true });
  await p.type('src java');
  await p.until('document.querySelector(".quick-row") && document.querySelector(".quick-row").textContent.includes("Main.java")');
  await p.key('Enter');
  await p.until('openDoc && openDoc.url.endsWith("Main.java")');
  await p.eval('openFile("Projects/box/README.md")');
  await p.until('openDoc && openDoc.url.endsWith("README.md")');
  await p.key('p', { ctrl: true });
  await p.until('document.querySelector(".quick-row") && document.querySelector(".quick-row").textContent.includes("Main.java")');
});

test('new files keep the name they need, and open', async (t) =>
{
  const p = await start(t);
  same(await p.eval('["Dockerfile","notes","a.txt","LICENSE","plain."].map(newFileName).join()'), 'Dockerfile,notes.md,a.txt,LICENSE,plain');
  await p.eval('showNewItemDialog("file", "Projects/box/docs")');
  await p.type('chapter one');
  same(await p.eval('document.getElementById("new-item-hint").textContent'), 'Will be created as chapter one.md');
  await p.click('#new-item-submit');
  await p.until('openDoc && openDoc.url === "Projects/box/docs/chapter one.md"');
  const before = t.disk('README.md');
  await p.eval('treeOperation("new/Projects/box","name=README.md&type=file","Creating",null)');
  await sleep(600);
  same(t.disk('README.md'), before, 'an existing file is never emptied');
});

test('folders open at the first click, a double click makes the project', async (t) =>
{
  const p = await start(t);
  await sleep(600); // the tree is written twice when a page starts
  await p.click(row('docs'));
  await p.until('Array.from(document.querySelectorAll("#menu li")).some(l=>l.getAttribute("title")==="ideas.md")', 350);
  await sleep(500);
  await p.click(row('src'), 2);
  await p.until('window.workingDir === "Projects/box/src" && Array.from(document.querySelectorAll("#menu li")).some(l=>l.getAttribute("title")==="app.js" && l.offsetParent)');
});

test('files are uploaded, whole folders too, and nothing is replaced unasked', async (t) =>
{
  const p = await start(t);
  const bytes = 'new Uint8Array(300000).map((x,i)=>i%251)';
  await p.eval('uploadFiles("Projects/box/docs",[{file:new Blob([' + bytes + ']),name:"pic; \\"1\\" é.bin"},{file:new Blob(["deep"]),name:"photos/2026/a.txt"},{file:new Blob(["mine"]),name:"ideas.md"}])');
  await p.until('document.getElementById("confirm-dialog").open');
  same(readFileSync(t.path('docs/pic; "1" é.bin')).length, 300000);
  same(t.disk('docs/photos/2026/a.txt'), 'deep');
  check(t.disk('docs/ideas.md').startsWith('# Ideas'), 'still the old one');
  await p.click('#confirm-ok');
  await p.until('document.querySelector("#notification-container").textContent.includes("Uploaded 1 file")');
  same(t.disk('docs/ideas.md'), 'mine');
  await p.eval('uploadFiles("Projects/box/docs",[{file:new Blob(["x"]),name:"../../escaped.txt"}])');
  await sleep(500);
  check(!existsSync(t.path('../escaped.txt')) && !existsSync(t.path('escaped.txt')), 'a name cannot climb');
});

test('files and folders are downloaded', async (t) =>
{
  t.write('docs/"odd" é;.txt', 'odd');
  const p = await start(t);
  const get = (path, post) => p.eval('fetch(' + JSON.stringify(path) + (post ? ',{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:' + JSON.stringify(post) + '}' : '') + ').then(async r=>({type:r.headers.get("content-type"),name:r.headers.get("content-disposition"),bytes:Array.from(new Uint8Array(await r.arrayBuffer()))}))');
  const one = await get('/download/Projects/box/docs/' + encodeURIComponent('"odd" é;.txt'));
  same(Buffer.from(one.bytes).toString(), 'odd');
  same(one.name, "attachment; filename=\"_odd_ __.txt\"; filename*=UTF-8''%22odd%22%20%C3%A9%3B.txt");
  same(one.type, 'application/octet-stream');
  const zip = Buffer.from((await get('/download/Projects/box/src')).bytes).toString('latin1');
  check(zip.startsWith('PK') && zip.includes('src/server.py') && zip.includes('src/types.ts'), 'a folder as a zip');
  const some = Buffer.from((await get('/download', 'paths=' + encodeURIComponent('["Projects/box/README.md","Projects/box/src/app.js"]'))).bytes).toString('latin1');
  check(some.includes('README.md') && some.includes('app.js') && !some.includes('server.py'), 'the ticked files');
});
