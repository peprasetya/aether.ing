import { chmodSync, existsSync, readdirSync, readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { join } from 'node:path';
import { check, same, sleep, test } from './lib.mjs';

// Plays Google: who.email is the account the person picks. who.asked keeps what each visit asked for. With who.wrong it
// answers in that way when Aether asks who has signed in
const google = async (t) =>
{
  const who = { email: '', verified: true, name: 'Test', asked: [], tokens: [] };
  const server = createServer((req, res) =>
  {
    const url = new URL(req.url, 'http://127.0.0.1:' + server.address().port);
    const say = (o) => { res.setHeader('Content-Type', 'application/json'); res.end(JSON.stringify(o)); };
    if (url.pathname === '/configuration') return say({ issuer: url.origin, authorization_endpoint: url.origin + '/choose', token_endpoint: url.origin + '/token', jwks_uri: url.origin + '/keys' });
    if (url.pathname === '/choose')
    {
      who.asked.push(url.searchParams.get('prompt') || '');
      res.statusCode = 302;
      res.setHeader('Location', url.searchParams.get('redirect_uri') + '?code=c' + who.asked.length + '&state=' + url.searchParams.get('state'));
      return res.end();
    }
    if (url.pathname === '/token')
    {
      if (who.wrong) return who.wrong(res);
      const part = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
      const claims = { iss: url.origin, sub: 'account of ' + who.email, email: who.email, email_verified: who.verified, name: who.name };
      const token = part({ alg: 'none' }) + '.' + part(claims) + '.x';
      who.tokens.push(token);
      return say({ access_token: 'access', id_token: token, token_type: 'Bearer' });
    }
    return say({ keys: [] });
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  await t.aether.provider('http://127.0.0.1:' + server.address().port + '/configuration');
  who.stop = () => { server.closeAllConnections(); server.close(); };
  return who;
};
const page = 'document.body.innerText.replace(/\\s+/g, " ")';
const kept = (t) => readdirSync(t.aether.data).filter((f) => f.endsWith('.vibed') && !f.startsWith('aether.')).length;
const lists = (t) => { const s = JSON.parse(readFileSync(join(t.aether.data, 'aether.json'), 'utf8')); return { admins: s.Administrators, allowed: s.AllowedUsers || [] }; };
// The settings, open in an administrator's browser
const settings = async (t, name) =>
{
  const p = await t.open('README.md', { session: await t.aether.login(name, t.files, true), apart: true });
  await p.eval('showSettings()');
  await p.until('document.querySelector("#dialog input[value=addAllowed]")');
  p.say = () => p.eval('(document.querySelector("#dialog .provider-msg")||{}).innerText||""');
  p.add = async (action, address) => { await p.eval('(function(){var f=document.querySelector("#dialog input[value=' + action + ']").form;f.value.value=' + JSON.stringify(address) + ';var m=document.querySelector("#dialog .provider-msg");if(m)m.remove();})()'); await p.click('js:document.querySelector("#dialog input[value=' + action + ']").form.querySelector("button")'); await p.until('document.querySelector("#dialog .provider-msg")'); return p.say(); };
  p.remove = async (address) => { await p.eval('(function(){var m=document.querySelector("#dialog .provider-msg");if(m)m.remove();})()'); await p.click('js:Array.from(document.querySelectorAll("#dialog .settings-list li")).find(function(l){return l.querySelector("span,code").textContent===' + JSON.stringify(address) + '}).querySelector("button")'); };
  return p;
};

test('only the people on the lists can sign in', async (t) =>
{
  const who = await google(t);
  try
  {
    const p = await t.page({ session: 'nobody' });
    await p.goto(t.aether.base);
    await p.until('document.getElementById("logbuttons")');
    const before = kept(t), session = 'document.body.className';
    // As on a phone: the sign-in opens in a tab of its own
    who.email = 'stranger@example.org';
    await p.goto(t.aether.base + '/authopenid?provider=G');
    await p.until(page + '.includes("No access")');
    check((await p.eval(page)).includes('stranger@example.org is not on the list of people who may use this aether.ing'), await p.eval(page));
    same(await p.eval('localStorage.getItem("aetherLoginPing")'), null, 'the page behind is not told of a sign-in');
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'no-access.png'));
    same(kept(t), before, 'nothing is kept of the stranger');
    check(!readFileSync(join(t.aether.data, 'aether.json'), 'utf8').includes('stranger'));
    // The way out: Google asks for the account this time instead of answering with the same one
    same(who.asked.join('|'), '');
    who.email = t.user + '@Example.org';
    who.name = 'Žofie Müller ÿÿÿ';
    await p.click('.btn-primary');
    await p.until('document.getElementById("signed-in").offsetHeight > 0 && ' + page + '.includes("You can close this tab")');
    same(who.asked.join('|'), '|select_account');
    check(/[-_]/.test(who.tokens[1].split('.')[1]), 'a token with the letters only its kind of Base64 has');
    await p.goto(t.aether.base);
    await p.until(page + '.includes("You are signed in as ' + t.user + '@Example.org")');
    // An address the provider has not confirmed may be anybody's, also an administrator's
    const q = await t.page({ session: 'nobody2' });
    who.email = 'admin@example.org';
    who.verified = false;
    await q.goto(t.aether.base + '/authopenid?provider=G');
    await q.until(page + '.includes("admin@example.org has no confirmed email address")');
    await q.goto(t.aether.base);
    await q.until('document.getElementById("logbuttons")');
    same(await q.eval(session), 'logged-out');
  }
  finally { who.stop(); }
});

test('a new server belongs to the first who signs in', async (t) =>
{
  const fresh = await t.newServer();
  const file = () => JSON.parse(readFileSync(join(fresh.data, 'aether.json'), 'utf8'));
  let who;
  try
  {
    const p = await t.page({ session: 'nobody4', apart: true });
    await p.goto(fresh.base);
    await p.until(page + '.includes("Not set up yet")');
    // What the form sends (it shows itself behind https only)
    await p.eval('fetch("/setup",{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:"action=test&ajaxcall=1&clientid=id&secret=secret"}).then(function(r){return r.text()})');
    same(file().Authentication.length, 1);
    who = await google({ aether: fresh });
    // Not with an address that may be anybody's
    who.email = 'First@example.org';
    who.verified = false;
    await p.goto(fresh.base + '/authopenid?provider=G');
    await p.until(page + '.includes("has no confirmed email address")');
    same(file().Administrators, undefined);
    who.verified = true;
    await p.click('.btn-primary');
    await p.until(page + '.includes("You can close this tab")');
    same(file().Administrators.join(), 'First@example.org');
    await p.goto(fresh.base);
    await p.until(page + '.includes("You are signed in as First@example.org")');
    // From now on by invitation only, and the setup is closed
    const q = await t.page({ session: 'nobody5', apart: true });
    who.email = 'second@example.org';
    await q.goto(fresh.base + '/authopenid?provider=G');
    await q.until(page + '.includes("second@example.org is not on the list of people who may use this aether.ing")');
    same(file().Administrators.join(), 'First@example.org');
    await q.eval('fetch("/setup",{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:"action=test&ajaxcall=1&clientid=other&secret=other"}).then(function(r){return r.text()})');
    same(file().Authentication[0].ClientId, 'id');
    const invite = 'fetch("/setting",{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:"ajaxcall=1&action=addAllowed&value=second%40example.org"}).then(function(r){return r.text()})';
    await q.eval(invite);
    same(file().AllowedUsers, undefined, 'nobody invites themselves');
    who.email = 'First@example.org';
    await p.goto(fresh.base + '/authopenid?provider=M');
    await p.until(page + '.includes("You can close this tab")');
    check((await p.eval(invite)).includes('User added to allowed list'));
    who.email = 'second@example.org';
    await q.goto(fresh.base + '/authopenid?provider=M');
    await q.until(page + '.includes("You can close this tab")');
    const own = await q.eval(invite.replace('second', 'third'));
    check(own.includes('settingPanel') && !own.includes('Allowed Users'), own);
    same(file().AllowedUsers.join(), 'second@example.org', 'whoever is allowed is no administrator');
    // The same person, written with other capitals, is the administrator still
    who.email = 'first@example.org';
    const r = await t.page({ session: 'nobody6', apart: true });
    await r.goto(fresh.base + '/authopenid?provider=M');
    await r.until(page + '.includes("You can close this tab")');
    check((await r.eval(invite.replace('second', 'third'))).includes('User added to allowed list'));
    same(file().AllowedUsers.join(), 'second@example.org,third@example.org');
  }
  finally { who?.stop(); fresh.stop(); }
});

test('signing in through the window that opens', async (t) =>
{
  const who = await google(t);
  try
  {
    const p = await t.page({ session: 'nobody3' });
    await p.goto(t.aether.base);
    await p.until('document.getElementById("logbuttons")');
    who.email = 'stranger@example.org';
    await p.click('.button[login=G]');
    await p.until('loginwin && loginwin.document.body && loginwin.document.body.innerText.includes("No access")');
    await sleep(1200);
    check(await p.eval('!loginwin.closed'), 'the reason stays to be read');
    same(await p.eval('document.body.className'), 'logged-out');
    who.email = t.user + '@example.org';
    await p.click('.button[login=G]');
    await p.until(page + '.includes("You are signed in as ' + t.user + '@example.org")');
    await p.until('!loginwin || loginwin.closed');
    same(who.asked.join('|'), '|select_account');
  }
  finally { who.stop(); }
});

// Whatever goes wrong between Aether and Google, nobody is signed in then, and the window must not say so
const WRONG = {
  'an error': (res) => { res.statusCode = 400; res.end('{"error":"invalid_grant"}'); },
  'the line cut': (res) => res.destroy(),
  'nothing': (res) => res.end(),
  'no word of who it is': (res) => res.end('{"access_token":"access"}'),
  'half a token': (res) => res.end('{"id_token":"a.b"}'),
  'a token that is none': (res) => res.end('{"id_token":"a.!!!.c"}'),
  'a page': (res) => res.end('<html>Sorry</html>')
};

test('a sign-in that went wrong does not say "Signed in"', async (t) =>
{
  const who = await google(t);
  try
  {
    const p = await t.page({ session: 'nobody7', apart: true });
    who.email = t.user + '@example.org';
    for (const [name, answer] of Object.entries(WRONG))
    {
      const logged = t.aether.log.length;
      who.wrong = answer;
      await p.goto(t.aether.base + '/authopenid?provider=G');
      await p.until('location.search.includes("code=") && document.readyState === "complete"');
      check((await p.eval(page)).includes('Sign-in failed The sign-in service did not answer as expected. Please try again.'), name + ': ' + await p.eval(page));
      check(!(await p.eval(page)).includes('Signed in'), name);
      check(/WARN|Exception/.test(t.aether.log.slice(logged)), name + ': the reason is in the log, as the page says');
      await sleep(600);
      same(await p.eval('localStorage.getItem("aetherLoginPing")'), null, name + ': the page behind is not told of a sign-in');
      check(await p.eval('fetch("/").then(function(r){return r.text()}).then(function(s){return s.includes("class=\\"logged-out\\"")})'), name + ': nobody is signed in');
    }
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'sign-in-failed.png'));
    // And again, from the page that says so
    who.wrong = null;
    await p.click('.btn-primary');
    await p.until('document.getElementById("signed-in").offsetHeight > 0 && ' + page + '.includes("Signed in You can close this tab")');
    await p.goto(t.aether.base);
    await p.until(page + '.includes("You are signed in as ' + t.user + '@example.org")');
  }
  finally { who.stop(); }
});

test('the window stays open when it went wrong, for the Drive too', async (t) =>
{
  const who = await google(t);
  try
  {
    const p = await t.page({ session: 'nobody8', apart: true }), inWindow = 'loginwin.document.body.innerText.replace(/\\s+/g, " ")';
    await p.goto(t.aether.base);
    await p.until('document.getElementById("logbuttons")');
    who.email = t.user + '@example.org';
    who.wrong = WRONG['nothing'];
    await p.click('.button[login=G]');
    await p.until('loginwin && loginwin.document.body && ' + inWindow + '.includes("Sign-in failed")');
    await sleep(1200);
    check(await p.eval('!loginwin.closed'), 'what it says stays to be read');
    same(await p.eval('document.body.className'), 'logged-out');
    who.wrong = null;
    await p.eval('loginwin.document.querySelector(".btn-primary").click()');
    await p.until(page + '.includes("You are signed in as ' + t.user + '@example.org")');
    await p.until('!loginwin || loginwin.closed');
    // The second step: they are signed in already, so it is not the sign-in that failed
    who.wrong = WRONG['nothing'];
    await p.click('.button[login=GD]');
    await p.until('loginwin && loginwin.document.body && ' + inWindow + '.includes("Google Drive is not connected Google did not answer as expected.")');
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'behind-the-window.png'));
    who.wrong = null;
    await p.eval('loginwin.document.querySelector(".btn-primary").click()');
    await p.until('!loginwin || loginwin.closed');
    same(who.asked.join('|'), '||consent|consent', 'the permission is asked for again, not the sign-in');
    await p.until(page + '.includes("You are signed in as ' + t.user + '@example.org")');
  }
  finally { who.stop(); }
});

test('an administrator taken off the list has no rights left, without signing in again', async (t) =>
{
  const name = 'deputy' + t.user, address = name + '@example.org', only = 'Only an administrator can change these settings.';
  await t.aether.login(name, t.files);
  const q = await settings(t, name), p = await settings(t, 'head' + t.user);
  const dialog = 'document.getElementById("settingPanel").innerText';
  const said = (text) => '(document.querySelector("#dialog .provider-msg")||{}).innerText === "' + text + '"';
  // Their page is open, with the settings on it and the load of the server
  const watched = existsSync('/proc/stat');
  if (watched)
  {
    await q.eval('toggleMonitor()');
    // Its answer is the whole dialog: it has to be there before they are taken off the list
    await q.until(said('Monitoring started') + ' && document.querySelector("#hw-monitor .hw-section")');
  }
  await p.remove(address);
  await p.until(said('Admin removed'));
  check(!lists(t).admins.includes(address) && lists(t).allowed.includes(address), 'an allowed user from now on');
  await q.until('document.getElementById("hw-monitor").innerHTML === ""');
  // The log says when it began and ended, but not the id that would let its reader into their login
  const told = () => t.aether.log.split('\n').slice(0, -1).filter((l) => l.startsWith('MonitorWorker: '));
  for (let i = 0; i < 50 && watched && told().length < 2; i++) await sleep(100);
  check(!watched || told().length > 1, 'nothing in the log');
  check(!told().some((l) => /[0-9a-f]{9}/.test(l)), 'a whole session id in the log');
  // The form that is still there does nothing
  await q.eval('(function(){var f=document.querySelector("#dialog input[value=addAdmin]").form;f.value.value="' + address + '";})()');
  await q.click('js:document.querySelector("#dialog input[value=addAdmin]").form.querySelector("button")');
  await q.until(dialog + '.includes("' + only + '")');
  check(!(await q.eval(dialog)).includes('Allowed Users'), await q.eval(dialog));
  check(!lists(t).admins.includes(address), 'nobody makes themselves an administrator');
  if (process.env.SHOTS) await q.shot(join(process.env.SHOTS, 'no-administrator.png'));
  // They go on working
  same(await q.eval('ws.readyState'), 1);
  await q.eval('document.getElementById("dialog").close();makeRequest("menu","",false)');
  await q.until('!document.getElementById("profile-dropdown").textContent.includes("Settings")');
  check(await q.eval('document.querySelectorAll("#menu li").length > 0'));
  // The other way round it counts at once too
  same(await p.add('addAdmin', address), 'Admin added');
  await q.eval('showSettings()');
  await q.until('document.querySelector("#dialog input[value=addAllowed]")');
  // Taking off the own address
  await q.remove(address);
  await q.until(said('Admin removed') + ' && ' + dialog + '.includes("' + only + '")');
  check(!lists(t).admins.includes(address));
  check(await q.eval('!document.getElementById("logbuttons")'), 'signed in still');
});

test('taking somebody off the list signs them out at once', async (t) =>
{
  t.model.reply = (a, tools) => tools ? 'Written.' : { tool: 'writeFile', args: { path: 'late.md', content: 'late' } };
  const p = await t.open('README.md');
  await p.until('ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0');
  await p.eval('window.firstSocket=ws;document.getElementById("agent-select").value="vibe-coders";onAgentChange();document.getElementById("chat-input").value="write it";sendChatMessage()');
  await p.until('document.querySelector(".patch-block .review-approve")');
  const boss = await settings(t, 'boss' + t.user);
  check(lists(t).allowed.includes(t.user + '@example.org'));
  await boss.remove(t.user + '@example.org');
  await boss.until('(document.querySelector("#dialog .provider-msg")||{}).innerText === "User removed from allowed list"');
  await p.until('firstSocket.readyState === 3', 3000);
  check(!lists(t).allowed.includes(t.user + '@example.org'));
  // The page is told at its next request, whatever it is
  await p.eval('makeRequest("menu","",false)');
  await p.until('document.getElementById("logbuttons")');
  const old = await fetch(t.aether.base, { headers: { Cookie: 'aether_session=' + t.session } });
  check((await old.text()).includes('class="logged-out"'), 'the login of before is worth nothing');
  check(!/AgentWorker.*Exception/.test(t.aether.log));
  // Allowed again: the AI did not go on meanwhile, and the file was never written
  const again = await t.open('README.md', { session: await t.aether.login(t.user, t.files) });
  await again.until('typeof runList !== "undefined" && runList.some(r=>r.objective === "write it")');
  same(await again.eval('runList.find(r=>r.objective === "write it").state'), 'CANCELLED');
  check(!readdirSync(t.path('.')).includes('late.md'));
});

test('the lists in the settings', async (t) =>
{
  const me = 'chief' + t.user, before = lists(t).admins.slice();
  const p = await settings(t, me);
  check((await p.eval('document.getElementById("settingPanel").innerText')).includes('Only the people on this list and the administrators can sign in.'));
  same(await p.add('addAllowed', '  New.Friend@example.org '), 'User added to allowed list');
  check(lists(t).allowed.includes('New.Friend@example.org'), 'without the spaces around it');
  same(await p.add('addAllowed', 'new.friend@example.org'), 'new.friend@example.org is on the list already');
  same(await p.add('addAllowed', 'one@example.org, two@example.org'), 'Please enter one email address');
  same(await p.add('addAllowed', 'friend'), 'Please enter one email address');
  same(await p.add('addAdmin', 'friend'), 'Please enter one email address');
  same(await p.add('addAdmin', me.toUpperCase() + '@example.org'), me.toUpperCase() + '@example.org is on the list already');
  // On a phone a long address must leave its button within reach
  await p.size(390, 780, true);
  same(await p.add('addAllowed', 'somebody.with.a.long.name@a-rather-long-company-name.example.org'), 'User added to allowed list');
  check(await p.eval('(function(){var d=document.getElementById("settingPanel").getBoundingClientRect();return Array.from(document.querySelectorAll("#dialog .settings-list .remove-btn")).every(function(b){var r=b.getBoundingClientRect();return r.width>40&&r.right<=d.right})})()'), 'every Remove button is inside the dialog');
  await p.remove('somebody.with.a.long.name@a-rather-long-company-name.example.org');
  await p.until('(document.querySelector("#dialog .provider-msg")||{}).innerText === "User removed from allowed list"');
  await p.size(1440, 900);
  if (process.env.SHOTS) { await p.eval('document.querySelector("#dialog input[value=addAllowed]").form.scrollIntoView({block:"center"})'); await p.shot(join(process.env.SHOTS, 'allowed-users.png')); }
  await p.remove('New.Friend@example.org');
  await p.until('(document.querySelector("#dialog .provider-msg")||{}).innerText === "User removed from allowed list"');
  same(lists(t).allowed.filter((a) => /friend/i.test(a)).length, 0);
  // Somebody has to be the administrator: else the next to sign in would be, whoever it is
  for (const other of before)
  {
    await p.remove(other);
    await p.until('(document.querySelector("#dialog .provider-msg")||{}).innerText === "Admin removed"');
  }
  await p.remove(me + '@example.org');
  await p.until('(document.querySelector("#dialog .provider-msg")||{}).innerText === "Cannot remove the last administrator"');
  same(lists(t).admins.join(), me + '@example.org');
  for (const other of before) same(await p.add('addAdmin', other), 'Admin added');
  // Taking off the own address leads to the sign-in page, without an error on the way
  const logged = t.aether.log.length;
  await p.remove(me + '@example.org');
  await p.until('document.getElementById("logbuttons")');
  check(await p.eval('!document.getElementById("dialog").open'), 'the settings do not stay open over it');
  check(!t.aether.log.slice(logged).includes('Exception'), t.aether.log.slice(logged));
  same(lists(t).admins.join(), before.join());
  if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'own-address-removed.png'));
});

test('settings that cannot be saved say so, and nothing changes', async (t) =>
{
  // The administrator of the computer may write everything
  if (process.getuid && process.getuid() === 0) return;
  const file = join(t.aether.data, 'aether.json'), friend = t.user + '@example.org', spare = 'Spare \u2014 http://127.0.0.1:9';
  const p = await settings(t, 'chair' + t.user), q = await t.open('README.md');
  const send = async (action, fields) =>
  {
    await p.eval('(function(){var m=document.querySelector("#dialog .provider-msg");if(m)m.remove();var f=document.querySelector("#dialog input[value=' + action + ']").form,v=' + JSON.stringify(fields) + ';Object.keys(v).forEach(function(k){f[k].value=v[k]})})()');
    await p.click('js:document.querySelector("#dialog input[value=' + action + ']").form.querySelector("button")');
    await p.until('document.querySelector("#dialog .provider-msg")');
    return p.say();
  };
  const remove = async (item) => { await p.remove(item); await p.until('document.querySelector("#dialog .provider-msg")'); return p.say(); };
  const shown = () => p.eval('JSON.stringify([Array.from(document.querySelectorAll("#dialog .settings-list li")).map(function(l){return l.querySelector("span,code").textContent}),["internalmodel","searchprovider","searchkey","dropboxkey"].map(function(n){return document.getElementById(n).value})])');
  same(await send('addLlmProvider', { llmname: 'Spare', llmurl: 'http://127.0.0.1:9' }), 'LLM provider added');
  same(await send('addFilter', { value: '^spare$' }), 'Model filter added');
  const before = await shown(), stored = readFileSync(file, 'utf8');
  check([friend, 'admin@example.org', spare, '^spare$'].every((item) => JSON.parse(before)[0].includes(item)), before);
  const failed = 'Error saving the settings: the server cannot write aether.json (no permission). Nothing was changed.';
  chmodSync(file, 0o444);
  try
  {
    const late = { addAllowed: { value: 'late@example.org' }, addAdmin: { value: 'late@example.org' }, addLlmProvider: { llmname: 'Late', llmurl: 'http://127.0.0.1:9' }, saveConfig: { searchkey: 'late', searchprovider: 'tavily' }, saveDropbox: { dropboxkey: 'late', dropboxsecret: 'late' }, addFilter: { value: '^late$' } };
    for (const [action, fields] of Object.entries(late))
    {
      same(await send(action, fields), failed, action);
      same(await shown(), before, 'shown after ' + action);
    }
    check(await p.eval('document.querySelector("#dialog .provider-msg").classList.contains("error")'));
    // That was the last form, and the top of the dialog is out of sight: the notification above it says so too, for longer
    // than one that something was done
    const seen = '(function(){var n=Array.from(document.querySelectorAll(".notification:not(.fade-out)")).pop(),r=n&&n.getBoundingClientRect();return !!n&&n.textContent===' + JSON.stringify(failed) + '&&n.parentNode.matches(":popover-open")&&r.left>=0&&r.top>=0&&r.right<=innerWidth&&r.bottom<=innerHeight})()';
    await sleep(3500);
    check(await p.eval(seen), 'nobody sees that it was not saved');
    if (process.env.SHOTS) await p.shot(join(process.env.SHOTS, 'not-saved.png'));
    await p.size(390, 780, true);
    await p.eval('document.getElementById("notification-container").replaceChildren()');
    same(await send('addFilter', { value: '^late$' }), failed);
    await p.until(seen);
    if (process.env.SHOTS) { await sleep(400); await p.shot(join(process.env.SHOTS, 'not-saved-phone.png')); }
    await p.size(1440, 900);
    for (const item of [friend, 'admin@example.org', spare, '^spare$'])
    {
      same(await remove(item), failed, 'removing ' + item);
      same(await shown(), before, 'shown after removing ' + item);
    }
    same(readFileSync(file, 'utf8'), stored);
    // Who is on the list still is signed in still
    await q.eval('makeRequest("menu","",false)');
    await sleep(300);
    check(await q.eval('ws.readyState === 1 && !document.getElementById("logbuttons")'), 'signed out, but on the list');
  }
  finally { chmodSync(file, 0o644); }
  // The same again, when it can be saved
  same(await send('addAllowed', { value: 'late@example.org' }), 'User added to allowed list');
  check(lists(t).allowed.includes('late@example.org'));
  same(await remove('late@example.org'), 'User removed from allowed list');
  same(await remove(spare), 'LLM provider removed');
  same(await remove('^spare$'), 'Model filter removed');
  check(!/late|spare/i.test(readFileSync(file, 'utf8')), readFileSync(file, 'utf8'));
});
