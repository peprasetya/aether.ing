import { existsSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

// What the project's file holds. While the server writes it, it is empty for a moment: then the next look counts
const project = async (t) =>
{
  for (let i = 0; ; i++) try { return JSON.parse(t.disk('aether.ing.json')); } catch (e) { if (i === 50) throw e; await sleep(20); }
};

test('a schedule runs while nobody is signed in', async (t) =>
{
  t.model.reply = (a, tools) => tools ? 'The summary is written.' : JSON.stringify(a.messages).includes('morning job') ? { tool: 'createFile', args: { path: 'summary.md', content: '# Today\n' } } : 'Hello.';
  await t.aether.drive(t.user, 'open');
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
  await p.eval('document.getElementById("agent-select").value="general";onAgentChange();document.getElementById("chat-input").value="hello";sendChatMessage()');
  await p.until('!window.aiWorking && document.getElementById("chat-history").innerText.includes("Hello.")');
  await p.eval('showDialog("schedule","")');
  await p.until('document.getElementById("schedule-prompt")');
  await p.eval('document.getElementById("schedule-name").value="Morning";document.getElementById("schedule-prompt").value="morning job: write <b>summary</b>";document.getElementById("schedule-agent").value="vibe-coders";document.getElementById("schedule-edits").checked=true');
  await p.click('#dialog form button[type=submit]');
  await p.until('document.querySelector("#dialog .provider-msg")');
  same(await p.eval('document.querySelector("#dialog .provider-msg").innerText'), 'Schedule added');
  const row = await p.eval('(document.querySelector(".schedule-row")||{}).innerText || document.querySelector("#dialog .provider-msg").innerText');
  check(/Morning · box\s+daily at 07:00 · next: \w+ \d+ \w+, 07:00 · may change files/.test(row), row);
  await p.goto('about:blank');
  same(await t.aether.wake(), '1');
  const finished = (c) => c.title.startsWith('⏰ Morning') && c.history.some((m) => m.role === 'changes') && c.history.some((m) => m.content === 'The summary is written.');
  for (let i = 0; i < 80 && !((await project(t)).sessions || []).some(finished); i++) await sleep(100);
  same(t.disk('summary.md'), '# Today\n', 'written without asking');
  check(((await project(t)).sessions || []).some(finished), 'its changes can be undone');
  same((await project(t)).agent_id, 'general', 'the agent chosen in the project stays');
  // Coming back, the user finds the own chat, and the run in the lists
  const q = await t.open('README.md');
  await q.until('document.getElementById("chat-history").innerText.includes("Hello.")');
  await q.eval('toggleSessionMenu({stopPropagation(){}})');
  await q.until('document.getElementById("session-list").textContent.includes("⏰ Morning")');
  await q.until('runList.some(r=>r.objective.startsWith("morning job") && r.state === "COMPLETED")');
});

test('a schedule does nothing for somebody who may no longer sign in', async (t) =>
{
  t.model.reply = (a, tools) => tools ? 'Done.' : JSON.stringify(a.messages).includes('evening job') ? { tool: 'createFile', args: { path: 'evening.md', content: 'x' } } : 'Hello.';
  await t.aether.drive(t.user, 'open');
  const p = await t.open('README.md');
  await p.eval('showDialog("schedule","")');
  await p.until('document.getElementById("schedule-prompt")');
  await p.eval('document.getElementById("schedule-name").value="Evening";document.getElementById("schedule-prompt").value="evening job";document.getElementById("schedule-agent").value="vibe-coders";document.getElementById("schedule-edits").checked=true');
  await p.click('#dialog form button[type=submit]');
  await p.until('document.querySelector("#dialog .provider-msg")');
  const boss = await t.open('', { session: await t.aether.login('boss' + t.user, t.files, true), apart: true });
  const mine = () => t.model.requests.filter((r) => JSON.stringify(r.messages).includes('evening job')).length;
  await boss.eval('new Promise(function(r){makeRequest("setting","action=removeAllowed&value=' + t.user + '%40example.org",false,r)}).then(function(){})');
  await p.eval('makeRequest("menu","",false)');
  await p.until('document.getElementById("logbuttons")');
  await t.aether.wake();
  await sleep(2500);
  same(mine(), 0, 'the model is not asked');
  check(!existsSync(t.path('evening.md')));
  // Allowed again, it goes on at its next time
  await t.aether.login(t.user, t.files);
  await t.aether.wake();
  for (let i = 0; i < 80 && !existsSync(t.path('evening.md')); i++) await sleep(100);
  check(existsSync(t.path('evening.md')) && mine() > 0, 'the schedule was kept');
});
