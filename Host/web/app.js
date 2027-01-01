'use strict';
const $ = id => document.getElementById(id);
const key = location.hash.slice(1);
history.replaceState(null, '', '/');
if (/^[\w-]{22}$/.test(key)) $('ticket').value = key;
let socket, phase, sequence, heartbeat, deadline, pointer, lastResponse;

function view(next, message = '') {
  phase = next;
  $('state').textContent = next;
  $('state').classList.toggle('live', next === 'Connected');
  $('notice').textContent = message;
  $('pair').hidden = next !== 'Offline';
  $('controls').hidden = next !== 'Connected';
  $('stop').hidden = next === 'Offline';
  $('verify').hidden = next !== 'Verify';
}

function disconnect(message) {
  clearTimeout(pointer?.timer);
  clearTimeout(deadline);
  clearInterval(heartbeat);
  if (socket) {
    const current = socket;
    socket = null;
    if (phase === 'Connected' && current.readyState === 1 && current.bufferedAmount === 0) {
      current.send(JSON.stringify([1, ++sequence, 'bye']));
    }
    current.close();
  }
  pointer = null;
  $('text').value = $('ticket').value = $('digits').textContent = '';
  view('Offline', message);
}

function send(...args) {
  if (pointer && args[0] !== 'status') flush(pointer, true);
  transmit(...args);
}

function transmit(...args) {
  if (phase !== 'Connected') return;
  const frame = JSON.stringify([1, sequence + 1, ...args]);
  if (socket.readyState !== 1 || socket.bufferedAmount + new TextEncoder().encode(frame).length > 4096) {
    disconnect('Connection interrupted. Pair again.');
    return;
  }
  $('notice').textContent = '';
  try {
    socket.send(frame);
    sequence++;
  } catch { disconnect('Connection interrupted. Pair again.'); }
}

function status(seconds) {
  lastResponse = Date.now();
  $('time').textContent = seconds === 0 ? 'Until disconnect' : Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0') + ' left';
}

$('connect').onclick = () => {
  if (phase !== "Offline") return;
  const ticket = $('ticket').value;
  const phone = $('device').value.trim();
  if (!/^[A-Za-z0-9][A-Za-z0-9 _-]{0,23}$/.test(phone)) {
    view('Offline', 'Use 1–24 letters, numbers, spaces, underscores or dashes. Start with a letter or number.');
    return;
  }
  if (!/^[\w-]{22}$/.test(ticket)) {
    view('Offline', 'Enter the 22-character key or scan the current QR code.');
    return;
  }
  $('ticket').value = '';
  view('Pairing');
  const ws = socket = new WebSocket('wss://' + location.host + '/v1', 'ur.time1');
  deadline = setTimeout(() => { if (socket === ws) disconnect('Pairing timed out.'); }, 55000);
  ws.onopen = () => {
    if (socket === ws) ws.send(JSON.stringify([1, 'pair', ticket, phone]));
  };
  ws.onmessage = event => {
    if (socket !== ws) return;
    let msg;
    try {
      if (typeof event.data !== 'string' || event.data.length > 1024) throw Error();
      msg = JSON.parse(event.data);
      if (!Array.isArray(msg)) throw Error();
    } catch { return disconnect('Invalid response. Pair again.'); }
    const [v, kind, value, caps, seconds] = msg;
    const validTime = n => Number.isInteger(n) && n >= 0 && n <= 3600;
    if (v !== 1) return disconnect('Version mismatch.');
    if (phase === 'Pairing' && kind === 'verify' && msg.length === 3 && typeof value === 'string' && /^[0-9]{6}$/.test(value)) {
      $('digits').textContent = value;
      view('Verify');
    } else if (phase === 'Verify' && kind === 'approved' && msg.length === 3 && typeof value === 'string' && /^[0-9A-F]{32}$/.test(value)) {
      $('digits').textContent = '';
      view('Starting');
      ws.send(JSON.stringify([1, 'ready', value]));
    } else if (phase === 'Starting' && kind === 'online' && msg.length === 5 &&
        ['Windows','macOS'].includes(value) && Array.isArray(caps) && new Set(caps).size === caps.length &&
        caps.every(c => ['pointer','media','text','calculator'].includes(c)) && validTime(seconds)) {
      clearTimeout(deadline);
      $('host').textContent = value;
      for (const el of document.querySelectorAll('[data-cap]')) el.hidden = !caps.includes(el.dataset.cap);
      sequence = 0;
      view('Connected');
      status(seconds);
      heartbeat = setInterval(() => {
        if (socket !== ws) return;
        if (Date.now() - lastResponse > 15000) disconnect('Desktop did not respond.');
        else send('status');
      }, 5000);
    } else if (phase === 'Connected' && kind === 'status' && msg.length === 3 && validTime(value)) status(value);
    else if (phase === 'Connected' && kind === 'slow' && msg.length === 2) $('notice').textContent = 'Wait before repeating this control.';
    else disconnect('Session ended.');
  };
  ws.onclose = ws.onerror = () => {
    if (socket === ws) disconnect('Connection ended. Start pairing on your desktop, then scan its new QR or enter its new key.');
  };
};

$('stop').onclick = () => disconnect('Disconnected.');
window.addEventListener('pagehide', () => disconnect('Session closed.'));
window.addEventListener('offline', () => disconnect('Network offline.'));
document.addEventListener('visibilitychange', () => {
  if (document.hidden && socket) disconnect('Phone locked or app hidden. Pair again.');
});
$('click').onclick = () => send('click');
$('up').onclick = () => send('scroll', 1);
$('down').onclick = () => send('scroll', -1);
$('calc').onclick = () => send('launch', 'calculator');
$('send').onclick = () => {
  if ($('text').value) send('text', $('text').value);
  $('text').value = '';
};
document.querySelectorAll('[data-media]').forEach(button => {
  button.onclick = () => send('media', button.dataset.media);
});

// One gesture, one timer, at most two motion frames. Never replay a stale tail.
const clamp = (v, max) => Math.max(-max, Math.min(max, v));
function flush(p, barrier = false) {
  clearTimeout(p.timer);
  for (let n = 0; n < (barrier ? 2 : 1) && p === pointer; n++) {
    const x = clamp(Math.round(p.dx), 100);
    const y = p.wheel ? Math.trunc(p.dy / 14) : clamp(Math.round(p.dy), 100);
    if (!x && !y) return;
    const delay = p.next - performance.now();
    if (!barrier && delay > 0) {
      p.timer = setTimeout(() => flush(p), Math.ceil(delay));
      return;
    }
    p.next = performance.now() + 24;
    p.dx -= x;
    p.dy -= p.wheel ? 14 * y : y;
    if (p.wheel) transmit('scroll', -y);
    else transmit('move', x, y);
  }
  if (!barrier && p === pointer && (Math.round(p.dx) || Math.round(p.dy)))
    p.timer = setTimeout(() => flush(p), 24);
}

for (const surface of [$('pad'), $('wheel')]) {
  const wheel = surface === $('wheel');
  surface.onpointerdown = e => {
    if (pointer || phase !== 'Connected') return;
    surface.setPointerCapture(e.pointerId);
    pointer = { id: e.pointerId, x: e.clientX, y: e.clientY, distance: 0,
      start: performance.now(), next: 0, dx: 0, dy: 0, wheel };
  };
  surface.onpointermove = surface.onpointerup = e => {
    const p = pointer;
    if (!p || e.pointerId !== p.id || wheel !== p.wheel) return;
    const dx = e.clientX - p.x, dy = e.clientY - p.y;
    p.distance += Math.hypot(dx, dy);
    p.x = e.clientX;
    p.y = e.clientY;
    if (wheel) p.dy = clamp(p.dy + dy, 70);
    else {
      p.dx = clamp(p.dx + 1.5 * dx, 200);
      p.dy = clamp(p.dy + 1.5 * dy, 200);
    }
    const end = e.type === 'pointerup';
    if (wheel || p.distance >= 6) flush(p, end);
    if (!end) return;
    pointer = null;
    if (!wheel && p.distance < 6 && performance.now() - p.start < 300) send('click');
  };
  surface.onpointercancel = surface.onlostpointercapture = e => {
    if (e.pointerId === pointer?.id) {
      clearTimeout(pointer.timer);
      pointer = null;
    }
  };
}
view('Offline');
