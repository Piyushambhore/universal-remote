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
  move(0, 0);
  media();
  say('Try the pad. Only the mock desktop changes.');
}

pad.onpointerdown = e => {
  if (drag) return;
  pad.setPointerCapture(e.pointerId);
  drag = { id: e.pointerId, x: e.clientX, y: e.clientY, travel: 0 };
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
  const step = { ArrowUp: [0, -5], ArrowDown: [0, 5], ArrowLeft: [-5, 0], ArrowRight: [5, 0] };
  if (e.key === 'Enter') clickPad();
  if (Object.hasOwn(step, e.key)) { e.preventDefault(); move(...step[e.key]); }
};

for (const [key, step] of [['up', -1], ['down', 1]]) {
  el(key).onclick = () => {
    line = (line + step + notes.length) % notes.length;
    el('note').textContent = notes[line];
    say('Scrolled to sample ' + (line + 1) + ' of 3.');
  };
}
el('toggle').onclick = () => { playing = !playing; media(); say('Simulated playback. No audio is played.'); };
el('mute').onclick = () => { muted = !muted; media(); say('Demo volume only.'); };
for (const [key, step] of [['less', -10], ['more', 10]]) {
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
  el('install').textContent = host === 'Windows'
    ? 'Open the x64 MSI and launch Universal Remote. Select your private Wi-Fi IPv4 address (not 127.0.0.1).'
    : 'Mount the Apple silicon DMG and drag Universal Remote to Applications (Intel requires source build). Review Accessibility access and select your private Wi-Fi IPv4 address.';
  el('browser').textContent = phone === 'Android'
    ? 'Keep Android app · direct Wi-Fi selected (no CA certificate needed). Click Start pairing and scan the v2 QR code inside Universal Remote on Android. Chrome PWA with trusted HTTPS also works.'
    : 'Switch to Browser / iPhone PWA · trusted HTTPS, enter your certificate name and local PFX, then open the QR link in Safari (Share → Add to Home Screen).';
}
el('phone').onchange = el('host').onchange = guide;
reset();
guide();

// Preserve the page's current release CTA, or the detected phone's setup action.
let defaultHeroCta = { href: el('hero-cta').getAttribute('href'), label: el('hero-cta').textContent };

function setHeroCta(href, label) {
  const cta = el('hero-cta');
  if (!cta) return;
  cta.href = href;
  cta.textContent = label;
}

function recommend() {
  const choice = el('cpu').value;
  const link = el('recommended');
  const source = choice === 'win' ? el('windows') : choice === 'arm' ? el('mac') : null;
  link.hidden = !source;
  if (source) {
    link.href = source.href;
    link.textContent = choice === 'win' ? 'Download Windows MSI ↓' : 'Download Mac DMG ↓';
    setHeroCta(source.href, link.textContent);
    el('host').value = choice === 'win' ? 'Windows' : 'macOS';
  } else {
    link.removeAttribute('href');
    setHeroCta(defaultHeroCta.href, defaultHeroCta.label);
  }
  el('suggestion').textContent = (
    choice === 'intel' ? 'Intel Macs require a local source build.' :
    choice === 'other' ? 'Check your CPU in system settings. Only Windows x64, Apple silicon, and Android testing APK packages are published.' :
    source ? 'Confirm your desktop and CPU before installing.' :
    'Choose your computer to highlight the right package.'
  ) + ' Verify SHA-256 before use. Respect OS warnings.';
  guide();
}
el('cpu').onchange = recommend;

async function detect() {
  const ua = navigator.userAgent;
  const mobileMac = /Macintosh/.test(ua) && navigator.maxTouchPoints > 1;
  if (/iPhone|iPad/.test(ua) || mobileMac) {
    el('phone').value = 'iPhone';
    defaultHeroCta = { href: '#setup', label: 'Set up iPhone PWA →' };
    return recommend();
  }
  if (/Android/.test(ua)) {
    el('phone').value = 'Android';
    defaultHeroCta = { href: el('android').href, label: 'Download Android APK ↓' };
    return recommend();
  }
  if (/Macintosh/.test(ua)) el('host').value = 'macOS';
  let arch = {};
  try {
    arch = await navigator.userAgentData?.getHighEntropyValues(['architecture', 'bitness']) || {};
  } catch { /* Manual CPU choice remains available. */ }
  if (el('cpu').value) return;
  if (/Windows/.test(ua) && arch.architecture === 'x86' && arch.bitness === '64') el('cpu').value = 'win';
  if (/Macintosh/.test(ua) && arch.architecture === 'arm') el('cpu').value = 'arm';
  if (/Macintosh/.test(ua) && arch.architecture === 'x86') el('cpu').value = 'intel';
  recommend();
}
detect();
