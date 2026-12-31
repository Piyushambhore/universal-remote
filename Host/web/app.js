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
  clearTimeout(deadline);
  clearInterval(heartbeat);
  if (socket) {
    const current = socket;
    socket = null;
    if (phase === 'Connected' && current.readyState === 1) {
      current.send(JSON.stringify([1, ++sequence, 'bye']));
    }
    current.close();
  }
  pointer = null;
  $('text').value = $('ticket').value = $('digits').textContent = '';
  view('Offline', message);
}

function send(...args) {
  if (phase !== 'Connected') return;
  if (socket.readyState !== 1 || socket.bufferedAmount > 4096) {
    disconnect('Connection interrupted. Pair again.');
    return;
  }
  $('notice').textContent = '';
  socket.send(JSON.stringify([1, ++sequence, ...args]));
}

function status(seconds) {
  lastResponse = Date.now();
  $('time').textContent = Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0') + ' left';
}

$('connect').onclick = () => {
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
  const ws = socket = new WebSocket('wss://' + location.host + '/v1');
  deadline = setTimeout(() => disconnect('Pairing timed out.'), 55000);
  ws.onopen = () => {
    if (socket === ws) ws.send(JSON.stringify([1, 'pair', ticket, phone]));
  };
  ws.onmessage = event => {
    if (socket !== ws) return;
    const [v, kind, value, caps, seconds] = JSON.parse(event.data);
    if (v !== 1) return disconnect('Version mismatch.');
    if (phase === 'Pairing' && kind === 'verify') {
      $('digits').textContent = value;
      view('Verify');
    } else if (phase === 'Verify' && kind === 'approved') {
      $('digits').textContent = '';
      ws.send(JSON.stringify([1, 'ready', value]));
    } else if (phase === 'Verify' && kind === 'online') {
      clearTimeout(deadline);
      $('host').textContent = value;
      for (const el of document.querySelectorAll('[data-cap]')) el.hidden = !caps.includes(el.dataset.cap);
      sequence = 0;
      view('Connected');
      status(seconds);
      heartbeat = setInterval(() => {
        if (Date.now() - lastResponse > 15000) disconnect('Desktop did not respond.');
        else send('status');
      }, 5000);
    } else if (kind === 'status') status(value);
    else if (kind === 'slow') $('notice').textContent = 'Wait before repeating this control.';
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

// Hold at most one pointer. Coalesce moves and never queue a gesture after disconnect.
for (const surface of [$('pad'), $('wheel')]) {
  const wheel = surface === $('wheel');
  surface.onpointerdown = e => {
    if (pointer || phase !== 'Connected') return;
    surface.setPointerCapture(e.pointerId);
    pointer = { id: e.pointerId, x: e.clientX, y: e.clientY, distance: 0, start: performance.now(), last: 0 };
  };
  surface.onpointermove = e => {
    const p = pointer;
    if (!p || e.pointerId !== p.id) return;
    const now = performance.now();
    if (now - p.last < 28) return;
    const dx = e.clientX - p.x, dy = e.clientY - p.y;
    if (wheel && Math.abs(dy) < 14) return;
    p.distance += Math.hypot(dx, dy);
    const limit = n => Math.max(-100, Math.min(100, Math.round(n * 1.5)));
    if (wheel) send('scroll', Math.sign(-dy));
    else if (dx || dy) send('move', limit(dx), limit(dy));
    p.x = e.clientX;
    p.y = e.clientY;
    p.last = now;
  };
  surface.onpointerup = e => {
    if (e.pointerId !== pointer?.id) return;
    if (!wheel && pointer.distance < 6 && performance.now() - pointer.start < 300) send('click');
    pointer = null;
  };
  surface.onpointercancel = surface.onlostpointercapture = e => {
    if (e.pointerId === pointer?.id) pointer = null;
  };
}
view('Offline');
