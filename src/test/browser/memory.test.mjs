import { check, same, sleep, test } from './lib.mjs';

const ready = 'ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0';
const system = (r) => r.messages[0].content;
// Every tool answer must follow the message that asked for it
const paired = (r) =>
{
  let open = [];
  for (const m of r.messages)
  {
    if (m.tool_calls) open = m.tool_calls.map((c) => c.id);
    else if (m.role === 'tool')
    {
      if (!open.includes(m.tool_call_id)) return false;
    }
    else open = [];
  }
  return true;
};

test('a long chat is summed up for its model, and the user still sees all of it', async (t) =>
{
  t.model.context = 6000; // tokens: about 17,000 characters are used
  t.model.answer = (ask) => system(ask).startsWith('You condense') ? 'SUMMARY: the user calls himself Ozzy and wants soup recipes in short lines, never with onions.' : 'A title';
  t.model.reply = (ask, tools) => tools ? 'Noted. ' + 'x'.repeat(1500) : { tool: 'readFile', args: { path: 'docs/long.txt' } };
  t.write('docs/long.txt', 'soup and bread '.repeat(150));
  const p = await t.open('docs/ideas.md');
  await p.until(ready);
  await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("model-select").value="Fake::small"');
  for (let i = 0; i < 6; i++)
  {
    await p.eval('document.getElementById("chat-input").value="Question ' + i + ' ' + 'about soup '.repeat(30) + '";sendChatMessage()');
    await p.until('!window.aiWorking && document.querySelectorAll("#chat-history .msg.user").length === ' + (i + 1) + ' && Array.from(document.querySelectorAll("#chat-history .msg.ai:not(.chat-start)")).length >= ' + (i + 1));
    await sleep(150);
  }
  const summing = t.model.requests.filter((r) => system(r).startsWith('You condense'));
  check(summing.length >= 1, 'the older part was summed up');
  const asked = t.model.requests.filter((r) => r.stream);
  check(asked.every((r) => JSON.stringify(r.messages).length < 30000), 'no request outgrew the model: ' + asked.map((r) => JSON.stringify(r.messages).length).join());
  check(asked.every(paired), 'calls and answers stay together');
  const last = asked[asked.length - 1];
  check(JSON.stringify(last.messages).includes('SUMMARY: the user calls himself Ozzy') && !JSON.stringify(last.messages).includes('Question 0'), 'the model goes on from the summary');
  check(last.messages.filter((m) => m.role === 'user').pop().content.includes('Question 5'), 'and answers the newest question');
  same(await p.eval('Array.from(document.querySelectorAll("#chat-history .msg.user")).filter(m=>/Question \\d/.test(m.innerText)).length'), 6, 'all questions are still shown');
  await p.goto(t.address('docs/ideas.md'));
  await sleep(500);
  await p.until('document.querySelector(".summary-card")');
  await p.click('.summary-card button');
  check(await p.eval('document.querySelector(".summary-card").innerText.includes("Ozzy")'), 'the summary can be read');
  same(await p.eval('document.querySelectorAll("#chat-history .msg.user").length'), 6, 'also after a reload');
});

test('a single long run is summed up without forgetting its task', async (t) =>
{
  t.model.context = 6000;
  t.model.answer = (ask) => system(ask).startsWith('You condense') ? 'SUMMARY: files one to eight were read and hold nothing but soup.' : 'A title';
  t.model.reply = (ask, tools) =>
  {
    const done = JSON.stringify(ask.messages).split('docs/long.txt').length;
    t.steps = (t.steps || 0) + 1;
    return t.steps > 14 ? 'Finished.' : { tool: 'readFile', args: { path: 'docs/long.txt' } };
  };
  t.write('docs/long.txt', 'soup and bread '.repeat(150));
  const p = await t.open('docs/ideas.md');
  await p.until(ready);
  await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("model-select").value="Fake::small";document.getElementById("chat-input").value="The one task";sendChatMessage()');
  await p.until('!window.aiWorking && document.getElementById("chat-history").innerText.includes("Finished.")', 20000);
  const asked = t.model.requests.filter((r) => r.stream);
  check(t.model.requests.some((r) => system(r).startsWith('You condense')), 'summed up on the way');
  check(asked.every(paired), 'calls and answers stay together');
  check(asked.every((r) => r.messages.filter((m) => m.role === 'user' && String(m.content).includes('The one task')).length === 1), 'the task is in every request, once');
  check(asked.every((r) => JSON.stringify(r.messages).length < 30000), asked.map((r) => JSON.stringify(r.messages).length).join());
});
