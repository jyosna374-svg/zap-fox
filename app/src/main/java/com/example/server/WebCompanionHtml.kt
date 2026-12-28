package com.example.server

import com.example.util.FormatUtils

object WebCompanionHtml {

    fun render(deviceName: String): String {
        val safeDevice = FormatUtils.jsonEscape(deviceName)
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<meta name="theme-color" content="#09090B" />
<link rel="manifest" href="/manifest.webmanifest" />
<link rel="icon" type="image/png" href="/api/v1/icon.png" />
<title>ZapFox — 1 Gbps PC Companion</title>
<!-- Optional Recharts UMD (auto-falls back to built-in zero-dependency offline SVG chart on air-gapped LAN) -->
<script crossorigin src="https://unpkg.com/react@18/umd/react.production.min.js" defer></script>
<script crossorigin src="https://unpkg.com/react-dom@18/umd/react-dom.production.min.js" defer></script>
<script crossorigin src="https://unpkg.com/prop-types@15.8.1/prop-types.min.js" defer></script>
<script crossorigin src="https://unpkg.com/recharts@2.12.7/umd/Recharts.js" defer></script>
<style>
  :root {
    --bg: #09090B; --surface: #111113; --surface2: #18181B; --border: #27272A; --border-strong: #3F3F46;
    --text: #FAFAFA; --muted: #A1A1AA;
    --primary: #F97316; --accent: #A1A1AA; --gold: #F59E0B;
    --green: #10B981; --amber: #F59E0B; --red: #EF4444;
    --mono: ui-monospace, SFMono-Regular, Menlo, monospace;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    font-family: Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
    background: var(--bg);
    color: var(--text);
  }
  header {
    display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px;
    padding: 14px 22px;
    background: var(--surface);
    border-bottom: 1px solid var(--border);
    position: sticky; top: 0; z-index: 20;
  }
  .brand { display: flex; align-items: center; gap: 10px; font-weight: 600; font-size: 17px; letter-spacing: -0.02em; }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--green); flex-shrink: 0; }
  .meta { font-family: var(--mono); font-size: 12px; color: var(--muted); }
  .wrap { max-width: 1280px; margin: 20px auto; padding: 0 20px 56px; display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 16px; }
  @media (max-width: 520px) { .wrap { grid-template-columns: 1fr; } }
  .card {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 12px; padding: 18px; display: flex; flex-direction: column; gap: 14px;
  }
  .card h2 { margin: 0; font-size: 15px; font-weight: 600; display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
  .badge { font-family: var(--mono); font-size: 11px; font-weight: 500; padding: 4px 8px; border-radius: 6px; background: var(--surface2); color: var(--muted); border: 1px solid var(--border); }
  .badge.green { color: #6EE7B7; }
  .badge.blue { color: var(--primary); }
  .badge.pin { color: var(--gold); }
  .span-all { grid-column: 1 / -1; }
  .bar-card { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; justify-content: space-between; background: var(--surface); border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; }
  .group { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }

  /* Minimal Flat Status & Throughput Stage */
  .hero-stage {
    display: grid; grid-template-columns: minmax(280px, 1.05fr) minmax(300px, 1.55fr); gap: 18px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 12px; padding: 18px;
  }
  @media (max-width: 820px) { .hero-stage { grid-template-columns: 1fr; } }

  .hero-left { display: flex; flex-direction: column; gap: 16px; justify-content: space-between; }
  .hero-profile { display: flex; align-items: center; gap: 14px; }
  .accent-square { width: 44px; height: 44px; border-radius: 8px; flex-shrink: 0; background: var(--surface2); border: 1px solid var(--border); display: grid; place-items: center; }
  .accent-dot { width: 16px; height: 16px; border-radius: 50%; background: var(--primary); }
  .hero-name { font-size: 20px; font-weight: 600; line-height: 1.15; letter-spacing: -0.02em; }
  .hero-role { font-family: var(--mono); font-size: 11px; color: var(--muted); margin-top: 2px; }
  .hero-quote { font-size: 13px; color: var(--muted); margin-top: 4px; }

  .squad-bar { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; }
  .squad-btn {
    display: flex; align-items: center; justify-content: center; gap: 7px; padding: 9px 8px; border-radius: 8px;
    background: var(--bg); border: 1px solid var(--border); color: var(--muted);
    cursor: pointer; font-weight: 500; font-size: 12px; transition: border-color .12s, background .12s, color .12s;
  }
  .squad-btn:hover { border-color: var(--border-strong); color: var(--text); }
  .squad-btn.active { border-color: var(--primary); background: var(--surface2); color: var(--text); }
  .swatch-dot { width: 10px; height: 10px; border-radius: 50%; flex-shrink: 0; }

  .scouter-box { display: flex; flex-direction: column; gap: 6px; }
  .scouter-bar { height: 6px; border-radius: 4px; background: var(--surface2); overflow: hidden; }
  .scouter-fill {
    height: 100%; width: 6%; border-radius: 4px;
    background: var(--primary);
    transition: width .2s ease;
  }

  /* Flat Throughput Telemetry Panel */
  .chart-panel {
    background: var(--bg);
    border: 1px solid var(--border); border-radius: 8px; padding: 14px;
    display: flex; flex-direction: column; gap: 12px;
  }
  .chart-stats { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; }
  .stat-tile { background: var(--surface); border: 1px solid var(--border); border-radius: 8px; padding: 10px 12px; }
  .stat-label { font-family: var(--mono); font-size: 10px; color: var(--muted); }
  .stat-val { font-family: var(--mono); font-size: 15px; font-weight: 600; color: var(--text); margin-top: 2px; }
  .stat-sub { font-family: var(--mono); font-size: 10px; color: var(--muted); margin-top: 1px; }
  #rechartsMount { width: 100%; height: 176px; position: relative; }

  input[type=text], textarea, select { background: var(--bg); color: var(--text); border: 1px solid var(--border); border-radius: 8px; padding: 9px 12px; font: inherit; outline: none; }
  input[type=text]:focus, textarea:focus, select:focus { border-color: var(--border-strong); }
  input[type=text], textarea { width: 100%; }
  button { background: var(--primary); color: #18181B; border: 1px solid transparent; border-radius: 8px; padding: 8px 13px; font-weight: 600; cursor: pointer; font-size: 13px; transition: opacity .12s; }
  button:hover { opacity: 0.9; }
  button.sec { background: var(--surface2); color: var(--text); border: 1px solid var(--border); font-weight: 500; }
  button.sec:hover { border-color: var(--border-strong); opacity: 1; }
  button.warn { background: var(--amber); color: #18181B; }
  button.ok { background: var(--green); color: #052e20; }
  button.danger { background: #1F1215; color: #FCA5A5; border: 1px solid #4C1D24; font-weight: 500; }
  button.chip { padding: 5px 10px; font-size: 12px; font-weight: 500; border-radius: 6px; background: var(--bg); color: var(--muted); border: 1px solid var(--border); }
  button.chip.active { background: var(--surface2); color: var(--text); border-color: var(--border-strong); }
  .dropzone { border: 1px dashed var(--border-strong); border-radius: 8px; padding: 24px 16px; text-align: center; cursor: pointer; background: var(--bg); transition: border-color .12s; }
  .dropzone.over { border-color: var(--primary); background: var(--surface2); }
  .img-drop { border: 1px dashed var(--border-strong); border-radius: 8px; padding: 12px 14px; text-align: center; cursor: pointer; background: var(--bg); font-size: 13px; color: var(--muted); }
  .img-drop.over { border-color: var(--primary); color: var(--text); }
  .list { display: flex; flex-direction: column; gap: 8px; max-height: 440px; overflow-y: auto; }
  .item { background: var(--bg); border: 1px solid var(--border); border-radius: 8px; padding: 12px 14px; display: flex; flex-direction: column; gap: 6px; }
  .item.pinned { border-color: var(--primary); }
  .clip-thumb { width: 100%; max-height: 190px; object-fit: contain; border-radius: 6px; background: var(--bg); border: 1px solid var(--border); }
  .row { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
  .bar { height: 6px; border-radius: 4px; background: var(--surface2); overflow: hidden; }
  .bar > div { height: 100%; background: var(--primary); transition: width .12s; }
  .bar > div.done { background: var(--green); }
  .mono { font-family: var(--mono); font-size: 12px; }
  label.toggle { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 500; cursor: pointer; padding: 7px 10px; border-radius: 8px; background: var(--bg); border: 1px solid var(--border); }
  details { font-size: 12px; color: var(--muted); }
  summary { cursor: pointer; font-weight: 500; color: var(--text); }
</style>
</head>
<body>
<header>
  <div class="brand"><span class="dot" id="sseDot"></span> ZapFox <span class="badge">$safeDevice</span> <span class="badge blue" id="headerHeroBadge">Ember</span></div>
  <div class="meta" id="deviceMeta">Connecting to Android device…</div>
</header>

<div class="wrap">
  <!-- PIN, Security Disconnect, Idle Auto-Lock & 1 Gbps Engine Controls Bar -->
  <div class="bar-card span-all">
    <div class="group">
      <span class="mono">Session PIN:</span>
      <input type="text" id="pinInput" placeholder="6-digit PIN" style="max-width:136px;font-family:var(--mono);" />
      <button id="connectBtn" onclick="connectBridge()">Connect</button>
      <button id="disconnectBtn" class="danger" style="display:none;" onclick="disconnectBridge()">Disconnect</button>
      <span class="meta" id="authStatus"></span>
      <span class="badge pin" id="idleCountdownBadge" style="display:none;">Auto-lock: 15:00</span>
    </div>
    <div class="group">
      <select id="idleSelect" onchange="updateIdleTimeout()" title="Auto-disconnect after inactivity">
        <option value="5">Auto-Lock: 5 min</option>
        <option value="15" selected>Auto-Lock: 15 min</option>
        <option value="30">Auto-Lock: 30 min</option>
        <option value="0">Auto-Lock: Off</option>
      </select>
      <select id="chunkSelect" onchange="updateChunkConfig()" title="Streaming chunk size">
        <option value="0" selected>Smart Auto (Zero-Lag)</option>
        <option value="8388608">8 MB Chunks</option>
        <option value="16777216">16 MB Chunks</option>
        <option value="33554432">32 MB Chunks</option>
        <option value="67108864">64 MB Chunks</option>
      </select>
      <select id="lanesSelect" onchange="updateChunkConfig()" title="Parallel TCP lanes (browser max 6 HTTP/1.1 sockets)">
        <option value="1">1 Lane</option>
        <option value="3">3 Lanes</option>
        <option value="6" selected>6 Lanes • 1 Gbps</option>
      </select>
      <label class="toggle"><input type="checkbox" id="autoDlToggle" checked onchange="savePrefs()" /> Auto-Download</label>
      <button class="sec" id="installDesktopBtn" onclick="installDesktopShortcut()">+ Add to Desktop</button>
    </div>
  </div>

  <!-- Minimal Status & Live Throughput -->
  <section class="hero-stage span-all" id="heroStage">
    <div class="hero-left">
      <div class="hero-profile">
        <div class="accent-square">
          <div class="accent-dot"></div>
        </div>
        <div>
          <span class="badge blue" id="heroMoodPill">STANDBY</span>
          <div class="hero-name" id="heroName">Ember</div>
          <div class="hero-role" id="heroRole">Warm Orange</div>
          <div class="hero-quote" id="heroQuote">Ready for local Wi-Fi transfer.</div>
        </div>
      </div>

      <div class="squad-bar" id="squadBar">
        <button class="squad-btn active" data-hero="shinobi" onclick="selectCompanion('shinobi')"><span class="swatch-dot" style="background:#F97316;"></span>Ember</button>
        <button class="squad-btn" data-hero="soul_blade" onclick="selectCompanion('soul_blade')"><span class="swatch-dot" style="background:#8B5CF6;"></span>Violet</button>
        <button class="squad-btn" data-hero="captain" onclick="selectCompanion('captain')"><span class="swatch-dot" style="background:#F43F5E;"></span>Crimson</button>
        <button class="squad-btn" data-hero="ki_fighter" onclick="selectCompanion('ki_fighter')"><span class="swatch-dot" style="background:#F59E0B;"></span>Amber</button>
      </div>

      <div class="scouter-box">
        <div class="row mono">
          <span id="scouterLabel" style="color:var(--text);font-weight:600;">READY • SMART AUTO × 6 LANES</span>
          <span id="scouterLanes" style="color:var(--muted);">0 active lanes</span>
        </div>
        <div class="scouter-bar"><div class="scouter-fill" id="scouterFill"></div></div>
      </div>
    </div>

    <div class="chart-panel">
      <div class="row">
        <strong style="font-size:13px;font-weight:600;letter-spacing:0.01em;">Multi-Stream Throughput (MB/s)</strong>
        <span class="badge" id="chartEngineBadge">Live</span>
      </div>
      <div class="chart-stats">
        <div class="stat-tile"><div class="stat-label">LIVE SPEED</div><div class="stat-val" id="statLive">0.0 MB/s</div><div class="stat-sub" id="statLiveGbps">0 Mbps</div></div>
        <div class="stat-tile"><div class="stat-label">PEAK SPEED</div><div class="stat-val" id="statPeak">0.0 MB/s</div><div class="stat-sub" id="statPeakGbps">0 Mbps</div></div>
        <div class="stat-tile"><div class="stat-label">AVG ACTIVE</div><div class="stat-val" id="statAvg">0.0 MB/s</div><div class="stat-sub" id="statLanesSub">6-Lane Turbo</div></div>
      </div>
      <div id="rechartsMount"></div>
    </div>
  </section>

  <!-- 1-Click Native PC Helper Banner (2-Way Text + Screenshot Clipboard + Auto-Save) -->
  <div class="bar-card span-all">
    <div style="flex:1;min-width:260px;">
      <strong>Background 2-Way OS Text &amp; Screenshot Clipboard Sync + Direct Auto-Save</strong>
      <div class="meta" style="margin-top:4px;">Run the 1-click zero-install PC Helper so Ctrl+C text and Win+Shift+S screenshots sync automatically in the background between PC and Phone, and incoming phone files auto-save straight into Downloads\ZapFox.</div>
      <details style="margin-top:6px;">
        <summary>Or unlock Browser-only Clipboard Paste in Brave / Chrome</summary>
        <div class="mono" style="margin-top:4px;">Open <code>chrome://flags/#unsafely-treat-insecure-origin-as-secure</code>, add <code id="originHint"></code>, set Enabled, and relaunch.</div>
      </details>
    </div>
    <div class="group">
      <button class="ok" onclick="downloadHelper('windows.bat')">Windows Sync Helper (.bat)</button>
      <button class="sec" onclick="downloadHelper('python.py')">macOS / Linux Helper (.py)</button>
      <button class="sec" onclick="installDesktopShortcut()">Desktop App Shortcut</button>
    </div>
  </div>

  <!-- 1 Gbps Multi-Stream File Transfer -->
  <section class="card">
    <h2>1 Gbps Turbo File Transfer <span class="badge blue" id="turboBadge">Smart Auto × 6 Lanes</span></h2>
    <div class="dropzone" id="dropzone" onclick="document.getElementById('fileInput').click()">
      <strong>Drop large files here or click to stream to Phone</strong>
      <div class="meta" style="margin-top:6px;">Zero-Copy direct storage • Keep-Alive 6 parallel lanes • Smart Receive auto-sorts into Pictures, Movies, Docs &amp; APKs</div>
      <input type="file" id="fileInput" multiple hidden />
    </div>
    <div id="uploadList" class="list"></div>
    <div id="autoDlList" class="list"></div>
    <h2 style="margin-top:4px;">Transfer History &amp; Timestamps <button class="sec" onclick="loadTransfers()">Refresh</button></h2>
    <div id="transferList" class="list"></div>
  </section>

  <!-- Two-Way Text & Image/Screenshot Clipboard Sync -->
  <section class="card">
    <h2>2-Way Text &amp; Screenshot Clipboard <span class="badge green" id="clipSyncStatus">2-Way Live</span></h2>
    <div class="row">
      <label class="toggle"><input type="checkbox" id="autoClipToggle" checked onchange="savePrefs()" /> Auto-Sync PC ⇄ Phone</label>
      <div class="group">
        <span class="meta">Validity:</span>
        <select id="validitySelect" onchange="updateClipValidity()" style="padding:6px 10px;font-size:12px;">
          <option value="1">1 Hour</option>
          <option value="24" selected>24 Hours</option>
          <option value="168">7 Days</option>
          <option value="0">Forever</option>
        </select>
      </div>
    </div>

    <textarea id="clipBox" rows="2" placeholder="Type text or press Ctrl+V anywhere on this page to send screenshots &amp; images straight to Phone…"></textarea>
    <div class="row">
      <button onclick="pushClipboard()">Push Text to Phone</button>
      <button class="sec" onclick="document.getElementById('clipImgInput').click()">Send Image / Screenshot</button>
      <button class="sec" onclick="copyLatestToPc()">Copy Latest to PC</button>
      <input type="file" id="clipImgInput" accept="image/*" hidden />
    </div>
    <div class="img-drop" id="clipImgDrop" onclick="document.getElementById('clipImgInput').click()">
      <strong>Ctrl+V</strong> a screenshot anywhere here, or drop/click an image to sync straight to Phone clipboard
    </div>

    <!-- Filter Chips & Clear Controls -->
    <div class="row">
      <div class="group" id="clipFilterBar">
        <button class="chip active" data-filter="ALL" onclick="setClipFilter('ALL')">All</button>
        <button class="chip" data-filter="PINNED" onclick="setClipFilter('PINNED')">Pinned</button>
        <button class="chip" data-filter="TEXT" onclick="setClipFilter('TEXT')">Text</button>
        <button class="chip" data-filter="IMAGES" onclick="setClipFilter('IMAGES')">Images</button>
      </div>
      <div class="group">
        <button class="sec" style="padding:5px 9px;font-size:12px;" onclick="clearClips(false)">Clear Unpinned</button>
        <button class="danger" style="padding:5px 9px;font-size:12px;" onclick="clearClips(true)">Clear All</button>
      </div>
    </div>

    <div id="clipHistory" class="list"></div>
  </section>
</div>

<script>
const COMPANIONS = {
  shinobi: {
    id: 'shinobi', name: 'Ember', role: 'Warm Orange', aura: 'EMBER',
    primary: '#F97316', accent: '#A1A1AA',
    idle: 'Ready for local Wi-Fi transfer.',
    active: 'Transferring files over LAN…',
    overdrive: 'Streaming at peak local speed.'
  },
  soul_blade: {
    id: 'soul_blade', name: 'Violet', role: 'Deep Purple', aura: 'VIOLET',
    primary: '#8B5CF6', accent: '#A1A1AA',
    idle: 'Ready for local Wi-Fi transfer.',
    active: 'Transferring files over LAN…',
    overdrive: 'Streaming at peak local speed.'
  },
  captain: {
    id: 'captain', name: 'Crimson', role: 'Sharp Rose', aura: 'CRIMSON',
    primary: '#F43F5E', accent: '#A1A1AA',
    idle: 'Ready for local Wi-Fi transfer.',
    active: 'Transferring files over LAN…',
    overdrive: 'Streaming at peak local speed.'
  },
  ki_fighter: {
    id: 'ki_fighter', name: 'Amber', role: 'Golden Ochre', aura: 'AMBER',
    primary: '#F59E0B', accent: '#A1A1AA',
    idle: 'Ready for local Wi-Fi transfer.',
    active: 'Transferring files over LAN…',
    overdrive: 'Streaming at peak local speed.'
  }
};

let activeCompanionId = 'shinobi';
let chunkSizeBytes = 0;
let parallelStreams = 6;
const urlParams = new URLSearchParams(location.search);
let pendingOnceToken = urlParams.get('once') || '';
let token = urlParams.get('token') || sessionStorage.getItem('zapfox_token') || '';
let isConnected = false;
let idleTimeoutMinutes = 15;
let idleRemainingSec = 0;
let idleTickTimer = null;
let lastKeepAliveSentMs = 0;
let sse = null;
const activeUploads = new Map();
const activeAutoDownloads = new Map();
const autoDownloadedIds = new Set();
let transfersMap = new Map();
let clipboardEntries = [];
let clipFilter = 'ALL';
let lastSyncedClip = '';
let clipPollTimer = null;

// Rolling 40-point (20s) real-time MB/s telemetry buffer
let telemetryPoints = Array.from({ length: 40 }, (_, i) => ({
  t: (i - 39) * 0.5 + 's', total: 0, lane1: 0, lane2: 0, lane3: 0, activeLanes: 0
}));
let peakSpeedMBps = 0;
let rechartsRoot = null;

document.getElementById('pinInput').value = token && !token.startsWith('pc_') ? token : '';
document.getElementById('originHint').textContent = location.origin;
document.getElementById('autoDlToggle').checked = localStorage.getItem('beam_autodl') !== '0';
document.getElementById('autoClipToggle').checked = localStorage.getItem('beam_autoclip') !== '0';

let deferredInstallPrompt = null;
window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault();
  deferredInstallPrompt = e;
  const btn = document.getElementById('installDesktopBtn');
  if (btn) btn.textContent = '+ Install App';
});
if ('serviceWorker' in navigator) {
  navigator.serviceWorker.register('/sw.js').catch(() => {});
}

async function installDesktopShortcut() {
  if (deferredInstallPrompt) {
    deferredInstallPrompt.prompt();
    try { await deferredInstallPrompt.userChoice; } catch (e) {}
    deferredInstallPrompt = null;
    return;
  }
  if (!token) { alert('Enter your 6-digit PIN first so the Desktop shortcut auto-connects.'); return; }
  const isWin = /Win/i.test(navigator.platform || navigator.userAgent || '');
  const endpoint = isWin ? '/api/v1/shortcut/windows.bat' : '/api/v1/shortcut/linux.desktop';
  location.href = endpoint + '?token=' + encodeURIComponent(token);
  document.getElementById('authStatus').textContent = isWin
    ? 'Downloaded Desktop Shortcut installer (.bat) — double-click once to pin ZapFox to Desktop!'
    : 'Downloaded ZapFox.desktop launcher — place on Desktop to open in standalone app mode.';
}

function fmtGbps(mbps) {
  const bits = (Number(mbps) || 0) * 8;
  return bits >= 1000 ? (bits / 1000).toFixed(2) + ' Gbps' : Math.round(bits) + ' Mbps';
}

function fmtDateTime(ms) {
  if (!ms) return '';
  const d = new Date(ms);
  const now = new Date();
  const sameDay = d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth() && d.getDate() === now.getDate();
  const t = d.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  return sameDay ? 'Today, ' + t : d.toLocaleDateString([], { month: 'short', day: 'numeric' }) + ', ' + t;
}

function fmtDuration(startMs, endMs) {
  const diff = Math.max(0, (endMs || 0) - (startMs || 0));
  if (diff < 1000) return '<1s';
  const s = diff / 1000;
  if (s < 60) return s.toFixed(1) + 's';
  return Math.floor(s / 60) + 'm ' + Math.round(s % 60) + 's';
}

function fmtExpiry(expiresAt, isPinned) {
  if (isPinned) return 'Pinned • Kept Forever';
  if (!expiresAt || expiresAt <= 0) return 'Kept Forever';
  const remMin = Math.max(1, Math.round((expiresAt - Date.now()) / 60000));
  if (remMin < 60) return 'Expires in ' + remMin + 'm';
  if (remMin < 1440) return 'Expires in ' + Math.round(remMin / 60) + 'h';
  return 'Expires in ' + Math.round(remMin / 1440) + 'd';
}

function applyCompanionTheme(id) {
  const c = COMPANIONS[id] || COMPANIONS.shinobi;
  activeCompanionId = c.id;
  document.documentElement.style.setProperty('--primary', c.primary);
  document.documentElement.style.setProperty('--accent', c.accent);
  const avatarImg = document.getElementById('heroAvatarImg');
  if (avatarImg) avatarImg.src = '/api/v1/companion/avatar/' + c.id;
  document.getElementById('heroName').textContent = c.name;
  document.getElementById('heroRole').textContent = c.role;
  document.getElementById('headerHeroBadge').textContent = c.name;
  document.querySelectorAll('.squad-btn').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.hero === c.id);
  });
  updateHeroEnergyHud();
  renderThroughputGraph();
}

async function selectCompanion(id) {
  applyCompanionTheme(id);
  if (!token) return;
  try {
    await api('/api/v1/companion', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ companionId: id })
    });
  } catch (e) {}
}

function pushTelemetryPoint(totalMBps, l1, l2, l3, activeLanes) {
  const total = Math.max(0, Number(totalMBps) || 0);
  if (total > peakSpeedMBps) peakSpeedMBps = total;
  const nowLabel = new Date().toLocaleTimeString([], { minute: '2-digit', second: '2-digit' });
  telemetryPoints = telemetryPoints.slice(1).concat([{
    t: nowLabel,
    total: Number(total.toFixed(2)),
    lane1: Number((l1 || 0).toFixed(2)),
    lane2: Number((l2 || 0).toFixed(2)),
    lane3: Number((l3 || 0).toFixed(2)),
    activeLanes: activeLanes || 0
  }]);
  updateHeroEnergyHud();
  renderThroughputGraph();
}

function updateHeroEnergyHud() {
  const c = COMPANIONS[activeCompanionId] || COMPANIONS.shinobi;
  const last = telemetryPoints[telemetryPoints.length - 1] || { total: 0, activeLanes: 0 };
  const activeVals = telemetryPoints.filter(p => p.total > 0.05).map(p => p.total);
  const avg = activeVals.length ? (activeVals.reduce((a, b) => a + b, 0) / activeVals.length) : 0;

  document.getElementById('statLive').textContent = last.total.toFixed(1) + ' MB/s';
  document.getElementById('statLiveGbps').textContent = fmtGbps(last.total);
  document.getElementById('statPeak').textContent = peakSpeedMBps.toFixed(1) + ' MB/s';
  document.getElementById('statPeakGbps').textContent = fmtGbps(peakSpeedMBps);
  document.getElementById('statAvg').textContent = avg.toFixed(1) + ' MB/s';
  document.getElementById('statLanesSub').textContent = parallelStreams + '-Lane Turbo';

  const stage = document.getElementById('heroStage');
  const isOverdrive = last.total >= 25;
  const isActive = last.total > 0.1;
  stage.classList.toggle('active', isActive);
  stage.classList.toggle('overdrive', isOverdrive);

  document.getElementById('heroMoodPill').textContent = isOverdrive
    ? 'HIGH SPEED'
    : (isActive ? 'TRANSFERRING' : 'STANDBY');
  document.getElementById('heroQuote').textContent = isOverdrive ? c.overdrive : (isActive ? c.active : c.idle);
  const chunkLabel = chunkSizeBytes > 0 ? Math.round(chunkSizeBytes / 1048576) + ' MB' : 'SMART AUTO';
  document.getElementById('scouterLabel').textContent = isActive
    ? last.total.toFixed(1) + ' MB/s (' + fmtGbps(last.total) + ')'
    : 'READY • ' + chunkLabel + ' × ' + parallelStreams + ' LANES';
  document.getElementById('scouterLanes').textContent = (last.activeLanes || 0) + ' active lanes';
  const pct = isActive ? Math.min(100, Math.max(10, (last.total / 125) * 100)) : 6;
  document.getElementById('scouterFill').style.width = pct.toFixed(0) + '%';
}

function renderThroughputGraph() {
  const mount = document.getElementById('rechartsMount');
  const c = COMPANIONS[activeCompanionId] || COMPANIONS.shinobi;
  if (window.React && window.ReactDOM && window.Recharts) {
    document.getElementById('chartEngineBadge').textContent = 'Live';
    const e = React.createElement;
    const { ResponsiveContainer, AreaChart, Area, XAxis, YAxis, CartesianGrid, Tooltip } = window.Recharts;
    const chartEl = e(ResponsiveContainer, { width: '100%', height: 176 },
      e(AreaChart, { data: telemetryPoints, margin: { top: 6, right: 10, left: -12, bottom: 0 } },
        e(CartesianGrid, { strokeDasharray: '3 3', stroke: '#27272A' }),
        e(XAxis, { dataKey: 't', stroke: '#71717A', tick: { fontSize: 10 }, minTickGap: 28 }),
        e(YAxis, { stroke: '#71717A', tick: { fontSize: 10 }, unit: ' MB/s', width: 60 }),
        e(Tooltip, {
          contentStyle: { background: '#111113', border: '1px solid #3F3F46', borderRadius: 8, fontSize: 12 },
          labelStyle: { color: '#A1A1AA' }
        }),
        e(Area, { type: 'monotone', dataKey: 'total', name: 'Total MB/s', stroke: c.primary, strokeWidth: 2, fill: c.primary, fillOpacity: 0.12, isAnimationActive: false }),
        e(Area, { type: 'monotone', dataKey: 'lane1', name: 'Lanes 1-2', stroke: '#71717A', strokeWidth: 1.2, strokeDasharray: '4 3', fill: 'none', isAnimationActive: false }),
        e(Area, { type: 'monotone', dataKey: 'lane2', name: 'Lanes 3-4', stroke: '#52525B', strokeWidth: 1.2, strokeDasharray: '4 3', fill: 'none', isAnimationActive: false })
      )
    );
    if (!rechartsRoot && ReactDOM.createRoot) rechartsRoot = ReactDOM.createRoot(mount);
    if (rechartsRoot) rechartsRoot.render(chartEl);
    return;
  }

  document.getElementById('chartEngineBadge').textContent = 'Offline Live';
  const w = mount.clientWidth || 480;
  const h = 176;
  const padL = 44, padR = 10, padT = 10, padB = 22;
  const pw = Math.max(10, w - padL - padR);
  const ph = Math.max(10, h - padT - padB);
  const maxV = Math.max(10, ...telemetryPoints.map(p => p.total));
  const stepX = pw / (telemetryPoints.length - 1);
  const yOf = v => padT + ph - (Math.min(v, maxV) / maxV) * ph;
  const pathFor = key => telemetryPoints.map((p, i) => (i === 0 ? 'M' : 'L') + (padL + i * stepX).toFixed(1) + ',' + yOf(p[key]).toFixed(1)).join(' ');
  const line = pathFor('total');
  const area = line + ` L${'$'}{(padL + pw).toFixed(1)},${'$'}{(padT + ph).toFixed(1)} L${'$'}{padL},${'$'}{(padT + ph).toFixed(1)} Z`;

  mount.innerHTML = `<svg width="100%" height="${'$'}{h}" viewBox="0 0 ${'$'}{w} ${'$'}{h}">
    <line x1="${'$'}{padL}" y1="${'$'}{padT}" x2="${'$'}{w - padR}" y2="${'$'}{padT}" stroke="#27272A" stroke-dasharray="3 3"/>
    <line x1="${'$'}{padL}" y1="${'$'}{padT + ph / 2}" x2="${'$'}{w - padR}" y2="${'$'}{padT + ph / 2}" stroke="#27272A" stroke-dasharray="3 3"/>
    <line x1="${'$'}{padL}" y1="${'$'}{padT + ph}" x2="${'$'}{w - padR}" y2="${'$'}{padT + ph}" stroke="#27272A"/>
    <text x="${'$'}{padL - 6}" y="${'$'}{padT + 4}" fill="#71717A" font-size="10" text-anchor="end">${'$'}{Math.round(maxV)}</text>
    <text x="${'$'}{padL - 6}" y="${'$'}{padT + ph / 2 + 4}" fill="#71717A" font-size="10" text-anchor="end">${'$'}{Math.round(maxV / 2)}</text>
    <text x="${'$'}{padL - 6}" y="${'$'}{padT + ph + 4}" fill="#71717A" font-size="10" text-anchor="end">0</text>
    <path d="${'$'}{area}" fill="${'$'}{c.primary}" fill-opacity="0.10"/>
    <path d="${'$'}{pathFor('lane1')}" fill="none" stroke="#71717A" stroke-width="1.2" stroke-dasharray="4 3"/>
    <path d="${'$'}{line}" fill="none" stroke="${'$'}{c.primary}" stroke-width="2" stroke-linecap="round"/>
    <text x="${'$'}{padL}" y="${'$'}{h - 4}" fill="#71717A" font-size="10">-20s</text>
    <text x="${'$'}{w - padR}" y="${'$'}{h - 4}" fill="${'$'}{c.primary}" font-size="10" font-weight="600" text-anchor="end">LIVE MB/s</text>
  </svg>`;
}

setInterval(() => {
  let uploadBps = 0, dlBps = 0, lanes = 0;
  for (const s of activeUploads.values()) {
    if (!s.done && !s.paused && s.speed > 0) {
      uploadBps += s.speed;
      lanes += Math.max(1, s.xhrs.size);
    }
  }
  for (const d of activeAutoDownloads.values()) {
    if (d.status === 'DOWNLOADING' && d.speed > 0) {
      dlBps += d.speed;
      lanes += 1;
    }
  }
  const combinedMBps = (uploadBps + dlBps) / 1048576;
  if (combinedMBps > 0.05) {
    const groups = Math.min(3, Math.max(1, Math.ceil(lanes / 2)));
    const perGroup = combinedMBps / groups;
    pushTelemetryPoint(combinedMBps, perGroup, groups >= 2 ? perGroup : 0, groups >= 3 ? perGroup : 0, Math.min(6, lanes));
  }
}, 500);

function savePrefs() {
  localStorage.setItem('beam_autodl', document.getElementById('autoDlToggle').checked ? '1' : '0');
  localStorage.setItem('beam_autoclip', document.getElementById('autoClipToggle').checked ? '1' : '0');
}

function updateChunkConfig() {
  chunkSizeBytes = Number(document.getElementById('chunkSelect').value) || 0;
  parallelStreams = Number(document.getElementById('lanesSelect').value) || 6;
  const label = chunkSizeBytes > 0 ? Math.round(chunkSizeBytes / 1048576) + ' MB' : 'Smart Auto';
  document.getElementById('turboBadge').textContent = label + ' × ' + parallelStreams + ' Lanes';
  updateHeroEnergyHud();
}

function downloadHelper(kind) {
  if (!token) { alert('Enter your 6-digit PIN first.'); return; }
  location.href = '/api/v1/helper/' + kind + '?token=' + encodeURIComponent(token);
}

function headers(extra = {}) { return Object.assign({ 'X-Beam-Token': token }, extra); }

function fmtBytes(b) {
  b = Number(b) || 0;
  if (b < 1024) return b + ' B';
  const u = ['KB','MB','GB','TB']; let i = -1;
  do { b /= 1024; i++; } while (b >= 1024 && i < u.length - 1);
  return b.toFixed(1) + ' ' + u[i];
}

async function api(path, opts = {}) {
  opts.headers = headers(opts.headers || {});
  const res = await fetch(path, opts);
  if (res.status === 401) {
    document.getElementById('authStatus').textContent = 'Invalid PIN — check phone screen.';
    throw new Error('Unauthorized');
  }
  return res;
}

function fmtCountdown(sec) {
  const s = Math.max(0, Math.floor(sec || 0));
  const m = Math.floor(s / 60);
  const r = s % 60;
  return String(m).padStart(2, '0') + ':' + String(r).padStart(2, '0');
}

function renderConnectionUi() {
  const discBtn = document.getElementById('disconnectBtn');
  const connBtn = document.getElementById('connectBtn');
  const badge = document.getElementById('idleCountdownBadge');
  if (discBtn) discBtn.style.display = isConnected ? 'inline-block' : 'none';
  if (connBtn) connBtn.textContent = isConnected ? 'Reconnect' : 'Connect';
  if (badge) {
    if (isConnected && idleTimeoutMinutes > 0 && idleRemainingSec > 0) {
      badge.style.display = 'inline-block';
      badge.textContent = 'Auto-lock: ' + fmtCountdown(idleRemainingSec);
    } else if (isConnected && idleTimeoutMinutes === 0) {
      badge.style.display = 'inline-block';
      badge.textContent = 'Auto-lock: Off';
    } else {
      badge.style.display = 'none';
    }
  }
}

function startIdleCountdownTicker() {
  if (idleTickTimer) clearInterval(idleTickTimer);
  idleTickTimer = setInterval(() => {
    if (!isConnected || idleTimeoutMinutes <= 0) return;
    if (activeUploads.size > 0 || activeAutoDownloads.size > 0) {
      idleRemainingSec = idleTimeoutMinutes * 60;
    } else if (idleRemainingSec > 0) {
      idleRemainingSec = Math.max(0, idleRemainingSec - 1);
    }
    renderConnectionUi();
  }, 1000);
}

function sendActivityKeepAliveThrottled() {
  if (!isConnected || !token || idleTimeoutMinutes <= 0) return;
  idleRemainingSec = idleTimeoutMinutes * 60;
  renderConnectionUi();
  const now = Date.now();
  if (now - lastKeepAliveSentMs < 40000) return;
  lastKeepAliveSentMs = now;
  fetch('/api/v1/keepalive', { method: 'POST', headers: headers() }).catch(() => {});
}
['click', 'keydown', 'dragover'].forEach(evt => window.addEventListener(evt, sendActivityKeepAliveThrottled, { passive: true }));

async function updateIdleTimeout() {
  const sel = document.getElementById('idleSelect');
  const mins = Number(sel ? sel.value : 15);
  idleTimeoutMinutes = mins;
  idleRemainingSec = mins * 60;
  renderConnectionUi();
  if (!isConnected || !token) return;
  try {
    await api('/api/v1/idle-config', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ minutes: mins })
    });
  } catch (e) {}
}

function lockSessionLocally(message) {
  isConnected = false;
  token = '';
  sessionStorage.removeItem('zapfox_token');
  localStorage.removeItem('beam_token');
  if (sse) { try { sse.close(); } catch (e) {} sse = null; }
  if (clipPollTimer) { clearInterval(clipPollTimer); clipPollTimer = null; }
  if (idleTickTimer) { clearInterval(idleTickTimer); idleTickTimer = null; }
  document.getElementById('pinInput').value = '';
  document.getElementById('sseDot').style.background = 'var(--red)';
  document.getElementById('authStatus').textContent = message || 'Disconnected — Phone rotated to a fresh link & PIN.';
  renderConnectionUi();
}

async function disconnectBridge() {
  const curTok = token;
  if (curTok) {
    try {
      await fetch('/api/v1/disconnect', {
        method: 'POST',
        headers: { 'X-Beam-Token': curTok }
      });
    } catch (e) {}
  }
  lockSessionLocally('Disconnected ✓ — Old link & PIN revoked. Tap Share for PC on phone for a new link.');
}

async function redeemOnceAndConnect(onceTok) {
  // Immediately clean ?once= from the browser address bar
  try { history.replaceState({}, document.title, location.pathname); } catch (e) {}
  document.getElementById('authStatus').textContent = 'Verifying 1-click secure link…';
  try {
    const res = await fetch('/api/v1/redeem-once', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ once: onceTok })
    });
    const data = await res.json();
    if (!res.ok || !data.ok || !data.token) {
      document.getElementById('authStatus').textContent = data.error || '1-click link already used or expired — enter 6-digit PIN.';
      return;
    }
    token = data.token;
    sessionStorage.setItem('zapfox_token', token);
    document.getElementById('pinInput').value = '';
    await connectBridge(true);
  } catch (e) {
    document.getElementById('authStatus').textContent = 'Could not verify 1-click link — enter 6-digit PIN.';
  }
}

async function connectBridge(useCurrentToken = false) {
  const typed = document.getElementById('pinInput').value.trim();
  if (!useCurrentToken || typed) {
    token = typed || token;
  }
  if (!token) {
    document.getElementById('authStatus').textContent = 'Enter 6-digit PIN from your phone.';
    return;
  }
  sessionStorage.setItem('zapfox_token', token);
  try {
    const info = await (await api('/api/v1/info')).json();
    isConnected = true;
    if (info.chunkSizeBytes !== undefined) {
      chunkSizeBytes = Number(info.chunkSizeBytes) || 0;
      const sel = document.getElementById('chunkSelect');
      if ([0, 8388608, 16777216, 33554432, 67108864].includes(chunkSizeBytes)) sel.value = String(chunkSizeBytes);
      else { chunkSizeBytes = 0; sel.value = '0'; }
    }
    if (info.parallelStreams >= 1) {
      parallelStreams = Math.min(6, info.parallelStreams);
      const lsel = document.getElementById('lanesSelect');
      if ([1, 3, 6].includes(parallelStreams)) lsel.value = String(parallelStreams);
    }
    if (info.clipboardValidityHours !== undefined) {
      const vsel = document.getElementById('validitySelect');
      if (vsel) vsel.value = String(info.clipboardValidityHours);
    }
    if (info.idleTimeoutMinutes !== undefined) {
      idleTimeoutMinutes = Number(info.idleTimeoutMinutes);
      const isel = document.getElementById('idleSelect');
      if (isel && [0, 5, 15, 30].includes(idleTimeoutMinutes)) isel.value = String(idleTimeoutMinutes);
    }
    idleRemainingSec = info.idleRemainingSec !== undefined ? Number(info.idleRemainingSec) : (idleTimeoutMinutes * 60);
    if (info.activeCompanion && info.activeCompanion.id) applyCompanionTheme(info.activeCompanion.id);
    updateChunkConfig();
    document.getElementById('deviceMeta').textContent =
      info.deviceName + ' • ' + info.ip + ':' + info.port + (info.battery >= 0 ? ' • Battery ' + info.battery + '%' : '');
    document.getElementById('authStatus').textContent = 'Connected ✓';
    renderConnectionUi();
    startIdleCountdownTicker();
    startSse();
    startClipboardAutoWatcher();
    await loadTransfers();
    await loadClipboard();
  } catch (e) {
    isConnected = false;
    renderConnectionUi();
    document.getElementById('authStatus').textContent = 'Connection failed: ' + e.message;
  }
}

function startSse() {
  if (sse) sse.close();
  sse = new EventSource('/api/v1/events?token=' + encodeURIComponent(token));
  sse.addEventListener('connected', () => { document.getElementById('sseDot').style.background = 'var(--green)'; });
  sse.addEventListener('disconnected', (ev) => {
    let reason = 'Session closed on phone.';
    try {
      const d = JSON.parse(ev.data || '{}');
      if (d.reason === 'idle_timeout') reason = 'Auto-locked after inactivity — restart PC Bridge on phone for a fresh link.';
      else if (d.reason === 'rotated') reason = 'Link refreshed on phone — open the new Share for PC link.';
      else if (d.reason === 'user_disconnect') reason = 'Disconnected ✓ — Fresh port & PIN generated on phone.';
    } catch (e) {}
    lockSessionLocally(reason);
  });
  sse.addEventListener('idle', (ev) => {
    try {
      const d = JSON.parse(ev.data || '{}');
      if (d.idleTimeoutMinutes !== undefined) {
        idleTimeoutMinutes = Number(d.idleTimeoutMinutes);
        const isel = document.getElementById('idleSelect');
        if (isel && [0, 5, 15, 30].includes(idleTimeoutMinutes)) isel.value = String(idleTimeoutMinutes);
      }
      if (d.idleRemainingSec !== undefined) idleRemainingSec = Number(d.idleRemainingSec);
      renderConnectionUi();
    } catch (e) {}
  });
  sse.addEventListener('companion', (ev) => {
    const data = JSON.parse(ev.data || '{}');
    if (data.id) applyCompanionTheme(data.id);
  });
  sse.addEventListener('telemetry', (ev) => {
    const t = JSON.parse(ev.data || '{}');
    pushTelemetryPoint(t.totalMBps || 0, t.lane1 || 0, t.lane2 || 0, t.lane3 || 0, t.activeLanes || 0);
  });
  sse.addEventListener('transfer_queued', (ev) => {
    const info = JSON.parse(ev.data || '{}');
    loadTransfers();
    if (document.getElementById('autoDlToggle').checked && info.transferId) {
      autoDownloadFromPhone(info.transferId, info.fileName || 'zapfox_file', info.totalBytes || 0);
    }
  });
  sse.addEventListener('transfer_progress', (ev) => {
    const p = JSON.parse(ev.data || '{}');
    const existing = transfersMap.get(p.transferId);
    if (existing) {
      existing.verifiedOffsetBytes = p.verifiedOffsetBytes ?? existing.verifiedOffsetBytes;
      existing.speedBytesPerSec = p.speedBytesPerSec ?? existing.speedBytesPerSec;
      existing.status = p.status || 'ACTIVE';
      renderTransferList();
    } else {
      loadTransfers();
    }
  });
  sse.addEventListener('transfer_completed', () => loadTransfers());
  sse.addEventListener('transfer_updated', () => loadTransfers());
  sse.addEventListener('clipboard', (ev) => {
    try {
      const data = JSON.parse(ev.data || '{}');
      if (data.origin === 'PHONE' && document.getElementById('autoClipToggle').checked) {
        if (data.type === 'IMAGE' && data.imageUrl) {
          const url = data.imageUrl + (data.imageUrl.includes('?') ? '&' : '?') + 'token=' + encodeURIComponent(token);
          copyImageUrlToPcClipboard(url).then((ok) => {
            setClipBadge(ok ? 'Image Synced ✓' : 'Image from Phone (click Copy)');
          });
        } else if (data.content) {
          lastSyncedClip = data.content;
          writePcClipboardSmart(data.content).then((ok) => {
            setClipBadge(ok ? 'Synced from Phone ✓' : 'From Phone (click Copy)');
          });
        }
      }
    } catch (e) {}
    loadClipboard();
  });
  sse.onerror = () => { document.getElementById('sseDot').style.background = 'var(--amber)'; };
}

async function autoDownloadFromPhone(transferId, fileName, totalBytes) {
  if (autoDownloadedIds.has(transferId) || activeAutoDownloads.has(transferId)) return;
  autoDownloadedIds.add(transferId);
  const downloadUrl = '/api/v1/transfers/' + encodeURIComponent(transferId) + '/download?token=' + encodeURIComponent(token);

  // Zero-RAM direct disk streaming for large files (>= 80 MB) — avoids buffering 500 MB+ in JS Blob RAM!
  if ((Number(totalBytes) || 0) >= 80 * 1048576) {
    const a = document.createElement('a');
    a.href = downloadUrl;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
    return;
  }

  const state = { transferId, fileName, total: totalBytes, received: 0, speed: 0, status: 'DOWNLOADING' };
  activeAutoDownloads.set(transferId, state);
  renderAutoDownloads();
  try {
    const res = await fetch(downloadUrl);
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const hdrLen = Number(res.headers.get('Content-Length') || 0);
    if (hdrLen > 0) state.total = hdrLen;
    const reader = res.body.getReader();
    const chunks = [];
    let lastTime = performance.now();
    let windowBytes = 0;
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      chunks.push(value);
      state.received += value.byteLength;
      windowBytes += value.byteLength;
      const now = performance.now();
      if (now - lastTime >= 200) {
        state.speed = windowBytes / ((now - lastTime) / 1000);
        windowBytes = 0;
        lastTime = now;
        renderAutoDownloads();
      }
    }
    const blob = new Blob(chunks);
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 15000);
    state.status = 'SAVED';
    state.speed = 0;
    state.received = state.total || state.received;
    renderAutoDownloads();
    loadTransfers();
  } catch (e) {
    state.status = 'ERROR: ' + e.message;
    state.speed = 0;
    autoDownloadedIds.delete(transferId);
    renderAutoDownloads();
  }
}

function renderAutoDownloads() {
  const el = document.getElementById('autoDlList');
  if (!activeAutoDownloads.size) { el.innerHTML = ''; return; }
  el.innerHTML = Array.from(activeAutoDownloads.values()).map(d => {
    const pct = d.total > 0 ? Math.min(100, Math.round((d.received / d.total) * 100)) : (d.status === 'SAVED' ? 100 : 0);
    return `<div class="item">
      <div class="row"><strong>↓ ${'$'}{escapeHtml(d.fileName)}</strong><span class="badge ${'$'}{d.status === 'SAVED' ? 'green' : 'blue'}">${'$'}{d.status}</span></div>
      <div class="bar"><div class="${'$'}{d.status === 'SAVED' ? 'done' : ''}" style="width:${'$'}{pct}%"></div></div>
      <div class="mono">Received ${'$'}{fmtBytes(d.received)} / ${'$'}{fmtBytes(d.total)} (${'$'}{pct}%) • ${'$'}{fmtBytes(d.speed)}/s</div>
    </div>`;
  }).join('');
}

async function loadTransfers() {
  const data = await (await api('/api/v1/transfers')).json();
  transfersMap = new Map();
  (data.transfers || []).forEach(t => transfersMap.set(t.transferId, t));
  renderTransferList();
  if (document.getElementById('autoDlToggle').checked) {
    for (const t of (data.transfers || [])) {
      if (t.direction === 'SEND' && t.status === 'QUEUED' && !autoDownloadedIds.has(t.transferId)) {
        autoDownloadFromPhone(t.transferId, t.fileName, t.totalBytes);
      }
    }
  }
}

function renderTransferList() {
  const el = document.getElementById('transferList');
  const list = Array.from(transfersMap.values());
  if (!list.length) {
    el.innerHTML = '<div class="meta">No transfers yet. Send from phone or drop files above.</div>';
    return;
  }
  el.innerHTML = list.map(t => {
    const pct = t.totalBytes > 0 ? Math.min(100, Math.round((t.verifiedOffsetBytes / t.totalBytes) * 100)) : 0;
    const isSend = t.direction === 'SEND';
    const dirLabel = isSend ? 'Phone → PC' : 'PC → Phone';
    const speedTxt = t.speedBytesPerSec > 0 ? ' • ' + fmtBytes(t.speedBytesPerSec) + '/s' : '';
    const tsMs = t.status === 'COMPLETED' ? (t.updatedAt || t.createdAt) : t.createdAt;
    const verb = t.status === 'COMPLETED' ? (isSend ? 'Sent' : 'Received') : 'Started';
    const durTxt = t.status === 'COMPLETED' ? ' • ' + fmtDuration(t.createdAt, t.updatedAt) : '';
    const folderBadge = t.savedFolderLabel ? `<span class="badge green">${'$'}{escapeHtml(t.savedFolderLabel)}</span>` : '';
    const dlBtn = isSend ? `<button class="sec" onclick="autoDownloadedIds.delete('${'$'}{t.transferId}');autoDownloadFromPhone('${'$'}{t.transferId}', ${'$'}{JSON.stringify(t.fileName)}, ${'$'}{t.totalBytes})">Download</button>` : '';
    return `<div class="item">
      <div class="row"><strong>${'$'}{escapeHtml(t.fileName)}</strong><span class="badge ${'$'}{t.status === 'COMPLETED' ? 'green' : 'blue'}">${'$'}{dirLabel} • ${'$'}{t.status}</span></div>
      <div class="row meta"><span>${'$'}{verb} ${'$'}{fmtDateTime(tsMs)}${'$'}{durTxt}</span>${'$'}{folderBadge}</div>
      <div class="bar"><div class="${'$'}{t.status === 'COMPLETED' ? 'done' : ''}" style="width:${'$'}{pct}%"></div></div>
      <div class="row mono"><span>${'$'}{fmtBytes(t.verifiedOffsetBytes)} / ${'$'}{fmtBytes(t.totalBytes)} (${'$'}{pct}%)${'$'}{speedTxt}</span>${'$'}{dlBtn}</div>
    </div>`;
  }).join('');
}

function sendChunkXhr(transferId, offset, blob, state, laneIdx) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    state.xhrs.set(laneIdx, xhr);
    xhr.open('PUT', '/api/v1/transfers/' + encodeURIComponent(transferId) + '/chunk?offset=' + offset);
    xhr.setRequestHeader('X-Beam-Token', token);
    xhr.upload.onprogress = (ev) => {
      if (ev.lengthComputable) {
        state.inFlightBytes.set(offset, ev.loaded);
        updateUploadMetrics(state);
      }
    };
    xhr.onload = () => {
      state.xhrs.delete(laneIdx);
      if (xhr.status >= 200 && xhr.status < 300) {
        state.inFlightBytes.delete(offset);
        state.completedOffsets.add(offset);
        state.completedBytes += blob.size;
        updateUploadMetrics(state);
        resolve();
      } else {
        reject(new Error('HTTP ' + xhr.status));
      }
    };
    xhr.onerror = () => { state.xhrs.delete(laneIdx); reject(new Error('Network interrupted')); };
    xhr.onabort = () => { state.xhrs.delete(laneIdx); reject(new Error('Paused')); };
    xhr.send(blob);
  });
}

function updateUploadMetrics(state) {
  let inflight = 0;
  for (const v of state.inFlightBytes.values()) inflight += v;
  const totalSent = Math.min(state.file.size, state.completedBytes + inflight);
  const now = performance.now();
  const dt = (now - state.lastTick) / 1000;
  if (dt >= 0.25) {
    state.speed = Math.max(0, (totalSent - state.lastBytes) / dt);
    state.lastBytes = totalSent;
    state.lastTick = now;
  }
  state.sentBytes = totalSent;
  renderUploads();
}

async function uploadFileResumable(file, existingKey = null) {
  const key = existingKey || (file.name + '_' + file.size + '_' + file.lastModified);
  let state = activeUploads.get(key) || {
    file, transferId: null, sentBytes: 0, completedBytes: 0, paused: false, done: false,
    speed: 0, lastBytes: 0, lastTick: performance.now(),
    completedOffsets: new Set(), inFlightBytes: new Map(), xhrs: new Map()
  };
  state.paused = false;
  state.error = '';
  state.lastTick = performance.now();
  activeUploads.set(key, state);
  renderUploads();

  try {
    const initRes = await api('/api/v1/transfers/init', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        transferId: state.transferId || key.replace(/[^a-zA-Z0-9_-]/g, '_').slice(0, 48),
        fileName: file.name,
        mimeType: file.type || 'application/octet-stream',
        totalBytes: file.size,
        chunkSizeBytes: chunkSizeBytes,
        peerName: navigator.platform || 'PC Browser'
      })
    });
    const initJson = await initRes.json();
    state.transferId = initJson.transferId;
    const serverChunk = initJson.chunkSizeBytes || chunkSizeBytes || 16777216;
    const doneSet = new Set(initJson.completedOffsets || []);
    state.completedOffsets = doneSet;

    const queue = [];
    let verifiedSum = 0;
    for (let off = 0; off < file.size; off += serverChunk) {
      const end = Math.min(file.size, off + serverChunk);
      if (doneSet.has(off)) verifiedSum += (end - off);
      else queue.push({ offset: off, end });
    }
    state.completedBytes = verifiedSum;
    state.sentBytes = verifiedSum;
    state.lastBytes = verifiedSum;
    renderUploads();

    let nextIdx = 0;
    let firstError = null;
    const workerCount = Math.min(Math.max(1, parallelStreams), Math.max(1, queue.length));

    const worker = async (laneIdx) => {
      while (!state.paused && !firstError) {
        const myIdx = nextIdx++;
        if (myIdx >= queue.length) break;
        const part = queue[myIdx];
        const blob = file.slice(part.offset, part.end);
        try {
          await sendChunkXhr(state.transferId, part.offset, blob, state, laneIdx);
        } catch (err) {
          if (!state.paused) firstError = err;
          break;
        }
      }
    };

    await Promise.all(Array.from({ length: workerCount }, (_, idx) => worker(idx)));
    if (state.paused) { renderUploads(); return; }
    if (firstError) throw firstError;

    const doneRes = await api('/api/v1/transfers/' + encodeURIComponent(state.transferId) + '/complete', { method: 'POST' });
    const doneJson = await doneRes.json();
    state.done = true;
    state.sentBytes = file.size;
    state.speed = 0;
    state.savedFolder = doneJson.savedFolderLabel || 'Downloads/ZapFox';
    renderUploads();
    loadTransfers();
  } catch (e) {
    state.error = e.message || 'Interrupted';
    state.speed = 0;
    renderUploads();
  }
}

function togglePauseUpload(key) {
  const s = activeUploads.get(key);
  if (!s) return;
  if (s.paused || s.error) {
    uploadFileResumable(s.file, key);
  } else {
    s.paused = true;
    for (const xhr of s.xhrs.values()) { try { xhr.abort(); } catch (e) {} }
    s.xhrs.clear();
    renderUploads();
  }
}

function renderUploads() {
  const el = document.getElementById('uploadList');
  if (!activeUploads.size) { el.innerHTML = ''; return; }
  el.innerHTML = Array.from(activeUploads.entries()).map(([key, s]) => {
    const pct = s.file.size > 0 ? Math.min(100, Math.round((s.sentBytes / s.file.size) * 100)) : 100;
    const status = s.done ? 'SAVED → ' + (s.savedFolder || 'Phone') : (s.paused ? 'PAUSED' : (s.error ? 'INTERRUPTED' : 'STREAMING (' + s.xhrs.size + ' lanes)'));
    const speedMbps = s.speed / 1048576;
    const btn = s.done ? '' : `<button class="${'$'}{s.paused || s.error ? 'ok' : 'warn'}" onclick="togglePauseUpload(${'$'}{JSON.stringify(key)})">${'$'}{s.paused || s.error ? 'Resume' : 'Pause'}</button>`;
    return `<div class="item">
      <div class="row"><strong>↑ ${'$'}{escapeHtml(s.file.name)}</strong><span class="badge ${'$'}{s.done ? 'green' : 'blue'}">${'$'}{status}</span></div>
      <div class="bar"><div class="${'$'}{s.done ? 'done' : ''}" style="width:${'$'}{pct}%"></div></div>
      <div class="row mono"><span>${'$'}{fmtBytes(s.sentBytes)} / ${'$'}{fmtBytes(s.file.size)} (${'$'}{pct}%) • ${'$'}{speedMbps.toFixed(1)} MB/s (${'$'}{fmtGbps(speedMbps)})</span>${'$'}{btn}</div>
      ${'$'}{s.error ? '<div class="meta" style="color:var(--amber)">' + escapeHtml(s.error) + ' — click Resume to continue.</div>' : ''}
    </div>`;
  }).join('');
}

const dz = document.getElementById('dropzone');
dz.addEventListener('dragover', e => { e.preventDefault(); dz.classList.add('over'); });
dz.addEventListener('dragleave', () => dz.classList.remove('over'));
dz.addEventListener('drop', e => {
  e.preventDefault(); dz.classList.remove('over');
  if (!token) { alert('Enter your 6-digit PIN and click Connect first.'); return; }
  Array.from(e.dataTransfer.files).forEach(f => uploadFileResumable(f));
});
document.getElementById('fileInput').addEventListener('change', e => {
  if (!token) { alert('Enter your 6-digit PIN and click Connect first.'); return; }
  Array.from(e.target.files).forEach(f => uploadFileResumable(f));
  e.target.value = '';
});

// ================= 2-WAY TEXT & IMAGE/SCREENSHOT CLIPBOARD =================

function setClipBadge(msg) {
  const el = document.getElementById('clipSyncStatus');
  if (el) el.textContent = msg;
}

async function writePcClipboardSmart(text) {
  if (!text) return false;
  if (navigator.clipboard && navigator.clipboard.writeText) {
    try { await navigator.clipboard.writeText(text); return true; } catch (e) {}
  }
  try {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.focus(); ta.select();
    const ok = document.execCommand('copy');
    ta.remove();
    return ok;
  } catch (e) { return false; }
}

async function blobToPngBlob(blob) {
  if (blob.type === 'image/png') return blob;
  const imgUrl = URL.createObjectURL(blob);
  try {
    const img = await new Promise((resolve, reject) => {
      const i = new Image();
      i.onload = () => resolve(i);
      i.onerror = reject;
      i.src = imgUrl;
    });
    const canvas = document.createElement('canvas');
    canvas.width = img.naturalWidth || img.width;
    canvas.height = img.naturalHeight || img.height;
    canvas.getContext('2d').drawImage(img, 0, 0);
    return await new Promise(res => canvas.toBlob(res, 'image/png'));
  } finally {
    URL.revokeObjectURL(imgUrl);
  }
}

async function copyImageUrlToPcClipboard(url) {
  if (!navigator.clipboard || !window.ClipboardItem) return false;
  try {
    const res = await fetch(url);
    if (!res.ok) return false;
    const rawBlob = await res.blob();
    const pngBlob = await blobToPngBlob(rawBlob);
    if (!pngBlob) return false;
    await navigator.clipboard.write([new ClipboardItem({ 'image/png': pngBlob })]);
    return true;
  } catch (e) {
    return false;
  }
}

async function syncPcClipboardToPhoneIfChanged() {
  if (!token || !document.getElementById('autoClipToggle').checked) return;
  if (!document.hasFocus()) return;
  if (!navigator.clipboard || !navigator.clipboard.readText) return;
  try {
    const cur = (await navigator.clipboard.readText() || '').trim();
    if (cur && cur !== lastSyncedClip) {
      lastSyncedClip = cur;
      await api('/api/v1/clipboard', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ content: cur })
      });
      setClipBadge('Synced to Phone ✓');
    }
  } catch (e) {}
}

function startClipboardAutoWatcher() {
  if (clipPollTimer) clearInterval(clipPollTimer);
  clipPollTimer = setInterval(syncPcClipboardToPhoneIfChanged, 1100);
}
window.addEventListener('focus', syncPcClipboardToPhoneIfChanged);

// Global Ctrl+V screenshot / image paste straight to Phone!
window.addEventListener('paste', async (e) => {
  if (!token) return;
  const items = e.clipboardData && e.clipboardData.items ? Array.from(e.clipboardData.items) : [];
  for (const item of items) {
    if (item.type && item.type.startsWith('image/')) {
      const file = item.getAsFile();
      if (file) {
        e.preventDefault();
        await pushImageBlobToPhone(file, file.name || 'PC Screenshot');
        return;
      }
    }
  }
});

async function pushImageBlobToPhone(blob, label = 'PC Screenshot') {
  if (!token) { alert('Enter your 6-digit PIN and click Connect first.'); return; }
  setClipBadge('Uploading image…');
  try {
    const res = await api('/api/v1/clipboard/image', {
      method: 'POST',
      headers: {
        'Content-Type': blob.type || 'image/png',
        'X-Clip-Label': label
      },
      body: blob
    });
    if (!res.ok) throw new Error('HTTP ' + res.status);
    setClipBadge('Image Synced to Phone ✓');
    await loadClipboard();
  } catch (e) {
    setClipBadge('Image sync failed');
  }
}

document.getElementById('clipImgInput').addEventListener('change', async (e) => {
  const f = e.target.files && e.target.files[0];
  if (f) await pushImageBlobToPhone(f, f.name || 'PC Image');
  e.target.value = '';
});

const imgDrop = document.getElementById('clipImgDrop');
imgDrop.addEventListener('dragover', e => { e.preventDefault(); imgDrop.classList.add('over'); });
imgDrop.addEventListener('dragleave', () => imgDrop.classList.remove('over'));
imgDrop.addEventListener('drop', async (e) => {
  e.preventDefault(); imgDrop.classList.remove('over');
  const f = Array.from(e.dataTransfer.files || []).find(file => file.type.startsWith('image/'));
  if (f) await pushImageBlobToPhone(f, f.name || 'PC Image');
});

function setClipFilter(f) {
  clipFilter = f;
  document.querySelectorAll('#clipFilterBar .chip').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.filter === f);
  });
  renderClipboardHistory();
}

async function loadClipboard() {
  const data = await (await api('/api/v1/clipboard')).json();
  clipboardEntries = data.entries || [];
  if (data.validityHours !== undefined) {
    const vsel = document.getElementById('validitySelect');
    if (vsel) vsel.value = String(data.validityHours);
  }
  renderClipboardHistory();
}

function renderClipboardHistory() {
  const el = document.getElementById('clipHistory');
  const list = clipboardEntries.filter(c => {
    if (clipFilter === 'PINNED') return !!c.isPinned;
    if (clipFilter === 'TEXT') return c.type !== 'IMAGE';
    if (clipFilter === 'IMAGES') return c.type === 'IMAGE';
    return true;
  });
  if (!list.length) {
    el.innerHTML = '<div class="meta">No synced clips in this view yet. Copy text or press Ctrl+V with a screenshot!</div>';
    return;
  }
  el.innerHTML = list.map(c => {
    const isImg = c.type === 'IMAGE' && c.imageUrl;
    const pinBadge = c.isPinned ? '<span class="badge pin">PINNED</span>' : '';
    const imgHtml = isImg ? `<img class="clip-thumb" src="${'$'}{c.imageUrl}" alt="${'$'}{escapeHtml(c.content)}" />` : '';
    const copyBtn = isImg
      ? `<button class="sec" onclick="copyEntryImage(${'$'}{JSON.stringify(c.imageUrl)})">Copy Image</button>
         <a href="${'$'}{c.imageUrl}" download="beamclip_${'$'}{c.id}.png" style="text-decoration:none;"><button class="sec" type="button">Save</button></a>`
      : `<button class="sec" onclick="copyText(${'$'}{JSON.stringify(c.content)})">Copy</button>`;
    return `<div class="item ${'$'}{c.isPinned ? 'pinned' : ''}">
      <div class="row">
        <div class="group">
          <span class="badge ${'$'}{c.origin === 'PC' ? 'green' : 'blue'}">${'$'}{c.origin}${'$'}{isImg ? ' • IMG' : ''}</span>
          ${'$'}{pinBadge}
          <span class="meta">${'$'}{fmtDateTime(c.createdAt)}</span>
        </div>
        <div class="group">
          ${'$'}{copyBtn}
          <button class="sec" onclick="togglePinClip(${'$'}{c.id})">${'$'}{c.isPinned ? 'Unpin' : 'Pin'}</button>
          <button class="danger" onclick="deleteClip(${'$'}{c.id})">✕</button>
        </div>
      </div>
      ${'$'}{imgHtml}
      <div style="white-space:pre-wrap;word-break:break-word;font-size:13px;">${'$'}{escapeHtml(c.content)}</div>
      <div class="meta">${'$'}{fmtExpiry(c.expiresAt, c.isPinned)}</div>
    </div>`;
  }).join('');
}

async function pushClipboard() {
  const box = document.getElementById('clipBox');
  const text = box.value.trim();
  if (!text) return;
  lastSyncedClip = text;
  await api('/api/v1/clipboard', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ content: text })
  });
  box.value = '';
  setClipBadge('Pushed to Phone ✓');
  loadClipboard();
}

async function copyLatestToPc() {
  if (!clipboardEntries.length) return;
  const top = clipboardEntries[0];
  if (top.type === 'IMAGE' && top.imageUrl) {
    await copyEntryImage(top.imageUrl);
  } else {
    await copyText(top.content);
  }
}

async function copyText(t) {
  lastSyncedClip = t;
  const ok = await writePcClipboardSmart(t);
  setClipBadge(ok ? 'Copied to PC ✓' : 'Select & Ctrl+C');
}

async function copyEntryImage(url) {
  const ok = await copyImageUrlToPcClipboard(url);
  setClipBadge(ok ? 'Image Copied to PC ✓' : 'Click Save (HTTP clipboard blocked)');
}

async function togglePinClip(id) {
  await api('/api/v1/clipboard/' + id + '/pin', { method: 'POST' });
  loadClipboard();
}

async function deleteClip(id) {
  await api('/api/v1/clipboard/' + id, { method: 'DELETE' });
  loadClipboard();
}

async function clearClips(all) {
  if (all && !confirm('Clear ENTIRE clipboard history including pinned text & images?')) return;
  await api('/api/v1/clipboard/clear', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ all })
  });
  loadClipboard();
}

async function updateClipValidity() {
  const hours = Number(document.getElementById('validitySelect').value);
  await api('/api/v1/clipboard/validity', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ hours })
  });
  setClipBadge('Validity Updated ✓');
  loadClipboard();
}

function escapeHtml(s) {
  return String(s || '').replace(/[&<>"']/g, m => ({ '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;' }[m]));
}

applyCompanionTheme('shinobi');
updateChunkConfig();
renderConnectionUi();
window.addEventListener('load', () => { renderThroughputGraph(); });
if (pendingOnceToken) {
  redeemOnceAndConnect(pendingOnceToken);
} else if (token) {
  connectBridge(true);
}
</script>
</body>
</html>"""
    }
}
