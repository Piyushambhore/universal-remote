'use strict';
// A self-contained simulation. This bundle has no host, transport or persistence.
const el = id => document.getElementById(id);
const input = document.querySelector('input');
const pad = el('pad');
let x, y, playing, volume, muted, count, line, drag;
const notes = ['Hello from Universal Remote', 'Try the play button', 'Ready for the next slide'];
const say = message => el('message').textContent = message;
function move(dx, dy) {
  x = Math.max(0, Math.min(92, x + dx));
  y = Math.max(0, Math.min(80, y + dy));
  el('cursor').style.left = x + '%';
  el('cursor').style.top = y + '%';
}
function clickPad() {
  count++;
  el('count').textContent = count === 1 ? '1 click' : count + ' clicks';
  say('Click registered on the simulated desktop.');
}
function media() {
  el('volume').textContent = muted ? 'Muted' : 'Volume ' + volume + '%';
  el('mute').textContent = muted ? 'Unmute' : 'Mute';
  el('play').textContent = playing ? 'Playing' : 'Paused';
  el('toggle').textContent = playing ? 'Pause' : 'Play';
}
function reset() {
  volume = 50; playing = muted = false;
  drag = null; x = y = 50; count = line = 0;
  input.value = '';
  el('count').textContent = '0 clicks';
  el('note').textContent = notes[line];
  move(0,0);
  media();
  say('Try the pad. Only the mock desktop changes.');
}
pad.onpointerdown = e => {
  if (drag) return;
  pad.setPointerCapture(e.pointerId);
  drag = {id:e.pointerId, x:e.clientX, y:e.clientY, travel:0};
};
pad.onpointermove = e => {
  if (e.pointerId !== drag?.id) return;
  const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
  move(dx * 100 / pad.clientWidth, dy * 100 / pad.clientHeight);
  drag.travel += Math.hypot(dx, dy);
  drag.x = e.clientX; drag.y = e.clientY;
};
pad.onpointerup = e => {
  if (e.pointerId !== drag?.id) return;
  if (drag.travel < 5) clickPad();
  drag = null;
};
pad.onpointercancel = pad.onlostpointercapture = () => { drag = null; };
pad.onkeydown = e => {
  const step = {ArrowUp:[0,-5], ArrowDown:[0,5], ArrowLeft:[-5,0], ArrowRight:[5,0]};
  if (e.key === 'Enter') clickPad();
  if (Object.hasOwn(step,e.key)) { e.preventDefault(); move(...step[e.key]); }
};
for (const [key, step] of [['up',-1], ['down',1]]) {
  el(key).onclick = () => {
    line = (line + step + notes.length) % notes.length;
    el('note').textContent = notes[line];
    say('Scrolled to sample ' + (line + 1) + ' of 3.');
  };
}
el('toggle').onclick = () => { playing = !playing; media(); say('Simulated playback. No audio is played.'); };
el('mute').onclick = () => { muted = !muted; media(); say('Demo volume only.'); };
for (const [key, step] of [['less',-10], ['more',10]]) {
  el(key).onclick = () => {
    volume = Math.max(0, Math.min(100, volume + step));
    muted = false;
    media();
    say('Demo volume only.');
  };
}
el('send').onclick = () => {
  el('note').textContent = input.value || 'A sample note';
  input.value = '';
  say('Displayed only in this page.');
};
el('calc').onclick = () => {
  el('note').textContent = 'Calculator   12 × 3 = 36';
  say('Mock Calculator. No app opened.');
};
el('reset').onclick = reset;
function guide() {
  const phone = el('phone').value, host = el('host').value;
  el('route').textContent = phone + ' → ' + host;
  el('install').textContent = host === 'Windows' ?
    'Open the x64 MSI. Start Universal Remote from the Start menu.' :
    'Mount the Apple silicon DMG. Drag Universal Remote to Applications. On Intel, build from source. Review Accessibility access. Respect Gatekeeper.';
  el('mode').textContent = phone === 'Android' ?
    'Choose your Wi-Fi IPv4 address. Keep Android app · direct Wi-Fi selected (no CA certificate needed). Select Start pairing.' :
    'Choose your Wi-Fi IPv4 address. Select Browser / iPhone PWA · trusted HTTPS, enter the exact certificate name, select your local PFX and enter its password.';
  el('browser').textContent = phone === 'Android' ?
    'Install Universal-Remote-0.7.0-android-test.apk and scan the desktop v2 QR code inside the app (or use manual entry). Chrome PWA with trusted HTTPS also works.' :
    'Open the desktop QR link in Safari. Choose Share → Add to Home Screen. Enter the desktop key if needed.';
}
el('phone').onchange = el('host').onchange = guide;
reset();
guide();

function recommend() {
  const choice = el('cpu').value;
  const link = el('recommended');
  const source = choice === 'win' ? el('windows') : choice === 'arm' ? el('mac') : null;
  link.hidden = !source;
  if (source) {
    link.href = source.href;
    link.textContent = choice === 'win' ? 'Download Windows MSI ↓' : 'Download Mac DMG ↓';
    el('host').value = choice === 'win' ? 'Windows' : 'macOS';
  } else link.removeAttribute('href');
  el('suggestion').textContent = (choice === 'intel' ? 'Intel Macs require a local source build.' :
    choice === 'other' ? 'Check your CPU in system settings. Only Windows x64 and Apple silicon packages are published.' :
    source ? 'Confirm your desktop and CPU before installing.' :
    'On a phone? Open this page on your computer to download its host.') +
    ' Preview builds lack a trusted publisher signature. Verify SHA-256. Respect OS warnings.';
  guide();
}
el('cpu').onchange = recommend;
async function detect() {
  const ua = navigator.userAgent;
  const mobileMac = /Macintosh/.test(ua) && navigator.maxTouchPoints > 1;
  if (/iPhone|iPad/.test(ua) || mobileMac) el('phone').value = 'iPhone';
  if (/Android|iPhone|iPad/.test(ua) || mobileMac) return recommend();
  if (/Macintosh/.test(ua)) el('host').value = 'macOS';
  let arch = {};
  try {
    arch = await navigator.userAgentData?.getHighEntropyValues(['architecture','bitness']) || {};
  } catch { /* The manual CPU choice remains available. */ }
  if (el('cpu').value) return;
  if (/Windows/.test(ua) && arch.architecture === 'x86' && arch.bitness === '64') el('cpu').value = 'win';
  if (/Macintosh/.test(ua) && arch.architecture === 'arm') el('cpu').value = 'arm';
  if (/Macintosh/.test(ua) && arch.architecture === 'x86') el('cpu').value = 'intel';
  recommend();
}
detect();
