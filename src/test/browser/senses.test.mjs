import { readdirSync } from 'node:fs';
import { check, same, sleep, test } from './lib.mjs';

const ready = 'ws && ws.readyState === 1 && document.getElementById("model-select").options.length > 0';
// A picture as the clipboard brings it
const paste = '(function(type){return new Promise(function(ok){var c=document.createElement("canvas");c.width=40;c.height=20;var g=c.getContext("2d");g.fillStyle="#f00";g.fillRect(0,0,40,20);c.toBlob(function(b){var d=new DataTransfer();d.items.add(new File([b],"x",{type:type}));document.getElementById("chat-input").dispatchEvent(new ClipboardEvent("paste",{clipboardData:d,bubbles:true,cancelable:true}));setTimeout(ok,300)},type)})})';

test('a pasted picture is shown to the model and stays with the message', async (t) =>
{
  t.model.reply = () => 'A red picture.';
  const p = await t.open('README.md');
  await p.until(ready);
  await p.eval(paste + '("image/png")');
  await p.eval(paste + '("image/webp")');
  same(await p.eval('document.querySelectorAll("#chat-pictures img").length'), 2);
  await p.click('#chat-pictures button');
  same(await p.eval('chatPictures.length'), 1, 'one is taken out again');
  await p.eval('document.getElementById("chat-input").value="What is this?";sendChatMessage()');
  await p.until('!window.aiWorking && document.getElementById("chat-history").innerText.includes("A red picture.")');
  const names = readdirSync(t.path('pasted'));
  check(names.length === 1 && names[0].endsWith('.png'), names.join());
  const ask = t.model.requests.find((r) => r.stream);
  const parts = ask.messages[ask.messages.length - 1].content;
  check(parts.some((x) => x.type === 'image_url' && x.image_url.url.startsWith('data:image/jpeg;base64,')) && parts.some((x) => x.text?.includes(names[0])), 'the model gets the picture and its name');
  await p.until('Array.from(document.querySelectorAll(".msg.user .msg-pictures img")).some(i=>i.naturalWidth===40)');
  // The next turn names it, without sending it again; a reload still shows it
  t.model.requests.length = 0;
  await p.eval('document.getElementById("chat-input").value="Thanks";sendChatMessage()');
  await p.until('!window.aiWorking && document.querySelectorAll(".msg.user").length === 2');
  await sleep(300);
  const next = JSON.stringify(t.model.requests.find((r) => r.stream).messages);
  check(next.includes('[Picture attached: box/pasted/' + names[0]) && !next.includes('image_url'), 'named only');
  await p.goto(t.address('README.md'));
  await sleep(400);
  await p.until('Array.from(document.querySelectorAll(".msg.user .msg-pictures img")).some(i=>i.naturalWidth===40)');
});

test('dictation puts the words into the message box', async (t) =>
{
  let heard = null;
  t.model.other = (req, body) =>
  {
    if (!req.url.startsWith('/v1/audio/transcriptions')) return null;
    heard = body;
    return { text: ' write the menu for Friday ' };
  };
  const p = await t.open('README.md');
  await p.until(ready + ' && document.getElementById("dictate-btn").offsetWidth > 0');
  await p.eval('document.getElementById("chat-input").value="Please";document.getElementById("chat-input").setSelectionRange(6,6)');
  await p.click('#dictate-btn');
  await p.until('document.getElementById("chat-note").textContent.includes("Listening")');
  await sleep(1500);
  await p.click('#dictate-btn');
  await p.until('document.getElementById("chat-input").value === "Please write the menu for Friday"');
  const at = heard.indexOf('RIFF');
  check(at > 0 && heard.readUInt32LE(at + 24) === 16000 && heard.length > 30000, 'a 16 kHz WAV of what was said');
  check(heard.includes('ears'), 'by the recognition model');
  same(await p.eval('document.getElementById("chat-note").classList.contains("hidden")'), true);
});
