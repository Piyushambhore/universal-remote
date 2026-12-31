'use strict';
// A self-contained simulation. This bundle has no host, transport or persistence.
const el = id => document.getElementById(id);
const input = document.querySelector('input');
const pad = el('pad');
let x, y, playing, volume, muted, count, line, drag;
const notes = ['Hello from Lucky', 'Try the play button', 'Ready for the next slide'];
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
    'Extract the Windows x64 ZIP. Run Lucky.exe --self-test, then Run.cmd as a normal user.' :
    'Extract the Apple silicon archive. On Intel, build from source. Run ./Lucky --self-test and then ./Lucky. Review Accessibility access for the trusted host. Respect Gatekeeper.';
  el('browser').textContent = phone === 'Android' ?
    'Scan the desktop QR in Chrome. Choose Install app or Add to Home screen. Enter the desktop key if needed.' :
    'Open the desktop QR link in Safari. Choose Share → Add to Home Screen. Enter the desktop key if needed.';
}
el('phone').onchange = el('host').onchange = guide;
reset();
guide();
