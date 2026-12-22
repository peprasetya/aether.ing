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
