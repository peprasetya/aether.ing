import { existsSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const ready = 'ws && ws.readyState === 1 && document.getElementById("agent-select").options.length > 0';
const idle = '!window.aiWorking';
const ask = async (p, text, agent) =>
{
  await p.until(ready);
  if (agent) await p.eval('document.getElementById("agent-select").value=' + JSON.stringify(agent) + ';onAgentChange()');
  await p.eval('document.getElementById("chat-input").focus()');
  await p.type(text);
  await p.key('Enter');
};
const inView = (sel) => '(function(){var e=' + sel + ';if(!e)return false;var h=document.getElementById("chat-history").getBoundingClientRect(),r=e.getBoundingClientRect();return r.top>=h.top-1&&r.bottom<=h.bottom+1})()';
const LONG = Array.from({ length: 30 }, (_, i) => 'Line ' + i + ' of the answer.').join('\n\n');

for (const [device, size] of [['desktop', [1440, 900]], ['phone', [390, 780, true]]]) test('answers and questions of the AI stay in view on a ' + device, async (t) =>
{
  const p = await t.open('src/quick.sql', { size });
  await p.eval('showPane("chat")');
  t.model.reply = () => [{ wait: 300 }, ...LONG.match(/[\s\S]{1,80}/g).flatMap((x) => [x, { wait: 5 }])];
  for (let i = 0; i < 3; i++)
  {
    await p.until(ready + '&&' + idle);
    await p.eval('document.getElementById("chat-input").value="again ' + i + '";sendChatMessage()');
    await p.until(idle + ' && document.querySelectorAll("#chat-history .msg.user").length === ' + (i + 1) + ' && document.querySelectorAll("#chat-history .msg.ai").length >= ' + (i + 1));
    await sleep(400);
    check(await p.eval(inView('Array.from(document.querySelectorAll("#chat-history .msg.ai")).pop().querySelector(".ai-stats-block")')), 'end of answer ' + i);
  }
  t.model.reply = (a, tools) => tools ? 'It is made.' : { tool: 'createFile', args: { path: 'plan.md', content: LONG, explain: 'the plan' } };
  await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("chat-input").value="make it";sendChatMessage()');
  await p.until('document.querySelector(".patch-block .review-approve:not(:disabled)")');
  await sleep(300);
  check(await p.eval(inView('document.querySelector(".patch-block .review-approve")')), 'the Approve button');
  check(await p.eval('(function(){var b=document.querySelector(".patch-actions").getBoundingClientRect();return Array.from(document.querySelectorAll(".patch-actions button")).every(x=>{var r=x.getBoundingClientRect();return r.right<=b.right+1&&r.bottom<=b.bottom+1})})()'), 'the buttons fit their card');
  // Reading further up is respected, and the way back is offered
  await p.eval('document.getElementById("chat-history").scrollTop = 0');
  await p.until('document.getElementById("chat-down").offsetHeight > 0 && document.getElementById("chat-down").textContent.includes("waits")');
  await p.click('#chat-down');
  await p.until(inView('document.querySelector(".patch-block .review-approve")'));
  await p.eval('document.querySelector(".patch-block .review-approve").click()');
  await p.until(idle + ' && document.getElementById("chat-history").innerText.includes("It is made.")');
});

// What the AI asks: the buttons that can be pressed now, and the state of each tool line
const open = 'document.querySelectorAll(".patch-actions button:not(:disabled), .question-block .question-actions button:not(:disabled)").length';
const lines = 'Array.from(document.querySelectorAll("#chat-history .tool-call")).map((c) => c.className.replace("msg tool-call ", "")).join()';
const device = async (t) =>
{
  const p = await t.page({ session: await t.aether.login(t.user, t.files, false) });
  await p.goto(t.address('README.md'));
  return p;
};
const QUESTION = { tool: 'askUser', args: { questions: [{ question: 'Which colour?', options: ['blue', 'red'] }] } };

test('an approval waits on every device, also after a reload', async (t) =>
{
  const make = (n) => ({ tool: 'createFile', args: { path: n + '.md', content: 'text ' + n, explain: 'file ' + n } });
  t.model.reply = (a, done) => done ? 'Both are made.' : ['Two files.', make('one'), make('two')];
  const p = await t.open('README.md');
  await ask(p, 'make two', 'vibe-coders');
  await p.until(open + ' === 3');
  await p.goto(t.address('README.md'));
  const pages = [p, await t.open('README.md'), await device(t)];
  for (const one of pages) await one.until(open + ' === 3');
  // Nothing that arrives later takes the buttons away again
  await sleep(1000);
  for (const one of pages) same(await one.eval('[' + open + ', ' + lines + '].join()'), '3,running,running');
  const approve = 'document.querySelector(".patch-actions .review-approve").click()';
  await pages[2].eval(approve);
  for (const one of pages) await one.until(lines + ' === "done,running" && ' + open + ' === 3');
  await pages[1].eval(approve);
  for (const one of pages)
  {
    await one.until(idle + ' && document.getElementById("chat-history").innerText.includes("Both are made.")');
    same(await one.eval('[' + open + ', ' + lines + '].join()'), '0,done,done');
  }
  same(t.disk('one.md') + ', ' + t.disk('two.md'), 'text one, text two');
});

test('one click answers one question', async (t) =>
{
  // Two of each kind: the window, the card in the chat, the bar above the text, and questions in words
  const text = (n) => ({ tool: 'patchFile', args: { path: 'src/quick.sql', edits: [{ old_text: n ? '45' : '60', new_text: n ? '30' : '45' }] } });
  const kinds = [
    ['#permission-modal .save-btn:last-child', (n) => ({ tool: 'deleteFile', args: { path: n ? 'menu.xml' : 'config.json' } })],
    ['.patch-actions .review-approve', (n) => ({ tool: 'createFile', args: { path: 'made' + n + '.md', content: 'x' } })],
    ['#edit-review-bar .review-approve', text],
    ['.question-actions .review-approve', () => QUESTION]];
  const p = await t.open('src/quick.sql'), state = () => [existsSync(t.path('config.json')), existsSync(t.path('menu.xml')), existsSync(t.path('made0.md')), existsSync(t.path('made1.md')), t.disk('src/quick.sql').match(/< (\d+)/)[1]].join();
  const after = ['false,true,false,false,60', 'false,false,true,false,60', 'false,false,true,true,45', 'false,false,true,true,30'];
  for (const [i, [button, call]] of kinds.entries())
  {
    const there = '(function(){var b=document.querySelector(' + JSON.stringify(button) + ');return !!b&&b.offsetHeight>0&&!b.disabled})()';
    t.model.reply = (a, done) => done ? 'Kind ' + i + ' is done.' : [call(0), call(1)]; // the second question follows at once
    await ask(p, 'kind ' + i, 'vibe-coders');
    await p.until(there);
    // Clicks at the place of the button, as fast as somebody can, until the next question has been there for a while
    await p.eval('window.__log=[];(function(){var s=ws.send;window.__send=s;ws.send=function(d){var m=JSON.parse(d);if(/_response$/.test(m.type))window.__log.push(m.requestId);return s.call(ws,d)}})()');
    await p.eval('(function(){var n=0,t=setInterval(function(){var b=document.querySelector(' + JSON.stringify(button) + ');if(!b||!b.offsetHeight)return;b.click();if(++n>=7)clearInterval(t)},60)})()');
    await p.until('document.querySelector(' + JSON.stringify(button) + ') && window.__log.length === 1 && ' + there);
    await sleep(300);
    same(await p.eval('window.__log.length'), 1, 'answers sent, kind ' + i);
    same(state(), after[i], 'only the first is done, kind ' + i);
    // An answer to the question before, from a device that is late, or without any number
    const said = 'document.getElementById("notification-container").innerText';
    await p.eval('ws.send(JSON.stringify({type:' + (i < 3 ? '"permission_response",granted:true' : '"question_response",answers:[]') + ',requestId:window.__log[0]}));ws.send(JSON.stringify({type:' + (i < 3 ? '"permission_response",granted:true' : '"question_response",answers:[]') + '}))');
    await p.until(said + '.includes("already answered") && ' + said + '.includes("Reload this page to answer")');
    await sleep(300);
    same(state(), after[i], 'the second still waits, kind ' + i);
    check(await p.eval(there), 'and can be answered, kind ' + i);
    if (process.env.SHOTS) await p.shot(process.env.SHOTS + '/one-click-' + i + '.png');
    await p.eval('document.querySelector(' + JSON.stringify(button) + ').click()');
    await p.until(idle + ' && document.getElementById("chat-history").innerText.includes("Kind ' + i + ' is done.")');
    await p.eval('ws.send=window.__send');
  }
  same(state(), 'false,false,true,true,30');
});

test('a page that comes later has the chat, the answer so far and the question of a command', async (t) =>
{
  const count = 'document.getElementById("chat-history").innerText.split("Sentence").length - 1';
  t.model.reply = () => Array.from({ length: 40 }, (_, i) => ['Sentence ' + i + '. ', { wait: 100 }]).flat();
  const p = await t.open('README.md');
  await ask(p, 'tell me', 'co-writer');
  await p.until(count + ' > 10');
  const q = await device(t);
  await q.until('document.getElementById("chat-history") && ' + count + ' > 20');
  check(await q.eval('document.getElementById("chat-history").innerText.includes("Sentence 0.")'), 'the beginning is there');
  for (const one of [p, q])
  {
    await one.until(idle);
    same(await one.eval(count), 40, 'each sentence once');
  }
  // A command writes into the document and keeps out of the chat
  let asked = 0;
  t.model.reply = () => asked++ ? 'A paragraph.' : QUESTION;
  await p.eval('sendChatMessage("", "gen-para", "Generate Paragraph")');
  await p.until(open + ' === 1');
  await p.goto(t.address('README.md'));
  await p.until(open + ' === 1 && ' + count + ' === 40');
  await sleep(1000);
  same(await p.eval('[' + open + ', ' + count + '].join()'), '1,40');
  await p.eval('document.querySelector(".question-block input").click();document.querySelector(".question-actions button").click()');
  await p.until(idle + ' && editor.getValue().endsWith("A paragraph.")');
});

test('Stop closes an open question on every device', async (t) =>
{
  t.model.reply = () => QUESTION;
  const p = await t.open('README.md');
  await ask(p, 'ask me', 'vibe-coders');
  await p.until(open + ' === 1');
  const q = await device(t);
  await q.until(open + ' === 1');
  await p.eval('stopAiActivity()');
  for (const one of [p, q]) await one.until(idle + ' && ' + open + ' === 0 && document.querySelector(".question-header").textContent.includes("Stopped")');
});

test('messages are drawn as Markdown', async (t) =>
{
  const md = ['# Plan', '', '1. **Cache** the list in `app.js`', '2. Index', '   - on `minutes`', '', '| Recipe | Minutes |', '|---|---|', '| Soup | 30 |', '', '```python', 'def area(a, *args, **kwargs):', '    return a * args[0] * args[1]', '```', '', 'Use a <button> or <b>bold</b>, see [the docs](https://example.org/x), [app](src/app.js) and ![shot](https://evil.example/?q=secret).', '', '<img src=x onerror="window.__ran=1"> [bad](javascript:window.__ran=1)'].join('\n');
  t.model.reply = () => md.match(/[\s\S]{1,7}/g);
  const p = await t.open('README.md');
  await ask(p, 'plan it', 'general');
  await p.until(idle + ' && document.querySelector("#chat-history table")');
  await sleep(300);
  const m = 'Array.from(document.querySelectorAll("#chat-history .msg.ai")).pop().querySelector(".msg-content")';
  same(await p.eval('[' + m + '.querySelectorAll("ol > li").length,' + m + '.querySelectorAll("ol ul li").length,' + m + '.querySelectorAll("td").length,' + m + '.querySelectorAll("h1").length].join()'), '2,1,2,1');
  same(await p.eval(m + '.querySelector(".code-block-wrapper pre").textContent'), 'def area(a, *args, **kwargs):\n    return a * args[0] * args[1]');
  check(await p.eval(m + '.querySelector(".cm-keyword").textContent === "def"'), 'code is coloured');
  check(await p.eval(m + '.textContent.includes("Use a <button> or <b>bold</b>")'), 'HTML is shown, not used');
  same(await p.eval(m + '.querySelectorAll("img,button:not(.code-copy):not(.code-insert),b").length'), 0);
  check(!p.requests.some((u) => u.includes('evil.example')), 'no picture is fetched from elsewhere');
  same(await p.eval('window.__ran || 0'), 0);
  same(await p.eval('Array.from(' + m + '.querySelectorAll("a")).map(a=>a.getAttribute("href")).join("|")'), 'https://example.org/x|#|https://evil.example/?q=secret|');
  await p.click('js:' + m + '.querySelector("[data-chat-file]")');
  await p.until('openDoc && openDoc.url.endsWith("src/app.js")');
  await p.eval('editor.setCursor(0,0)');
  await p.click('js:' + m + '.querySelector(".code-insert")');
  await p.until('editor.getValue().startsWith("def area")');
  // The same after a reload
  await p.goto(t.address('README.md'));
  await sleep(500);
  await p.until('document.querySelector("#chat-history table")');
});

test('Enter sends, Shift+Enter does not, and the box grows', async (t) =>
{
  const p = await t.open('README.md');
  await p.until(ready);
  const height = await p.eval('document.getElementById("chat-input").offsetHeight');
  await p.eval('document.getElementById("chat-input").focus()');
  for (let i = 0; i < 5; i++)
  {
    await p.type('line ' + i);
    await p.key('Enter', { shift: true });
  }
  check(await p.eval('document.getElementById("chat-input").offsetHeight') > height * 2, 'it has grown');
  same(await p.eval('document.querySelectorAll("#chat-history .msg.user").length'), 0);
  await p.key('Enter');
  await p.until('document.querySelectorAll("#chat-history .msg.user").length === 1');
  await p.until(idle + ' && document.getElementById("chat-input").offsetHeight === ' + height);
  const q = await t.open('README.md', { size: [390, 780, true] });
  await q.until(ready);
  await q.send('Emulation.setEmulatedMedia', { features: [{ name: 'hover', value: 'none' }, { name: 'pointer', value: 'coarse' }] });
  await q.eval('document.getElementById("chat-input").focus()');
  await q.type('a phone');
  await q.key('Enter');
  await sleep(300);
  same(await q.eval('document.getElementById("chat-input").value'), 'a phone\n', 'a new line on a touch keyboard');
});

test('on a phone the message box stays small while the AI works, and is wide for a text', async (t) =>
{
  const p = await t.open('README.md', { size: [430, 780, true] });
  await p.until(ready);
  await p.eval('document.querySelector(".chat-input-area").closest(".pane").scrollIntoView({behavior:"instant"})');
  await sleep(600);
  const size = 'Math.round(document.getElementById("chat-input").getBoundingClientRect().height)', area = 'Math.round(document.querySelector(".chat-input-area").getBoundingClientRect().height)';
  const wide = 'document.getElementById("chat-input").offsetWidth/document.querySelector(".chat-input-area").offsetWidth';
  const rest = await p.eval(size), shot = async (name) => { if (process.env.SHOTS) await p.shot(process.env.SHOTS + '/box-' + name + '.png'); };
  await p.eval('document.getElementById("dictate-btn").classList.remove("hidden");setAiWorking(true)');
  await shot('working');
  same(await p.eval(size), rest, 'the hint makes the empty box higher');
  same(await p.eval(area), rest);
  await p.eval('document.getElementById("chat-input").focus()');
  await p.type('Look at the second file too');
  await shot('typed');
  check(await p.eval(wide) > 0.95, 'the text has the whole width');
  same(await p.eval(size), rest, 'one line');
  check(await p.eval('["send-btn","steer-interrupt-btn","stop-btn"].every(function(id){var r=document.getElementById(id).getBoundingClientRect();return r.right<=innerWidth&&r.bottom<=innerHeight&&document.elementFromPoint(r.x+r.width/2,r.y+r.height/2).id===id})'), 'the buttons can be reached');
  await p.type(' and tell me what is in it. '.repeat(40));
  check(await p.eval(size) <= 780 / 3 + 1, 'at most a third');
  await p.eval('document.getElementById("chat-input").value="";growChatInput()');
  same(await p.eval(area), rest);
  await p.eval('setAiWorking(false)');
  await p.type('x');
  same(await p.eval(area), rest, 'one row when the AI does not work');
});

test('a long command can be read to its end and answered on a small screen', async (t) =>
{
  const p = await t.open('README.md', { size: [430, 780, true] });
  await p.until(ready);
  const command = "python3 - << 'EOF'\n" + Array.from({ length: 60 }, (_, i) => 'print("line ' + i + '", ' + 'abc|'.repeat(i % 25) + ')').join('\n') + '\nEOF\necho the-end';
  const box = 'document.querySelector("#permission-modal .modal-body")';
  const reach = (what) => '(function(){var e=' + what + ',r=e.getBoundingClientRect();return r.top>=0&&r.left>=0&&r.bottom<=innerHeight&&r.right<=innerWidth&&document.elementFromPoint(r.x+r.width/2,r.y+r.height/2)===e})()';
  await p.eval('window.sent=[];wsSend=function(m){sent.push(JSON.parse(m))}');
  // The last one is what a keyboard leaves
  for (const [name, size] of [['phone', [430, 780, true]], ['landscape', [780, 360, true]], ['keyboard', [430, 380, true]], ['computer', [1440, 900]]])
  {
    await p.size(...size);
    await sleep(300);
    await p.eval('showPermissionModal(' + JSON.stringify({ tool: 'runCommand', requestId: name, canAlways: true, message: '💻 Running command: ' + command, args: { command, timeout_seconds: 30, explain: 'to see' } }) + ')');
    if (process.env.SHOTS) await p.shot(process.env.SHOTS + '/ask-' + name + '.png');
    const buttons = 'Array.from(document.querySelectorAll("#permission-modal button"))';
    await p.until(buttons + '.every(function(b){return !b.disabled})');
    for (let i = 0; i < 3; i++) check(await p.eval(reach(buttons + '[' + i + ']')), name + ': button ' + i);
    check(await p.eval(reach('document.getElementById("permission-reason")')), name + ': the reason');
    check(await p.eval(box + '.scrollHeight>' + box + '.clientHeight+100&&' + box + '.clientHeight>60&&' + box + '.scrollWidth<=' + box + '.clientWidth'), name + ': the text scrolls, and only down');
    const text = await p.eval(box + '.innerText');
    check(text.includes(command) && text.split('the-end').length === 2 && text.includes('Why: to see') && text.includes('"timeout_seconds": 30'), name + ': once, with its line breaks, and all of the call');
    await p.eval(box + '.scrollTop=1e6');
    check(await p.eval('(function(){var b=' + box + '.getBoundingClientRect(),d=document.getElementById("permission-details").getBoundingClientRect();return d.bottom<=b.bottom+1})()'), name + ': its end');
    await p.click('#permission-modal .save-btn:last-child');
    same(await p.eval('JSON.stringify(sent.pop())'), await p.eval('JSON.stringify(Object.assign({type:"permission_response",granted:true},{requestId:' + JSON.stringify(name) + '}))') , name);
  }
  await p.eval('showPermissionModal({tool:"deleteFile",requestId:"x",message:"Deleting a.txt",args:{path:"a.txt"}})');
  check((await p.eval(box + '.innerText')).includes('"path": "a.txt"'), 'other tools as before');
});

test('tool cards show their state, and their text is never markup', async (t) =>
{
  const evil = '<img src=/n.png onerror="window.__ran=1">';
  t.model.reply = (a, tools) => tools === 0 ? [{ tool: 'readFile', args: { path: 'README.md' } }, { tool: 'readFile', args: { path: 'nothing' + evil + '.md' } }] : 'Read.';
  const p = await t.open('README.md');
  await ask(p, 'read', 'vibe-coders');
  // The chat moves once more when the buttons of the run go: a click at that moment would miss
  await p.until(idle + ' && !viewedRun && document.querySelectorAll(".tool-call").length === 2');
  same(await p.eval('Array.from(document.querySelectorAll(".tool-call")).map(c=>c.className).join("|")'), 'msg tool-call done|msg tool-call failed');
  await p.eval('appendMessage("ai","hi",null,null,' + JSON.stringify(evil) + ')');
  await p.click('.tool-call.failed .tool-line');
  same(await p.eval('getComputedStyle(document.querySelector(".tool-call.failed .tool-args")).display'), 'block');
  same(await p.eval('document.querySelectorAll("#chat-history img").length + (window.__ran||0)'), 0);
  await p.goto(t.address('README.md'));
  await sleep(500);
  await p.until('document.querySelectorAll(".tool-call").length === 2');
  same(await p.eval('Array.from(document.querySelectorAll(".tool-call")).map(c=>c.className).join("|")'), 'msg tool-call done|msg tool-call failed', 'after a reload');
  same(await p.eval('document.querySelectorAll("#chat-history img").length + (window.__ran||0)'), 0);
});

test('a long answer does not hold the page up', async (t) =>
{
  t.model.reply = () => Array.from({ length: 400 }, (_, i) => ['Line ' + i + ' with **bold** words and `code`.\n', { wait: 4 }]).flat();
  const p = await t.open('README.md');
  await p.until(ready);
  await p.eval('window.__busy=0;new PerformanceObserver(l=>l.getEntries().forEach(e=>window.__busy+=e.duration)).observe({type:"longtask"})');
  await ask(p, 'long', 'general');
  await p.until(idle + ' && document.querySelector("#chat-history").textContent.includes("Line 399")', 20000);
  const busy = await p.eval('window.__busy');
  check(busy < 1200, 'long tasks: ' + Math.round(busy) + ' ms');
});
