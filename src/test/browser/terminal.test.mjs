import { execFileSync, spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir, userInfo } from 'node:os';
import { join } from 'node:path';
import { check, same, sleep, test } from './lib.mjs';

const SSHD = '/usr/sbin/sshd', SFTP = ['/usr/libexec/openssh/sftp-server', '/usr/lib/openssh/sftp-server', '/usr/lib/ssh/sftp-server'].find(existsSync);

// A server of the user's own, for the test alone: this computer, another port, its own keys, and a shell without a history
const sshServer = async () =>
{
  const dir = mkdtempSync(join(tmpdir(), 'aether-sshd-')), keys = join(dir, 'keys');
  const port = await new Promise((ok) => { const s = createServer(); s.listen(0, '127.0.0.1', () => { const n = s.address().port; s.close(() => ok(n)); }); });
  execFileSync('ssh-keygen', ['-q', '-t', 'ed25519', '-N', '', '-f', join(dir, 'host')]);
  writeFileSync(keys, '', { mode: 0o600 });
  writeFileSync(join(dir, 'shell'), '#!/bin/bash\nexport HISTFILE=/dev/null\nif [ -z "$SSH_ORIGINAL_COMMAND" ]; then exec bash --norc --noprofile -i; fi\nif [ "$SSH_ORIGINAL_COMMAND" = ' + SFTP + ' ]; then exec ' + SFTP + '; fi\nexec bash --norc --noprofile -c "$SSH_ORIGINAL_COMMAND"\n', { mode: 0o700 });
  writeFileSync(join(dir, 'config'), ['ListenAddress 127.0.0.1', 'Port ' + port, 'HostKey ' + join(dir, 'host'), 'AuthorizedKeysFile ' + keys, 'PasswordAuthentication no', 'KbdInteractiveAuthentication no', 'UsePAM no', 'StrictModes no', 'PidFile none', 'Subsystem sftp ' + SFTP, 'ForceCommand ' + join(dir, 'shell'), ''].join('\n'));
  const sshd = spawn(SSHD, ['-f', join(dir, 'config'), '-D', '-e'], { stdio: 'ignore' });
  return { port, allow: (key) => writeFileSync(keys, key + '\n', { mode: 0o600 }), stop: () => { sshd.kill(); rmSync(dir, { recursive: true, force: true }); } };
};

test('a terminal ends with the login', async (t) =>
{
  if (!existsSync(SSHD) || !SFTP) return;
  const box = await sshServer(), name = 'chair' + t.user;
  const alive = (pid) => { try { process.kill(pid, 0); return true; } catch (e) { return false; } };
  const gone = async (pid) => { for (let i = 0; i < 50 && alive(pid); i++) await sleep(100); return !alive(pid); };
  const send = (p, text) => p.eval('termWs.send(JSON.stringify({type:"data",data:b64FromText(' + JSON.stringify(text + '\n') + ')}))');
  // Opens the terminal of the project and returns the shell's process id
  const terminal = async (p, file) =>
  {
    await p.eval('toggleTerminal()');
    await p.until('term && termWs && termBootSeen', 20000);
    await send(p, 'echo $$ > ' + t.path(file));
    for (let i = 0; i < 50 && !(existsSync(t.path(file)) && readFileSync(t.path(file), 'utf8').trim()); i++) await sleep(100);
    const pid = Number(readFileSync(t.path(file), 'utf8'));
    check(pid > 1 && alive(pid), file);
    return pid;
  };
  const project = async (session) =>
  {
    const p = await t.page({ session, apart: true });
    await p.goto(t.aether.base + '/tree/SSH%20box/box');
    await p.until('window.workingDir === "SSH box/box" && ws && ws.readyState === 1 && document.querySelectorAll("#menu li").length > 0');
    return p;
  };
  const text = '(function(){var b=term.buffer.active,s="";for(var i=0;i<b.length;i++)s+=b.getLine(i).translateToString(true)+"\\n";return s})()';
  try
  {
    const session = await t.aether.login(name, t.files, true);
    await t.aether.drive(name, 'open');
    const setup = await t.open('README.md', { session, apart: true });
    await setup.eval('showDialog("provider","")');
    await setup.until('document.querySelector("#dialog input[name=providername]")');
    await setup.eval('(function(){var f=document.querySelector("#dialog input[name=providername]").form,v=' + JSON.stringify({ providername: 'box', sshhost: '127.0.0.1', sshport: String(box.port), sshuser: userInfo().username, sshroot: t.files }) + ';Object.keys(v).forEach(function(k){f.elements[k].value=v[k]})})()');
    await setup.click('js:document.querySelector("#dialog input[name=providername]").form.querySelector("button[type=submit]")');
    await setup.until('document.getElementById("aether-pubkey")');
    box.allow(await setup.eval('document.getElementById("aether-pubkey").value'));

    // Signed out in another tab: the server ends the shell, whatever this page does
    const p = await project(session), first = await terminal(p, 'first.pid');
    await setup.eval('document.getElementById("dialog").close();logout()');
    await setup.until('document.getElementById("logbuttons")');
    check(await gone(first), 'the shell goes on after signing out in another tab');
    // This page says so, until its next request brings it to the sign-in page
    await p.until('!termWs && (!term || ' + text + '.includes("[session ended]"))');

    // Signed out in the tab with the terminal: nothing of it is left on the page
    const again = await t.aether.login(name, t.files, true), q = await project(again), second = await terminal(q, 'second.pid');
    await send(q, 'echo my-secret-output');
    await q.until(text + '.includes("my-secret-output")');
    await sleep(300);
    await q.eval('attachTerminalContext()');
    await q.eval('logout()');
    await q.until('document.getElementById("logbuttons")');
    check(await gone(second), 'the shell goes on after signing out');
    const left = '[term,termWs,pendingTerminalOutput,termCurSeg].some(Boolean) || termSegments.length > 0 || document.getElementById("terminal").classList.contains("open") || document.getElementById("term-body").childNodes.length > 0 || document.body.textContent.includes("my-secret-output")';
    check(!await q.eval(left), 'something of the terminal is left');
    if (process.env.SHOTS) { await sleep(400); await q.shot(join(process.env.SHOTS, 'terminal-signed-out.png')); }

    // Somebody else on the same page, without a reload
    await q.cookie(await t.aether.login('second' + t.user, t.files), t.aether.base);
    await q.eval('history.replaceState(null,"","/");clearPanel(false);initAppState()');
    await q.until('document.querySelectorAll("#menu li").length > 0 && ws && ws.readyState === 1');
    check(!await q.eval(left), 'the next one has something of it');
    await q.eval('toggleTerminal()');
    check(!await q.eval('document.getElementById("terminal").classList.contains("open")'));

    // And the first one again: a terminal can be opened as before
    await q.cookie(await t.aether.login(name, t.files, true), t.aether.base);
    await q.eval('clearSessionState();history.replaceState(null,"","/tree/SSH%20box/box");initAppState()');
    await q.until('window.workingDir === "SSH box/box" && ws && ws.readyState === 1');
    const third = await terminal(q, 'third.pid');
    check(!(await q.eval(text)).includes('my-secret-output'));
    same(await q.eval('document.querySelectorAll("#term-body .xterm").length'), 1);
    await q.eval('logout()');
    check(await gone(third));
  }
  finally { box.stop(); }
});

// The project of the SSH server, open in a page of its own
const sshProject = async (t, box, name) =>
{
  const session = await t.aether.login(name, t.files, true);
  await t.aether.drive(name, 'open');
  const p = await t.open('README.md', { session, apart: true });
  await p.eval('showDialog("provider","")');
  await p.until('document.querySelector("#dialog input[name=providername]")');
  await p.eval('(function(){var f=document.querySelector("#dialog input[name=providername]").form,v=' + JSON.stringify({ providername: 'box', sshhost: '127.0.0.1', sshport: String(box.port), sshuser: userInfo().username, sshroot: t.files }) + ';Object.keys(v).forEach(function(k){f.elements[k].value=v[k]})})()');
  await p.click('js:document.querySelector("#dialog input[name=providername]").form.querySelector("button[type=submit]")');
  await p.until('document.getElementById("aether-pubkey")');
  box.allow(await p.eval('document.getElementById("aether-pubkey").value'));
  await p.goto(t.aether.base + '/tree/SSH%20box/box');
  await p.until('window.workingDir === "SSH box/box" && ws && ws.readyState === 1 && document.querySelectorAll("#menu li").length > 0');
  return p;
};

test('the verify command of a project runs only when it is allowed', async (t) =>
{
  if (!existsSync(SSHD) || !SFTP) return;
  const box = await sshServer();
  try
  {
    const p = await sshProject(t, box, 'verify' + t.user), ran = t.path('ran.txt');
    const ask = (agent, text) => p.eval('document.getElementById("agent-select").value=' + JSON.stringify(agent) + ';onAgentChange();document.getElementById("chat-input").value=' + JSON.stringify(text) + ';sendChatMessage()');
    const asked = '!document.getElementById("permission-modal").classList.contains("hidden")', history = 'document.getElementById("chat-history").innerText', answers = () => t.model.requests.at(-1).messages.filter((m) => m.role === 'tool').map((m) => m.content).join('\n');
    const finish = { tool: 'finish', args: { summary: 'All of it.' } };

    // The AI writes the command itself, which this agent may do without a question, and ends its work
    t.write('AGENTS.md', '# Box\n');
    t.model.reply = (a, done) => [{ tool: 'patchFile', args: { path: 'AGENTS.md', edits: [{ old_text: '# Box', new_text: '# Box\nVerify: echo ran >> ran.txt' }] } }, finish, finish, 'It is finished.'][done];
    await ask('task-manager', 'do it');
    await p.until(asked);
    const card = await p.eval('document.getElementById("permission-modal").innerText');
    check(card.includes('echo ran >> ran.txt') && card.includes('AGENTS.md'), card);
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'verify-question.png'));
    await sleep(500);
    check(!existsSync(ran), 'it ran before anybody answered');

    // No, and why: the AI hears it, and is asked about again when it tries once more
    await p.eval('document.getElementById("permission-reason").value="use the tests";respondPermission(false)');
    await p.until(asked);
    check(!existsSync(ran), 'it ran although it was refused');
    check(answers().includes('STOP GATE FAILED') && answers().includes('use the tests'), answers());
    await p.eval('respondPermission(true)');
    await p.until(history + '.includes("It is finished.") && !window.aiWorking');
    same(readFileSync(ran, 'utf8'), 'ran\n');

    // A plain no: the work can end, and it says that nothing was checked
    t.model.reply = (a, done) => [finish, 'Finished without it.'][done];
    await ask('task-manager', 'and again');
    await p.until(asked);
    await p.eval('respondPermission(false)');
    await p.until(history + '.includes("Finished without it.") && !window.aiWorking');
    check((await p.eval(history)).includes('Not run: the user did not allow'), await p.eval(history));
    same(readFileSync(ran, 'utf8'), 'ran\n', 'it ran although it was refused');

    // An agent that has no such tools gets neither the command nor the check that would run it
    t.model.reply = (a, done) => [finish, { tool: 'runCommand', args: { command: 'echo ran >> ran.txt' } }, 'I cannot do that.'][done];
    await ask('general', 'hello');
    await p.until(history + '.includes("I cannot do that.") && !window.aiWorking');
    check(answers().includes('You have no tool "finish"') && answers().includes('You have no tool "runCommand"'), answers());
    check(!await p.eval(asked));
    same(readFileSync(ran, 'utf8'), 'ran\n');
  }
  finally { box.stop(); }
});
