import { join } from 'node:path';
import { check, same, sleep, test } from './lib.mjs';

const width = (id) => 'document.getElementById("' + id + '").offsetWidth';

test('panes change their width and keep it', async (t) =>
{
  const p = await t.open('src/app.js');
  const s = await p.place('.splitter[data-pane="files"]');
  for (const [type, x] of [['mousePressed', s.x], ['mouseMoved', s.x + 40], ['mouseMoved', s.x + 120], ['mouseReleased', s.x + 120]]) await p.send('Input.dispatchMouseEvent', { type, x, y: s.y, button: 'left', buttons: 1, clickCount: 1 });
  check(Math.abs(await p.eval(width('pane-files')) - 370) < 6, 'wider by what it was dragged');
  await p.eval('document.querySelector(".splitter[data-pane=chat]").focus()');
  await p.key('ArrowLeft');
  same(await p.eval(width('pane-chat')), 370, 'by the arrow keys');
  await p.goto(t.address('src/app.js'));
  await sleep(300);
  await p.until('typeof openDoc !== "undefined" && openDoc');
  check(Math.abs(await p.eval(width('pane-files')) - 370) < 6 && await p.eval(width('pane-chat')) === 370, 'after a reload');
  await p.click('.splitter[data-pane="files"]', 2);
  same(await p.eval(width('pane-files')), 250);
});

test('a newcomer starts with the general assistant and a page that says what to do', async (t) =>
{
  const p = await t.page();
  await p.goto(t.aether.base + '/');
  await p.until('document.querySelector(".start-page h2") && document.getElementById("agent-select").options.length');
  same(await p.eval('document.getElementById("agent-select").value'), 'general');
  same(await p.eval('document.querySelector(".start-page h2").textContent'), 'Choose a project folder');
  await p.eval('selectWorkingDirectory(treeFolderLi("Projects/box") || document.createElement("li"))').catch(() => {});
  const q = await t.open('README.md');
  same(await q.eval('document.title'), 'README.md – aether.ing');
  await q.eval('closeDocument()');
  await q.until('document.querySelector(".start-page h2").textContent === "box" && document.querySelector(".start-page .search-hit").textContent.includes("README.md")');
  await q.click('.start-page .search-hit');
  await q.until('openDoc && openDoc.url.endsWith("README.md")');
});

test('the explorer works by keyboard', async (t) =>
{
  const p = await t.page();
  await p.goto(t.address());
  await p.until('document.querySelectorAll("#menu li.file-item").length > 5');
  await sleep(500);
  await p.eval('document.getElementById("menu").focus()');
  same(await p.eval('document.activeElement.title'), 'box');
  await p.key('ArrowDown');
  await p.key('ArrowRight');
  await p.until('document.querySelectorAll("#menu li[title=\\"ideas.md\\"]").length === 1');
  await p.key('ArrowDown');
  same(await p.eval('document.activeElement.title'), 'ideas.md');
  await p.key(' ');
  same(await p.eval('tickedPaths().join()'), 'Projects/box/docs/ideas.md');
  await p.key('Enter');
  await p.until('openDoc && openDoc.url.endsWith("ideas.md")');
  same(await p.eval('document.querySelector("#menu li.tree-folder").getAttribute("role") + document.querySelector("#menu li.tree-folder").getAttribute("aria-expanded")'), 'treeitemtrue');
});

test('buttons are large enough for a finger', async (t) =>
{
  const p = await t.open('README.md', { size: [390, 780, true] });
  await p.send('Emulation.setEmulatedMedia', { features: [{ name: 'pointer', value: 'coarse' }, { name: 'hover', value: 'none' }] });
  await sleep(200);
  same(await p.eval('Array.from(document.querySelectorAll(".explorer-action-btn")).filter(b=>b.offsetParent && (b.offsetWidth<40||b.offsetHeight<40)).length'), 0);
  check(await p.eval('document.querySelector("#pane-files .pane-header").scrollWidth <= 391'), 'the explorer\'s buttons fit');
  check(await p.eval('document.querySelector("#pane-chat .pane-header").scrollWidth <= 391'), 'the chat\'s buttons fit');
});

test('the closed terminal is out of reach, and a low screen shows all of the start page', async (t) =>
{
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
  await p.eval('document.getElementById("chat-input").focus()');
  for (let i = 1; i < 8; i++)
  {
    await p.key('Tab');
    await sleep(60);
    same(await p.eval('document.getElementById("workspace").scrollTop + " " + !!document.activeElement.closest("#terminal")'), '0 false', 'Tab ' + i);
  }
  // It slides up, and then its buttons can be used
  const drawer = 'document.getElementById("terminal")', at = '(function(){var r=' + drawer + '.getBoundingClientRect(),e=document.elementFromPoint(r.left+r.width/2,r.top+40);return !!e&&!!e.closest("#terminal")&&Math.round(r.bottom)===innerHeight})()';
  check(!await p.eval(at));
  await p.eval(drawer + '.classList.add("open")');
  same(await p.eval('getComputedStyle(' + drawer + ').visibility'), 'visible', 'at once, not when it has arrived');
  await p.until(at);
  check(await p.eval('(function(){var b=document.getElementById("term-ai-monitor");b.focus();return document.activeElement===b})()'));
  await p.eval(drawer + '.classList.remove("open")');
  same(await p.eval('getComputedStyle(' + drawer + ').visibility'), 'visible', 'until it is down');
  await p.until('getComputedStyle(' + drawer + ').visibility === "hidden"');

  // A phone held sideways
  const q = await t.open('README.md', { size: [844, 390, true] });
  for (const f of ['docs/ideas.md', 'src/app.js'])
  {
    await q.eval('openFile("Projects/box/' + f + '")');
    await q.until('openDoc && openDoc.url.endsWith("' + f + '")');
  }
  await q.eval('closeDocument()');
  await q.until('document.querySelectorAll(".start-page .search-hit").length > 2');
  await q.eval('document.getElementById("workspace").scrollTo({left:innerWidth,behavior:"instant"})');
  const last = '(function(){var h=document.querySelectorAll(".start-page .search-hit"),e=h[h.length-1],r=e.getBoundingClientRect();return [r.top+2,r.bottom-2].every(function(y){return e.contains(document.elementFromPoint(r.left+r.width/2,y))})})()';
  for (let i = 0; i < 6 && !await q.eval(last); i++) await q.scroll(100);
  check(await q.eval(last), 'the last file cannot be reached');
  if (process.env.SHOTS) await q.shot(join(process.env.SHOTS, 'start-page-sideways.png'));
});
