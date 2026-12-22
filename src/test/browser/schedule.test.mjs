import { readFileSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const chats = (t) => JSON.parse(t.disk('aether.ing.json')).sessions || [];

test('a schedule runs while nobody is signed in', async (t) =>
{
  t.model.reply = (a, tools) => tools ? 'The summary is written.' : JSON.stringify(a.messages).includes('morning job') ? { tool: 'createFile', args: { path: 'summary.md', content: '# Today\n' } } : 'Hello.';
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
  await p.eval('document.getElementById("agent-select").value="general";onAgentChange();document.getElementById("chat-input").value="hello";sendChatMessage()');
  await p.until('!window.aiWorking && document.getElementById("chat-history").innerText.includes("Hello.")');
  await p.eval('showDialog("schedule","")');
  await p.until('document.getElementById("schedule-prompt")');
  await p.eval('document.getElementById("schedule-name").value="Morning";document.getElementById("schedule-prompt").value="morning job: write <b>summary</b>";document.getElementById("schedule-agent").value="vibe-coders";document.getElementById("schedule-edits").checked=true');
  await p.click('#dialog form button[type=submit]');
  // No Google Drive stands behind the test user, so the settings stay in memory: the error says so, the list has it
  await p.until('document.querySelector("#dialog .provider-msg")');
  const row = await p.eval('(document.querySelector(".schedule-row")||{}).innerText || document.querySelector("#dialog .provider-msg").innerText');
  check(/Morning · box\s+daily at 07:00 · next: \w+ \d+ \w+, 07:00 · may change files/.test(row), row);
  await p.goto('about:blank');
  same(await t.aether.wake(), '1');
  for (let i = 0; i < 80 && !chats(t).some((c) => c.title.startsWith('⏰ Morning') && c.history.some((m) => m.role === 'changes')); i++) await sleep(100);
  same(t.disk('summary.md'), '# Today\n', 'written without asking');
  const chat = chats(t).find((c) => c.title.startsWith('⏰ Morning'));
  check(chat && chat.history.some((m) => m.role === 'changes') && chat.history.some((m) => m.content === 'The summary is written.'), 'its changes can be undone');
  same(JSON.parse(t.disk('aether.ing.json')).agent_id, 'general', 'the agent chosen in the project stays');
  // Coming back, the user finds the own chat, and the run in the lists
  const q = await t.open('README.md');
  await q.until('document.getElementById("chat-history").innerText.includes("Hello.")');
  await q.eval('toggleSessionMenu({stopPropagation(){}})');
  await q.until('document.getElementById("session-list").textContent.includes("⏰ Morning")');
  await q.until('runList.some(r=>r.objective.startsWith("morning job") && r.state === "COMPLETED")');
});
