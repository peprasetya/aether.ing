import { chmodSync } from 'node:fs';
import { createServer } from 'node:http';
import { join } from 'node:path';
import { check, same, test } from './lib.mjs';

// One of the dialogs with the user's own settings: what it says, what is on its list, how it is filled in and sent
const dialog = (p) =>
{
  const quiet = 'var m=document.querySelector("#dialog .provider-msg");if(m)m.remove();', d = {};
  d.said = () => p.eval('document.querySelector("#dialog .provider-msg").innerText');
  d.rows = () => p.eval('Array.from(document.querySelectorAll("#dialog .settings-list li")).map(function(l){return (l.querySelector("b")||l.querySelector("span")).textContent.trim().split(/ [\u2014\u00b7]/)[0]}).join(", ")');
  d.open = async (what) => { await p.eval('showDialog("' + what + '","")'); await p.until('document.querySelector("#dialog form.formtable")'); await p.eval('(function(){' + quiet + '})()'); };
  d.send = async (fields) => { await p.eval('(function(){' + quiet + 'var f=document.querySelector("#dialog input[name=action][value^=add]").form,v=' + JSON.stringify(fields) + ';Object.keys(v).forEach(function(k){f.elements[k].value=v[k]})})()'); await p.click('js:document.querySelector("#dialog input[name=action][value^=add]").form.querySelector("button[type=submit]")'); await p.until('document.querySelector("#dialog .provider-msg")'); return d.said(); };
  d.press = async (button) => { await p.eval('(function(){' + quiet + '})()'); await p.click('js:Array.from(document.querySelectorAll("#dialog .settings-list button")).find(function(b){return b.textContent==="' + button + '"})'); };
  return d;
};

// The user's own settings lie in their Google Drive, and that can say no: what it did not take is not there then, and what
// it did not let go still is. Neither in the lists, nor for the AI and the scheduler, nor stored later with something else
test('the own settings show what is stored, not what could not be', async (t) =>
{
  // Only an administrator may add a server of this computer
  const name = 'chair' + t.user, session = await t.aether.login(name, t.files, true);
  await t.aether.drive(name, 'open');
  const p = await t.open('README.md', { session, apart: true });
  await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
  const { said, rows, open, send, press } = dialog(p);
  const server = (mcpname) => ({ mcpname, mcpurl: 'http://127.0.0.1:9/' + mcpname }), storage = (providername) => ({ providername, sshhost: '127.0.0.1', sshport: '9', sshuser: 'me' });
  const no = 'The settings could not be stored';

  // Before there is a key, none is offered to be installed on servers
  await t.aether.drive(name, 'full');
  await open('provider');
  same(await send(storage('early')), 'Error adding provider: ' + no);
  same(await rows(), 'No providers yet.');
  check(!await p.eval('!!document.getElementById("aether-pubkey")'), 'a key that is not stored');

  await t.aether.drive(name, 'open');
  check((await send(storage('box'))).startsWith('Provider added.'), await said());
  const key = await p.eval('document.getElementById("aether-pubkey").value');
  await open('mcp');
  check((await send(server('docs'))).startsWith('Server saved, but it does not answer yet'), await said());
  await open('schedule');
  same(await send({ name: 'Early', prompt: 'early job' }), 'Schedule added');
  const stored = JSON.stringify(await t.aether.settings(name));

  await t.aether.drive(name, 'full');
  same(await send({ name: 'Late', prompt: 'late job' }), 'Error: ' + no);
  same(await rows(), 'Early');
  for (const button of ['Switch off', 'Remove'])
  {
    await press(button);
    await p.until('document.querySelector("#dialog .provider-msg.error")');
    same(await said(), 'Error: ' + no, button);
    check(/Early · box\s+daily at 07:00 · next: /.test(await p.eval('document.querySelector(".schedule-row").innerText')), button + ': ' + await p.eval('document.querySelector(".schedule-row").innerText'));
  }
  await open('provider');
  same(await send(storage('late')), 'Error adding provider: ' + no);
  same(await rows(), 'ssh box');
  await press('Remove');
  await p.until('document.querySelector("#dialog .provider-msg.error")');
  same(await said(), 'Error removing provider: ' + no);
  same(await rows(), 'ssh box');
  same(await p.eval('document.getElementById("aether-pubkey").value'), key);
  await open('mcp');
  same(await send(server('late')), 'Not added: ' + no);
  same(await rows(), 'docs');
  same(await p.eval('document.getElementById("mcpname").value + " " + document.getElementById("mcpurl").value'), 'late http://127.0.0.1:9/late', 'what was entered');
  if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'mcp-not-added.png'));
  await press('Remove');
  await p.until('document.querySelector("#dialog .provider-msg.error")');
  same(await said(), 'Not removed: ' + no);
  same(await rows(), 'docs');
  await open('mcp');
  same(await rows(), 'docs', 'when the dialog is opened again');
  same(JSON.stringify(await t.aether.settings(name)), stored);
  same(await t.aether.wake(), '1', 'only the schedule that is stored runs');

  // The next thing that can be stored does not bring any of it along
  await t.aether.drive(name, 'open');
  check((await send(server('more'))).startsWith('Server saved, but it does not answer yet'), await said());
  const now = await t.aether.settings(name);
  same([now.mcpServers, now.providers, now.schedules].map((l) => l.map((x) => x.name).join()).join(' / '), 'docs,more / box / Early');
  check(now.schedules[0].enabled && now.sshKey.publicKey === key, JSON.stringify(now));
  await press('Remove');
  await p.until('document.querySelector("#dialog .provider-msg.ok")');
  same((await t.aether.settings(name)).mcpServers.map((x) => x.name).join(), 'more');
  await open('schedule');
  await press('Remove');
  await p.until('!document.querySelector("#dialog .schedule-row")');
  same((await t.aether.settings(name)).schedules.length, 0);
  same(await t.aether.wake(), '0', 'no schedule is left');
});

// Plays Dropbox, for somebody who allows everything at once
const dropbox = async (t) =>
{
  const server = createServer((req, res) =>
  {
    const url = new URL(req.url, 'http://127.0.0.1'), say = (o) => { res.setHeader('Content-Type', 'application/json'); res.end(JSON.stringify(o)); };
    if (url.pathname === '/oauth2/token') return say({ access_token: 'for an hour', refresh_token: 'lasting', expires_in: 3600 });
    if (url.pathname === '/2/users/get_current_account') return say({ email: 'me@box.example.org' });
    if (url.pathname !== '/oauth2/authorize') return say({ entries: [], has_more: false, cursor: '' });
    res.statusCode = 302;
    res.setHeader('Location', url.searchParams.get('redirect_uri') + '?code=yes&state=' + url.searchParams.get('state'));
    res.end();
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  await t.aether.dropbox('http://127.0.0.1:' + server.address().port);
  return { stop: async () => { await t.aether.dropbox('off'); server.closeAllConnections(); server.close(); } };
};

// An access token lies in an encrypted file of the server, the entry it belongs to in the user's Drive. Both are stored, or
// neither is: otherwise the list shows something that does not work any more after the server's next start
test('an access token counts when it is stored, like the entry it belongs to', async (t) =>
{
  // The administrator of the computer may write everything
  if (process.getuid && process.getuid() === 0) return;
  const name = 'chair' + t.user, session = await t.aether.login(name, t.files, true);
  await t.aether.drive(name, 'open');
  const box = await dropbox(t), p = await t.open('README.md', { session, apart: true }), { said, rows, open, send, press } = dialog(p);
  const tokens = async () => { const kept = await t.aether.tokens('test|' + name); return JSON.stringify([kept.mcpTokens || {}, kept.dropboxTokens || {}]); };
  const server = (mcpname, mcptoken, where = mcpname) => ({ mcpname, mcptoken, mcpurl: 'http://127.0.0.1:9/' + where });
  const no = 'the server cannot write the file with the access tokens (no permission)', first = '[{"docs":"first"},{}]';
  // To Dropbox and back: the page the person comes back to says how it went
  const connect = async () =>
  {
    await open('provider');
    await p.eval('window.pageBefore=true');
    await p.click('#dialog form[action="/authdropbox"] button');
    await p.until('!window.pageBefore && document.querySelector(".notification")');
    await p.until('ws && ws.readyState === 1 && openDoc && document.getElementById("model-select").options.length > 0');
    return p.eval('Array.from(document.querySelectorAll(".notification")).map(function(n){return n.textContent}).join(" / ")');
  };
  // What the administrator finds in the log
  const warnings = () => t.aether.log.split('\n').filter((l) => /^WARN: access tokens could not be stored: \S*AccessDeniedException/.test(l)).length, warned = warnings();
  try
  {
    await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
    await open('mcp');
    check((await send(server('docs', 'first'))).startsWith('Server saved, but it does not answer yet'), await said());
    same(await tokens(), first, 'stored at once, not only when the last login ends');

    chmodSync(t.aether.data, 0o555);
    const before = JSON.stringify(await t.aether.settings(name)), row = () => p.eval('document.querySelector("#dialog .settings-list span").textContent');
    for (const late of [server('late', 'second'), server('docs', 'second', 'elsewhere'), server('docs', '', 'elsewhere')])
    {
      same(await send(late), 'Not added: ' + no, JSON.stringify(late));
      check(/^docs \u2014 http:\/\/127\.0\.0\.1:9\/docs \(token set\) /.test(await row()), JSON.stringify(late) + ': ' + await row());
      same(await rows(), 'docs', JSON.stringify(late));
      same(await p.eval('document.getElementById("mcpname").value + " " + document.getElementById("mcpurl").value'), late.mcpname + ' ' + late.mcpurl, 'what was entered');
    }
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'mcp-token-not-stored.png'));
    await press('Remove');
    await p.until('document.querySelector("#dialog .provider-msg.error")');
    same(await said(), 'Not removed: ' + no);
    same(await rows(), 'docs');
    same(await connect(), 'Dropbox was not connected: ' + no + '.');
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'dropbox-not-connected.png'));
    await open('provider');
    same(await rows(), 'No providers yet.');
    same(JSON.stringify(await t.aether.settings(name)), before, 'the Drive has none of it');
    same(await tokens(), first);
    // A server without a token needs nothing of that file
    await open('mcp');
    check((await send(server('plain', ''))).startsWith('Server saved, but it does not answer yet'), await said());

    // The other way round: the file could be written, but the Drive takes nothing
    chmodSync(t.aether.data, 0o755);
    await t.aether.drive(name, 'full');
    for (const late of [server('late', 'second'), server('docs', 'second'), server('docs', '')])
    {
      same(await send(late), 'Not added: The settings could not be stored', JSON.stringify(late));
      same(await tokens(), first, JSON.stringify(late));
    }
    same(await connect(), 'Dropbox was not connected: The settings could not be stored.');
    same(await tokens(), first);

    await t.aether.drive(name, 'open');
    same(await connect(), 'Dropbox "Dropbox" is connected (me@box.example.org).');
    same(await tokens(), '[{"docs":"first"},{"Dropbox":"lasting"}]', 'stored at once');
    chmodSync(t.aether.data, 0o555);
    await open('provider');
    await press('Remove');
    await p.until('document.querySelector("#dialog .provider-msg.error")');
    same(await said(), 'Error removing provider: ' + no);
    same(await rows(), 'dropbox Dropbox');
    check(!(await p.eval('document.querySelector("#dialog .settings-list").innerText')).includes('not connected'), 'it can be used still');
    chmodSync(t.aether.data, 0o755);
    await press('Remove');
    await p.until('document.querySelector("#dialog .provider-msg.ok")');
    same(await rows(), 'No providers yet.');
    await open('mcp');
    check((await send(server('docs', 'second', 'elsewhere'))).startsWith('Server saved, but it does not answer yet'), await said());
    same(await tokens(), '[{"docs":"second"},{}]');
    check((await send(server('docs', '', 'elsewhere'))).startsWith('Server saved, but it does not answer yet'), await said());
    same(await tokens(), '[{},{}]', 'a server that needs none any more');
    same(warnings() - warned, 6, 'a line in the log for each time');
  }
  finally
  {
    chmodSync(t.aether.data, 0o755);
    await box.stop();
  }
});
