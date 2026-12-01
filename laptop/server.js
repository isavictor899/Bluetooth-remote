// Phone Remote — laptop server (works over Bluetooth PAN, hotspot or Wi-Fi)
// Run: node server.js     (Linux also needs: sudo apt install xdotool)
const http = require('http');
const os = require('os');
const { execFile, spawn } = require('child_process');

const PORT = 3000;
const isWin = process.platform === 'win32';

// Windows: SendKeys codes | Linux: xdotool key names
const KEYS = {
  playpause: ['[char]179', 'XF86AudioPlay'],
  next:      ['[char]176', 'XF86AudioNext'],
  prev:      ['[char]177', 'XF86AudioPrev'],
  volup:     ['[char]175', 'XF86AudioRaiseVolume'],
  voldown:   ['[char]174', 'XF86AudioLowerVolume'],
  mute:      ['[char]173', 'XF86AudioMute'],
  back:      ["'{LEFT}'",  'Left'],
  fwd:       ["'{RIGHT}'", 'Right'],
  full:      ["'f'",       'f'],
  space:     ["' '",       'space'],
};

// Keep one PowerShell running so key presses are instant
let ps;
if (isWin) {
  ps = spawn('powershell', ['-NoProfile', '-NoLogo', '-Command', '-'],
             { stdio: ['pipe', 'ignore', 'inherit'] });
  ps.stdin.write('$w = New-Object -ComObject WScript.Shell\n');
}

function press(action) {
  const k = KEYS[action];
  if (!k) return false;
  if (isWin) ps.stdin.write(`$w.SendKeys(${k[0]})\n`);
  else execFile('xdotool', ['key', k[1]]);
  return true;
}

const PAGE = `<!DOCTYPE html>
<html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<title>Remote</title>
<style>
  body{margin:0;background:#111;color:#fff;font-family:sans-serif;display:flex;
       flex-direction:column;gap:14px;padding:20px;height:100vh;box-sizing:border-box}
  .row{display:flex;gap:14px;flex:1}
  button{flex:1;border:0;border-radius:18px;background:#2a2a2a;color:#fff;font-size:32px;touch-action:manipulation}
  button:active{background:#e50914}
</style></head><body>
  <div class="row"><button data-a="prev">⏮</button><button data-a="next">⏭</button></div>
  <div class="row"><button data-a="back">⏪</button><button data-a="playpause">⏯</button><button data-a="fwd">⏩</button></div>
  <div class="row"><button data-a="voldown">🔉</button><button data-a="mute">🔇</button><button data-a="volup">🔊</button></div>
  <div class="row"><button data-a="full">⛶</button><button data-a="space">␣</button></div>
<script>
  document.querySelectorAll('button').forEach(b => b.onclick = () =>
    fetch('/k/' + b.dataset.a, { method: 'POST' }));
</script></body></html>`;

http.createServer((req, res) => {
  if (req.url === '/ping') return res.end('phone-remote');
  if (req.method === 'POST' && req.url.startsWith('/k/')) {
    res.statusCode = press(req.url.slice(3)) ? 200 : 404;
    return res.end();
  }
  res.writeHead(200, { 'Content-Type': 'text/html' });
  res.end(PAGE);
}).listen(PORT, '0.0.0.0', () => {
  console.log('Phone Remote server running. Laptop addresses:');
  for (const nets of Object.values(os.networkInterfaces()))
    for (const n of nets)
      if (n.family === 'IPv4' && !n.internal) console.log(`  ${n.address}:${PORT}`);
  console.log('In the app tap "Find laptop" (or long-press it to type one of these).');
});
