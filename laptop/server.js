// Phone Remote — laptop server (works over Bluetooth PAN, hotspot or Wi-Fi)
// Run: node server.js     (Linux also needs: sudo apt install xdotool)
const http = require('http');
const os = require('os');
const fs = require('fs');
const path = require('path');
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
  enter:     ["'{ENTER}'", 'Return'],        // 5KPlayer fullscreen
  faster:    ["'{]}'",     'bracketright'],  // VLC speed up
  slower:    ["'{[}'",     'bracketleft'],   // VLC slow down
  normal:    ["'='",       'equal'],         // VLC normal speed
  subs:      ["'v'",       'v'],             // VLC next subtitle track / off
  subearly:  ["'g'",       'g'],             // VLC subtitles earlier (-50 ms)
  sublate:   ["'h'",       'h'],             // VLC subtitles later (+50 ms)
};

// Only these file types can be listed and opened from the phone
const MEDIA = new Set(['.mp4', '.mkv', '.avi', '.mov', '.wmv', '.flv', '.webm', '.m4v',
  '.mpg', '.mpeg', '.ts', '.3gp', '.mp3', '.m4a', '.flac', '.wav', '.aac', '.ogg', '.opus']);
const isMedia = (f) => MEDIA.has(path.extname(f).toLowerCase());

// ---- Video players ----
// Optional: paste full paths here if a player isn't found automatically, e.g.
// vlc: 'C:\\Program Files\\VideoLAN\\VLC\\vlc.exe'
const PLAYER_PATHS = {
  vlc: '',
  '5kplayer': 'C:\\Program Files (x86)\\DearMob\\5KPlayer\\5KPlayer.exe',
};
const PLAYER_NAMES = { vlc: 'VLC', '5kplayer': '5KPlayer' };
const PLAYER_EXE   = { vlc: 'vlc.exe', '5kplayer': '5kplayer.exe' };

function findPlayer(id) {
  if (PLAYER_PATHS[id] && fs.existsSync(PLAYER_PATHS[id])) return PLAYER_PATHS[id];
  if (!isWin) {
    if (id !== 'vlc') return null;
    return ['/usr/bin/vlc', '/snap/bin/vlc', '/usr/local/bin/vlc'].find(f => fs.existsSync(f)) || null;
  }
  const bases = [process.env.ProgramFiles, process.env['ProgramFiles(x86)'],
                 process.env.LOCALAPPDATA && path.join(process.env.LOCALAPPDATA, 'Programs')].filter(Boolean);
  for (const base of bases) {
    let subs;
    try { subs = fs.readdirSync(base, { withFileTypes: true }); } catch { continue; }
    for (const d of subs) {
      if (!d.isDirectory()) continue;
      for (const dir of [path.join(base, d.name), path.join(base, d.name, 'VLC')]) {
        try {
          const exe = fs.readdirSync(dir).find(n => n.toLowerCase() === PLAYER_EXE[id]);
          if (exe) return path.join(dir, exe);
        } catch {}
      }
    }
  }
  return null;
}

const PLAYERS = {};
for (const id of Object.keys(PLAYER_NAMES)) PLAYERS[id] = findPlayer(id);

// ---- 5KPlayer menu control (Windows) ----
// 5KPlayer has no shortcuts for speed/subtitles, so we right-click the video
// and walk its menu with the arrow keys:
//   right-click -> Down x9 = Speed    -> Right -> Down x i -> Enter
//   right-click -> Down x7 = Subtitle -> Right -> Down x i -> Enter
// Speed submenu: 0=x2.0 1=x1.5 2=x1.2 3=x1.0 4=x0.8 5=x0.7 6=x0.5
// Subtitle submenu: 0=Disable, 1..n = tracks
const FIVEK_MENU = { speed: { down: 9, max: 6 }, subs: { down: 7, max: 30 } };
const FIVEK_PS = `
Add-Type @"
using System; using System.Runtime.InteropServices;
public class PRWin {
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT p);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
  public struct RECT { public int L, T, R, B; }
  public struct POINT { public int X, Y; }
}
"@
function Invoke-5KMenu([int]$main, [int]$sub) {
  $p = Get-Process 5KPlayer -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
  if (-not $p) { return }
  $h = $p.MainWindowHandle
  $r = New-Object PRWin+RECT
  [PRWin]::GetWindowRect($h, [ref]$r) | Out-Null
  $old = New-Object PRWin+POINT
  [PRWin]::GetCursorPos([ref]$old) | Out-Null
  [PRWin]::SetForegroundWindow($h) | Out-Null
  Start-Sleep -Milliseconds 120
  [PRWin]::SetCursorPos([int](($r.L + $r.R) / 2), [int]($r.T + ($r.B - $r.T) * 0.4)) | Out-Null
  [PRWin]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
  [PRWin]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
  Start-Sleep -Milliseconds 300
  $w.SendKeys("{DOWN $main}"); Start-Sleep -Milliseconds 100
  $w.SendKeys("{RIGHT}");      Start-Sleep -Milliseconds 250
  if ($sub -gt 0) { $w.SendKeys("{DOWN $sub}"); Start-Sleep -Milliseconds 100 }
  $w.SendKeys("{ENTER}")
  Start-Sleep -Milliseconds 100
  [PRWin]::SetCursorPos($old.X, $old.Y) | Out-Null
}
`;

function fiveK(kind, i) {
  const m = FIVEK_MENU[kind];
  i = Number(i);
  if (!isWin || !m || !Number.isInteger(i) || i < 0 || i > m.max) return false;
  ps.stdin.write(`Invoke-5KMenu ${m.down} ${i}\n`);
  return true;
}

// Keep one PowerShell running so key presses are instant
let ps;
if (isWin) {
  ps = spawn('powershell', ['-NoProfile', '-NoLogo', '-ExecutionPolicy', 'Bypass', '-Command', '-'],
             { stdio: ['pipe', 'ignore', 'inherit'] });
  ps.stdin.write('$w = New-Object -ComObject WScript.Shell\n');
  const helper = path.join(os.tmpdir(), 'phone-remote-5k.ps1');
  fs.writeFileSync(helper, FIVEK_PS);
  ps.stdin.write(`. '${helper.replace(/'/g, "''")}'\n`);
}

function press(action) {
  const k = KEYS[action];
  if (!k) return false;
  if (isWin) ps.stdin.write(`$w.SendKeys(${k[0]})\n`);
  else execFile('xdotool', ['key', k[1]]);
  return true;
}

// ---- Files ----
function drives() {
  if (!isWin) return ['/', os.homedir()];
  const out = [];
  for (const l of 'CDEFGHIJKLMNOPQRSTUVWXYZ')
    if (fs.existsSync(`${l}:\\`)) out.push(`${l}:\\`);
  return out;
}

function list(dir) {
  dir = path.resolve(dir);
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  const dirs = [], files = [];
  for (const e of entries) {
    if (e.name.startsWith('.') || e.name.startsWith('$')) continue;
    const full = path.join(dir, e.name);
    if (e.isDirectory()) dirs.push({ name: e.name, path: full });
    else if (e.isFile() && isMedia(e.name)) files.push({ name: e.name, path: full });
  }
  const byName = (a, b) => a.name.localeCompare(b.name, undefined, { numeric: true });
  const parent = path.dirname(dir);
  return { path: dir, parent: parent === dir ? null : parent,
           dirs: dirs.sort(byName), files: files.sort(byName) };
}

function openFile(file, player) {
  file = path.resolve(file);
  if (!isMedia(file) || /[\r\n]/.test(file) || !fs.statSync(file).isFile()) return false;
  const exe = PLAYERS[player];
  if (exe) {
    spawn(exe, [file], { detached: true, stdio: 'ignore' }).unref();
    return true;
  }
  if (isWin) ps.stdin.write(`Invoke-Item -LiteralPath '${file.replace(/'/g, "''")}'\n`);
  else execFile('xdg-open', [file]);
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

function json(res, data) {
  res.writeHead(200, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(data));
}

http.createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  try {
    if (url.pathname === '/ping') return res.end('phone-remote');
    if (req.method === 'POST' && url.pathname.startsWith('/k/')) {
      res.statusCode = press(url.pathname.slice(3)) ? 200 : 404;
      return res.end();
    }
    if (req.method === 'POST' && url.pathname.startsWith('/5k/')) {
      res.statusCode = fiveK(url.pathname.slice(4), url.searchParams.get('i')) ? 200 : 400;
      return res.end();
    }
    if (url.pathname === '/drives') return json(res, drives());
    if (url.pathname === '/players') return json(res, [
      ...Object.keys(PLAYERS).filter(id => PLAYERS[id]).map(id => ({ id, name: PLAYER_NAMES[id] })),
      { id: 'default', name: 'Default player' },
    ]);
    if (url.pathname === '/list') return json(res, list(url.searchParams.get('path')));
    if (req.method === 'POST' && url.pathname === '/open') {
      res.statusCode = openFile(url.searchParams.get('path'), url.searchParams.get('player')) ? 200 : 400;
      return res.end();
    }
    res.writeHead(200, { 'Content-Type': 'text/html' });
    res.end(PAGE);
  } catch (e) {
    res.statusCode = 400;
    res.end(String(e.message));
  }
}).listen(PORT, '0.0.0.0', () => {
  console.log('Phone Remote server running. Laptop addresses:');
  for (const nets of Object.values(os.networkInterfaces()))
    for (const n of nets)
      if (n.family === 'IPv4' && !n.internal) console.log(`  ${n.address}:${PORT}`);
  console.log('In the app tap "Find laptop" (or long-press it to type one of these).');
  for (const id of Object.keys(PLAYERS))
    console.log(`${PLAYER_NAMES[id]}: ${PLAYERS[id] || 'not found (set PLAYER_PATHS at the top of server.js)'}`);
});
