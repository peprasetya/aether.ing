import { existsSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const card = 'document.querySelector(".changes-card")';
const press = (p, label) => p.click('js:Array.from(document.querySelectorAll(".changes-card button")).find(b=>b.textContent===' + JSON.stringify(label) + ')');

test('what an AI run did to the files can be shown, undone and put back', async (t) =>
{
  const old = { sql: t.disk('src/quick.sql'), ideas: t.disk('docs/ideas.md'), config: t.disk('config.json') };
  t.model.reply = (a, tools) => tools ? 'All done.' : [
    { tool: 'patchFile', args: { path: 'src/quick.sql', edits: [{ old_text: '60', new_text: '45' }] } },
    { tool: 'patchFile', args: { path: 'src/quick.sql', edits: [{ old_text: '45', new_text: '30' }] } },
    { tool: 'createFile', args: { path: 'plan.md', content: '# Plan\n' } },
    { tool: 'mkdir', args: { path: 'new' } },
    { tool: 'moveFile', args: { path: 'docs/ideas.md', destination: 'new/thoughts.md' } },
    { tool: 'patchFile', args: { path: 'new/thoughts.md', edits: [{ old_text: 'shopping', new_text: 'SHOPPING' }] } },
    { tool: 'deleteFile', args: { path: 'config.json' } }];
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1 && document.getElementById("agent-select").options.length > 0');
  await p.eval('document.getElementById("agent-select").value="vibe-coders";onAgentChange();window.__yes=setInterval(function(){var b=document.querySelector("#edit-review-bar .review-approve,.patch-actions .review-approve");var m=document.getElementById("permission-modal");if(b)b.click();else if(!m.classList.contains("hidden"))respondPermission(true)},100);document.getElementById("chat-input").value="tidy up";sendChatMessage()');
  await p.until('!window.aiWorking && ' + card, 20000);
  await p.eval('clearInterval(window.__yes)');
  check(t.disk('src/quick.sql').includes('30') && !existsSync(t.path('config.json')) && t.disk('new/thoughts.md').includes('SHOPPING'), 'the run worked');
  same(await p.eval('Array.from(document.querySelectorAll(".changes-card .changed-file")).map(r=>r.innerText.replace(/\\s+/g," ")).join("|")'), 'changed box/src/quick.sql|created box/plan.md|created box/new|moved box/new/thoughts.md (was box/docs/ideas.md)|deleted box/config.json');
  await press(p, 'Show');
  await p.until('!document.getElementById("run-changes-modal").classList.contains("hidden")');
  const diff = await p.eval('document.querySelector("#run-changes-body .diff-view").textContent');
  check(diff.includes('-SELECT title, minutes FROM recipes WHERE minutes < 60;') && diff.includes('+SELECT title, minutes FROM recipes WHERE minutes < 30;') && diff.includes('+# Plan') && diff.includes('-{"name":"recipe-box"'), diff);
  await p.eval('document.getElementById("run-changes-modal").classList.add("hidden")');
  // One file is changed again by the user: it is left alone first
  t.write('src/quick.sql', 'mine now\n');
  await press(p, 'Undo');
  await p.until('document.getElementById("confirm-dialog").open');
  await p.click('#confirm-ok');
  await p.until('document.getElementById("confirm-message").textContent.includes("Left alone") && document.getElementById("confirm-dialog").open');
  same(t.disk('docs/ideas.md') + t.disk('config.json'), old.ideas + old.config);
  check(!existsSync(t.path('new')) && !existsSync(t.path('plan.md')), 'what it made is gone');
  same(t.disk('src/quick.sql'), 'mine now\n');
  await p.click('#confirm-ok');
  // What is there now is put aside on the disk first, and that can take a while
  for (let i = 0; i < 200 && t.disk('src/quick.sql') !== old.sql; i++) await sleep(100);
  same(t.disk('src/quick.sql'), old.sql, 'undone anyway');
  same(await p.eval(card + '.classList.contains("undone")'), true);
  // The model hears of it, and a reload still offers the way back
  t.model.requests.length = 0;
  t.model.reply = () => 'I see.';
  await p.eval('document.getElementById("chat-input").value="and now?";sendChatMessage()');
  await p.until('!window.aiWorking');
  check(t.model.requests.some((r) => JSON.stringify(r.messages).includes('undone all file changes')), 'the model is told');
  await p.goto(t.address('README.md'));
  await sleep(500);
  await p.until(card + ' && ' + card + '.classList.contains("undone")');
  await press(p, 'Put back');
  await p.until('!' + card + '.classList.contains("undone")');
  await sleep(300);
  check(existsSync(t.path('plan.md')) && t.disk('new/thoughts.md').includes('SHOPPING') && !existsSync(t.path('config.json')) && !existsSync(t.path('docs/ideas.md')), 'all back');
});
