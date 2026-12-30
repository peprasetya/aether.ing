// The server is stopped or killed while the AI works, and started again: the work goes on by itself
import { existsSync, readdirSync, readFileSync, watch, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { check, same, sleep, test } from './lib.mjs';

const ready = 'ws && ws.readyState === 1 && document.getElementById("agent-select").options.length > 0';
const chat = 'document.getElementById("chat-history").innerText';
const times = (text, part) => text.split(part).length - 1;
const say = (p, text, agent) => p.eval((agent ? 'document.getElementById("agent-select").value=' + JSON.stringify(agent) + ';onAgentChange();' : '') + 'document.getElementById("chat-input").value=' + JSON.stringify(text) + ';sendChatMessage()');
const start = async (t, file = 'README.md') =>
{
  const p = await t.open(file);
  await p.until(ready);
  return p;
};
const chats = (t) => { try { return JSON.parse(t.disk('aether.ing.json')).sessions || []; } catch (e) { return []; } };
const asks = (t, text) => t.model.requests.filter((r) => r.stream && r.messages.some((m) => m.role === 'user' && String(m.content).includes(text)));
const until = async (what, ms = 25000) =>
{
  for (const end = Date.now() + ms; Date.now() < end; await sleep(60)) if (await what()) return;
  throw new Error('waited in vain for: ' + what);
};
const records = (t) => readdirSync(t.aether.data).filter((f) => f.endsWith('.vibedrun'));
const make = (n) => ({ tool: 'createFile', args: { path: n + '.md', content: 'text ' + n, explain: 'file ' + n } });
const approve = '.patch-block .review-approve:not(:disabled):not([title])';

for (const crash of [false, true]) test('an answer goes on after the server was ' + (crash ? 'killed' : 'stopped'), async (t) =>
{
  let slow = 30000;
  t.model.reply = (a, done) => done ? ['Half of ', { wait: slow }, 'the answer.'] : ['I look first.', { tool: 'readFile', args: { path: 'README.md' } }];
  const p = await start(t);
  await say(p, 'what is this box', 'general');
  await p.until(chat + '.includes("Half of")');
  check(records(t).length > 0, 'what the run needs is kept');
  slow = 20;
  await t.aether.restart({ crash });
  await p.until(chat + '.includes("Half of the answer.") && !window.aiWorking', 30000);
  const text = await p.eval(chat);
  same(times(text, 'Half of'), 1, 'the part that was cut off is gone: ' + text);
  same(times(text, 'what is this box'), 1, 'the question is there once: ' + text);
  same(times(text, 'I look first.'), 1, text);
  same(asks(t, 'what is this box').filter((r) => r.messages.at(-1).role !== 'tool').length, 1, 'the first step was not done again');
  const kept = chats(t).find((c) => c.history.some((m) => m.content === 'what is this box')).history;
  same(kept.map((m) => m.role).join(), 'user,assistant,tool,assistant');
  await until(() => records(t).length === 0);
  await p.goto(t.address('README.md'));
  await p.until(ready + ' && ' + chat + '.includes("Half of the answer.")');
  same(times(await p.eval(chat), 'Half of'), 1);
});

test('nobody has to be there for it to go on', async (t) =>
{
  let slow = 30000;
  t.model.reply = () => [{ wait: slow }, 'All done alone.'];
  const p = await start(t);
  await say(p, 'work alone', 'general');
  await until(() => asks(t, 'work alone').length === 1);
  await p.goto('about:blank');
  slow = 20;
  await t.aether.restart({ crash: true });
  await until(() => chats(t).some((c) => c.history.some((m) => m.content === 'All done alone.')));
});

test('a question that was open at a restart is asked again', async (t) =>
{
  t.model.reply = (a, done) => done ? 'Both are made.' : ['Two files.', make('one'), make('two')];
  const p = await start(t);
  await say(p, 'make two files', 'vibe-coders');
  await p.until('document.querySelector("' + approve + '")');
  await sleep(700);
  await p.eval('document.querySelector("' + approve + '").click()');
  await until(() => existsSync(t.path('one.md')));
  await p.until('document.querySelectorAll("' + approve + '").length === 1');
  const before = t.model.requests.length, number = 'document.querySelector("' + approve + '").closest(".patch-block").dataset.requestId', old = await p.eval(number);
  await t.aether.restart();
  // The old card goes: an answer to it would count for nothing
  await p.until(number + ' !== ' + JSON.stringify(old), 30000);
  await p.until('window.aiWorking && document.querySelectorAll("' + approve + '").length === 1', 30000);
  check(!existsSync(t.path('two.md')), 'nothing is done without the answer');
  await sleep(700);
  await p.eval('document.querySelector("' + approve + '").click()');
  await p.until(chat + '.includes("Both are made.") && !window.aiWorking');
  same(t.disk('one.md'), 'text one');
  same(t.disk('two.md'), 'text two');
  same(t.model.requests.slice(before).filter((r) => r.stream).length, 1, 'the model was not asked for the two files again');
});

test('what cannot be done twice is not, and messages and permissions are kept', async (t) =>
{
  let slow = 30000;
  t.model.reply = (a) =>
  {
    const done = a.messages.slice(a.messages.findIndex((m) => String(m.content).includes('a long job'))).filter((m) => m.role === 'tool').length;
    if (a.messages.some((m) => m.role === 'user' && String(m.content).includes('count the words'))) return [{ wait: slow }, 'Seven words.'];
    return [make('first'), { tool: 'subTask', args: { description: 'count', prompt: 'count the words' } }, make('second'), 'It is all there.'][done];
  };
  const p = await start(t);
  await say(p, 'a long job', 'vibe-coders');
  await p.until('document.querySelector("' + approve + '")');
  await sleep(700);
  await p.eval('ws.send(JSON.stringify({type:"permission_response",granted:true,always:true,requestId:(viewedRun.pendingRequest||{}).requestId||null}))');
  await sleep(300);
  if (!existsSync(t.path('first.md'))) await p.eval('Array.from(document.querySelectorAll(".patch-actions button")).find((b) => /always/i.test(b.textContent + b.title)).click()');
  await until(() => asks(t, 'count the words').length === 1);
  await say(p, 'and mind the commas');
  await p.until(chat + '.includes("mind the commas")');
  await sleep(300);
  await t.aether.restart({ crash: true });
  await p.until(chat + '.includes("It is all there.") && !window.aiWorking', 30000);
  same(asks(t, 'count the words').length, 1, 'the sub-task was not begun again');
  const last = t.model.requests.filter((r) => r.stream).at(-1).messages;
  check(last.some((m) => m.role === 'tool' && String(m.content).includes('The server was restarted while this ran')), 'the model hears of it');
  same(last.filter((m) => m.role === 'user' && String(m.content).includes('mind the commas')).length, 1, 'the message has arrived');
  same(t.disk('second.md'), 'text second', 'allowed for the whole run, also after the restart');
});

test('a text for the editor goes on where it was cut off', async (t) =>
{
  let after = false;
  t.model.reply = () => after ? ['upon a time.'] : ['Once ', { wait: 30000 }, 'lost'];
  const p = await start(t, 'docs/ideas.md');
  await p.until('openDoc');
  const before = t.disk('docs/ideas.md');
  await p.eval('document.getElementById("agent-select").value="co-writer";onAgentChange()');
  const command = await p.eval('(currentAgent.commands||[]).filter(function(c){return (c.response||"")==="plaintext"}).map(function(c){return c.id})[0]');
  await p.eval('sendChatMessage("go on",' + JSON.stringify(command) + ',"Go on")');
  await p.until('editor.getValue().includes("Once")');
  after = true;
  await t.aether.restart();
  await p.until('editor.getValue().includes("Once upon a time.") && !window.aiWorking', 30000);
  same(times(await p.eval('editor.getValue()'), 'Once'), 1);
  check(JSON.stringify(t.model.requests.filter((r) => r.stream).at(-1).messages).includes('You were interrupted while you wrote'), 'the model knows what is there already');
  await until(() => t.disk('docs/ideas.md').includes('Once upon a time.'));
  same(t.disk('docs/ideas.md').length, before.length + 'Once upon a time.'.length);
});

test('it waits for the model server, takes messages meanwhile, and can be stopped', async (t) =>
{
  let slow = 30000;
  t.model.reply = (a) => [{ wait: slow }, JSON.stringify(a.messages).includes('be brief') ? 'Brief.' : 'Long.'];
  const p = await start(t);
  await say(p, 'tell me', 'general');
  await until(() => asks(t, 'tell me').length === 1);
  slow = 20;
  t.model.away = true;
  await t.aether.restart();
  await p.until(ready + ' && document.body.innerText.includes("goes on soon")', 30000);
  await until(() => t.aether.log.includes('waits to go on: the model server does not answer'));
  await say(p, 'be brief');
  await sleep(500);
  t.model.away = false;
  await p.until(chat + '.includes("Brief.") && !window.aiWorking', 30000);
  same(asks(t, 'tell me').length, 2, 'one run, not two');
  same(times(await p.eval(chat), 'be brief'), 1, await p.eval(chat));

  slow = 30000;
  await say(p, 'something else');
  await until(() => asks(t, 'something else').length === 1);
  slow = 20;
  t.model.away = true;
  await t.aether.restart();
  await p.until(ready + ' && runList.some((r) => r.comingBack)', 30000);
  await p.eval('ws.send(JSON.stringify({type:"dismiss_run",runId:runList.find((r) => r.comingBack).runId}))');
  await until(() => records(t).length === 0);
  t.model.away = false;
  await sleep(12000);
  same(asks(t, 'something else').length, 1, 'it stays stopped');
});

test('who may not sign in any more has no work going on, and a run that ends the server is not tried for ever', async (t) =>
{
  t.model.reply = () => [{ wait: 30000 }, 'never'];
  const p = await start(t);
  await say(p, 'forever', 'general');
  await until(() => asks(t, 'forever').length === 1);
  for (let i = 1; i <= 3; i++)
  {
    await t.aether.restart({ crash: true });
    await until(() => asks(t, 'forever').length === 1 + i);
  }
  await t.aether.restart({ crash: true });
  await p.until(ready + ' && runList.some((r) => r.state === "PARKED" && !r.comingBack && r.kept)', 30000);
  await sleep(3000);
  same(asks(t, 'forever').length, 4, 'it waits for its user now');
  // The button still works
  await p.eval('ws.send(JSON.stringify({type:"resume_run",runId:runList.find((r) => r.kept).runId}))');
  await until(() => asks(t, 'forever').length === 5);

  const file = join(t.aether.data, 'aether.json');
  await t.aether.restart({ between: () =>
  {
    const all = JSON.parse(readFileSync(file, 'utf8'));
    all.AllowedUsers = all.AllowedUsers.filter((m) => m !== t.user + '@example.org');
    writeFileSync(file, JSON.stringify(all));
  } });
  await until(() => records(t).length === 0, 10000);
  await sleep(3000);
  same(asks(t, 'forever').length, 5, 'nothing is asked for somebody who may not sign in');
});

test('a file that was being changed when the server was killed is changed once', async (t) =>
{
  t.write('words.md', 'one\n');
  t.model.reply = (a, done) => done ? 'It is longer now.' : { tool: 'patchFile', args: { path: 'words.md', edits: [{ old_text: 'one', new_text: 'one one' }] } };
  const p = await start(t);
  await say(p, 'make it longer', 'vibe-coders');
  const button = 'document.querySelector("#edit-review-bar .review-approve")';
  await p.until(button + ' && ' + button + '.offsetHeight > 0 && !' + button + '.disabled');
  await sleep(700);
  // In the moment the file changes, before anybody has written down that it did
  let killed;
  const eye = watch(t.path('.'), (what, name) => { if (name === 'words.md' && !killed) killed = t.aether.restart({ crash: true }); });
  await p.eval(button + '.click()');
  await until(() => !!killed);
  eye.close();
  await killed;
  await p.until(chat + '.includes("It is longer now.") && !window.aiWorking', 30000);
  same(t.disk('words.md'), 'one one\n');
  await p.until('document.querySelector("#chat-history .changes-head")');
  check((await p.eval(chat)).includes('words.md'), 'its change can be undone');
});

test('a task that works by itself goes on until it is finished', async (t) =>
{
  let slow = 30000;
  const todo = (state) => ({ tool: 'todoWrite', args: { todos: [{ content: 'Look around', status: state }] } });
  t.model.reply = (a, done) => [todo('in_progress'), [{ wait: slow }, { tool: 'readFile', args: { path: 'README.md' } }], todo('done'), { tool: 'finish', args: { summary: 'Looked.' } }, 'The task is finished.'][done];
  const p = await start(t);
  await say(p, 'look around', 'task-manager');
  await until(() => asks(t, 'look around').length === 2);
  slow = 20;
  await t.aether.restart({ crash: true });
  await p.until(chat + '.includes("The task is finished.") && !window.aiWorking && !viewedRun', 40000);
  same(await p.eval('runList.filter((r) => r.objective === "look around").map((r) => r.state + " " + r.todoDone + "/" + r.todoTotal).join()'), 'COMPLETED 1/1');
});

test('a picture that was being made is made again', async (t) =>
{
  const PIXEL = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
  let slow = 30000, asked = 0;
  t.model.other = async (req) =>
  {
    if (!req.url.startsWith('/v1/images/')) return null;
    asked++;
    await sleep(slow);
    return { data: [{ b64_json: PIXEL }] };
  };
  const p = await start(t);
  await p.eval('document.getElementById("agent-select").value="image-studio";onAgentChange()');
  await p.eval('ws.send(JSON.stringify({type:"chat",message:"a small house",agent_id:"image-studio:generate",model_id:"Fake::scripted",image_model_id:"Fake::flux-dev"}))');
  await until(() => asked === 1);
  slow = 20;
  await t.aether.restart({ crash: true });
  await until(() => asked === 2);
  await until(() => chats(t).some((c) => c.history.some((m) => m.role === 'command' && m.input === 'a small house' && !m.error && existsSync(t.path(String(m.content).replace(/^(Projects\/)?box\//, ''))))));
  await p.until('!window.aiWorking');
  same(chats(t).flatMap((c) => c.history).filter((m) => m.role === 'command').length, 1);
});
