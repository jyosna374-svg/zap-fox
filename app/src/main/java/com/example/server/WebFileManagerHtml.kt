package com.example.server

import org.json.JSONObject

object WebFileManagerHtml {

    fun renderOffline(deviceName: String): String {
        val safeDevice = escapeHtml(deviceName)
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ZapFox File Manager — Offline</title>
<style>
  body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
         background:#09090B; color:#FAFAFA; font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif; padding:24px; }
  .card { max-width:440px; width:100%; background:#111113; border:1px solid #27272A; border-radius:12px; padding:28px; text-align:center; }
  .badge { display:inline-block; padding:4px 10px; border-radius:6px; background:#18181B; border:1px solid #27272A; color:#F87171; font-size:11px; font-weight:600; letter-spacing:0.04em; margin-bottom:14px; }
  h1 { margin:0 0 10px; font-size:20px; font-weight:600; letter-spacing:-0.02em; }
  p { margin:0 0 20px; color:#A1A1AA; line-height:1.5; font-size:14px; }
  button { background:#F97316; color:#18181B; border:0; border-radius:8px; padding:11px 18px; font-weight:600; cursor:pointer; font-size:14px; }
</style>
</head>
<body>
  <div class="card">
    <div class="badge">FTP &amp; FILE MANAGER OFFLINE</div>
    <h1>$safeDevice File Manager is Paused</h1>
    <p>Open <strong>ZapFox</strong> on your phone, switch to the <strong>FTP</strong> tab, and tap <strong>Start Browser File Manager &amp; FTP</strong>, then refresh this page.</p>
    <button onclick="location.reload()">Refresh Page</button>
  </div>
</body>
</html>"""
    }

    fun render(
        deviceName: String,
        folderLabel: String,
        ftpUrl: String,
        anonymousAllowed: Boolean,
        readOnly: Boolean
    ): String {
        val safeDevice = escapeHtml(deviceName)
        val safeFolder = escapeHtml(folderLabel)
        val safeFtpUrl = escapeHtml(ftpUrl)
        val cfgJson = JSONObject().apply {
            put("deviceName", deviceName)
            put("folderLabel", folderLabel)
            put("ftpUrl", ftpUrl)
            put("anonymousAllowed", anonymousAllowed)
            put("readOnly", readOnly)
        }.toString()

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ZapFox File Manager — $safeDevice</title>
<style>
  :root {
    --bg: #09090B;
    --card: #111113;
    --card2: #18181B;
    --border: #27272A;
    --border-strong: #3F3F46;
    --text: #FAFAFA;
    --muted: #A1A1AA;
    --accent: #F97316;
    --accent2: #FB923C;
    --cyan: #A1A1AA;
    --green: #10B981;
    --red: #EF4444;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    background: var(--bg);
    color: var(--text);
    font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
    min-height: 100vh;
  }
  .wrap { max-width: 1120px; margin: 0 auto; padding: 24px 16px 56px; }
  .topbar {
    display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between;
    gap: 14px; padding: 18px 20px; background: var(--card); border: 1px solid var(--border);
    border-radius: 12px; margin-bottom: 14px;
  }
  .brand { display: flex; align-items: center; gap: 12px; }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--green); flex-shrink: 0; }
  .title { font-size: 18px; font-weight: 600; letter-spacing: -0.02em; }
  .sub { font-size: 12px; color: var(--muted); margin-top: 2px; }
  .pills { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
  .pill {
    font-size: 11px; font-weight: 600; padding: 5px 10px; border-radius: 6px;
    background: var(--card2); color: var(--text); border: 1px solid var(--border);
  }
  .pill.green { color: #6EE7B7; }
  .pill.amber { color: #FDBA74; }

  .explorer-bar {
    display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px;
    background: var(--card); border: 1px solid var(--border); border-radius: 12px;
    padding: 12px 16px; margin-bottom: 16px; font-size: 13px; color: var(--muted);
  }
  .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; color: var(--text); font-weight: 500; }

  .btn {
    display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--border);
    background: var(--card2); color: var(--text); border-radius: 8px; padding: 9px 14px;
    font-size: 13px; font-weight: 500; cursor: pointer; text-decoration: none; transition: background 0.12s ease, border-color 0.12s ease;
  }
  .btn:hover { background: #27272A; border-color: var(--border-strong); }
  .btn:disabled { opacity: 0.45; cursor: not-allowed; }
  .btn.active { border-color: var(--accent); background: #2E160A; color: #FED7AA; }
  .btn.primary { background: var(--accent); color: #18181B; border-color: var(--accent); font-weight: 600; }
  .btn.primary:hover { background: var(--accent2); border-color: var(--accent2); }
  .btn.danger { background: #1F1215; color: #FCA5A5; border-color: #4C1D24; }
  .btn.danger:hover { background: #2D161A; }
  .btn.sm { padding: 6px 10px; font-size: 12px; border-radius: 6px; }

  .toolbar {
    display: flex; flex-wrap: wrap; gap: 10px; align-items: center; justify-content: space-between;
    margin-bottom: 12px;
  }
  .crumbs { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: 13px; font-weight: 500; }
  .crumb {
    padding: 6px 10px; border-radius: 6px; background: var(--card); border: 1px solid var(--border);
    color: var(--text); cursor: pointer;
  }
  .crumb:hover { border-color: var(--border-strong); }
  .actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
  .search {
    background: var(--card); border: 1px solid var(--border); color: var(--text);
    border-radius: 8px; padding: 9px 12px; font-size: 13px; min-width: 170px; outline: none;
  }
  .search:focus { border-color: var(--border-strong); }

  .dropzone {
    border: 1px dashed var(--border-strong); border-radius: 12px; padding: 14px 16px; text-align: center;
    color: var(--muted); font-size: 13px; margin-bottom: 14px; background: var(--card);
    transition: border-color 0.12s ease, background 0.12s ease;
  }
  .dropzone.over { border-color: var(--accent); background: #1F140E; color: var(--text); }
  .progress-wrap { display: none; margin-top: 10px; }
  .progress-bar { height: 6px; border-radius: 4px; background: #27272A; overflow: hidden; margin-top: 6px; }
  .progress-fill { height: 100%; width: 0%; background: var(--accent); transition: width 0.1s linear; }

  .panel { background: var(--card); border: 1px solid var(--border); border-radius: 12px; overflow: hidden; }
  .sel-bar {
    display: none; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px;
    padding: 10px 14px; margin-bottom: 12px; border-radius: 8px;
    background: var(--card2);
    border: 1px solid var(--accent);
  }
  .sel-bar.open { display: flex; }
  .sel-count { font-size: 13px; font-weight: 600; color: #FED7AA; }
  .chk {
    width: 16px; height: 16px; accent-color: #F97316; cursor: pointer; flex-shrink: 0;
  }
  .row {
    display: grid; grid-template-columns: 28px minmax(0, 1fr) 110px 150px auto;
    align-items: center; gap: 12px; padding: 10px 16px; border-bottom: 1px solid var(--border);
  }
  .row.selected { background: #1C1613; }
  .row:last-child { border-bottom: 0; }
  .row.head { font-size: 11px; text-transform: uppercase; letter-spacing: 0.06em; color: var(--muted); font-weight: 600; background: var(--card2); }
  .row.item:hover { background: #18181B; }
  .name-cell { display: flex; align-items: center; gap: 12px; min-width: 0; cursor: pointer; }
  .icon-box {
    position: relative; width: 40px; height: 40px; border-radius: 8px; display: flex; align-items: center; justify-content: center;
    font-size: 17px; flex-shrink: 0; background: var(--card2); border: 1px solid var(--border); overflow: hidden;
  }
  .icon-box.dir { color: #E4E4E7; }
  .icon-box.file { color: #FDBA74; }
  .thumb-img { width: 100%; height: 100%; object-fit: cover; display: block; }
  .play-badge {
    position: absolute; bottom: 3px; right: 3px; background: rgba(9,9,11,0.85); color: #FAFAFA;
    border-radius: 4px; font-size: 9px; padding: 2px 4px; font-weight: 700; line-height: 1;
  }
  .fname { font-weight: 700; font-size: 14px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .meta { font-size: 12px; color: var(--muted); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
  .row-actions { display: flex; gap: 6px; justify-content: flex-end; flex-wrap: wrap; }
  .empty { padding: 40px 20px; text-align: center; color: var(--muted); font-size: 14px; grid-column: 1 / -1; }

  .grid-body {
    display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 12px; padding: 14px;
  }
  .gcard {
    position: relative; background: var(--bg); border: 1px solid var(--border); border-radius: 8px; overflow: hidden;
    display: flex; flex-direction: column; transition: border-color 0.12s ease;
  }
  .gcard.selected { border-color: var(--accent); }
  .gcard:hover { border-color: var(--border-strong); }
  .gchk-wrap {
    position: absolute; top: 8px; left: 8px; z-index: 4; background: rgba(9,9,11,0.82);
    border: 1px solid var(--border); border-radius: 6px; padding: 4px; display: flex; align-items: center; justify-content: center;
  }
  .gthumb {
    position: relative; aspect-ratio: 16 / 10; background: var(--card2); display: flex; align-items: center;
    justify-content: center; font-size: 32px; cursor: pointer; overflow: hidden;
  }
  .gthumb .play-badge { bottom: 8px; right: 8px; font-size: 11px; padding: 4px 8px; }
  .ginfo { padding: 10px 12px 12px; display: flex; flex-direction: column; gap: 6px; }
  .gacts { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 2px; }

  .lightbox {
    position: fixed; inset: 0; background: rgba(9, 9, 11, 0.92);
    display: none; align-items: center; justify-content: center; padding: 20px; z-index: 120;
  }
  .lightbox.open { display: flex; }
  .lb-box {
    max-width: 960px; width: 100%; background: var(--card); border: 1px solid var(--border);
    border-radius: 12px; overflow: hidden; display: flex; flex-direction: column;
  }
  .lb-head {
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    padding: 12px 16px; border-bottom: 1px solid var(--border);
  }
  .lb-title-wrap { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .lb-title { font-weight: 800; font-size: 14px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .lb-counter { font-size: 11px; color: var(--muted); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
  .lb-stage-wrap { position: relative; background: #09090B; }
  .lb-stage {
    background: #09090B; display: flex; align-items: center; justify-content: center;
    max-height: 76vh; min-height: 240px; overflow: hidden;
  }
  .lb-stage img, .lb-stage video { max-width: 100%; max-height: 76vh; object-fit: contain; display: block; }
  .lb-stage iframe { width: 100%; height: 74vh; border: 0; background: #18181B; display: block; }
  .lb-nav {
    position: absolute; top: 50%; transform: translateY(-50%); width: 42px; height: 42px;
    border-radius: 8px; border: 1px solid var(--border-strong); background: rgba(17,17,19,0.88);
    color: var(--text); font-size: 22px; font-weight: 600; cursor: pointer; display: flex;
    align-items: center; justify-content: center; transition: background 0.12s ease; z-index: 6;
  }
  .lb-nav:hover { background: var(--accent); border-color: var(--accent); color: #18181B; }
  .lb-nav:disabled { opacity: 0.25; cursor: default; }
  .lb-nav.prev { left: 12px; }
  .lb-nav.next { right: 12px; }

  .auth-card {
    max-width: 400px; margin: 56px auto; background: var(--card); border: 1px solid var(--border);
    border-radius: 12px; padding: 26px; display: none;
  }
  .auth-card h2 { margin: 0 0 6px; font-size: 19px; font-weight: 600; }
  .auth-card p { margin: 0 0 18px; color: var(--muted); font-size: 13px; }
  .field { width: 100%; background: var(--bg); border: 1px solid var(--border); color: var(--text); border-radius: 8px; padding: 11px 13px; font-size: 14px; margin-bottom: 12px; outline: none; }
  .err { color: #FCA5A5; font-size: 13px; margin-bottom: 10px; min-height: 18px; }

  .toast {
    position: fixed; bottom: 20px; right: 20px; background: var(--card2); color: var(--text);
    border: 1px solid var(--border-strong); padding: 11px 16px; border-radius: 8px; font-size: 13px; font-weight: 500;
    opacity: 0; pointer-events: none; transition: opacity 0.15s ease; z-index: 150;
  }
  .toast.show { opacity: 1; }

  @media (max-width: 720px) {
    .row { grid-template-columns: 24px minmax(0, 1fr) auto; }
    .row .hide-sm { display: none; }
    .grid-body { grid-template-columns: repeat(auto-fill, minmax(148px, 1fr)); }
  }
</style>
</head>
<body>
<div class="wrap">
  <div class="topbar">
    <div class="brand">
      <div class="dot"></div>
      <div>
        <div class="title">ZapFox Browser File Manager</div>
        <div class="sub">$safeDevice &bull; Folder: <strong>$safeFolder</strong> &bull; Works directly in Chrome, Brave &amp; Edge</div>
      </div>
    </div>
    <div class="pills">
      <span class="pill green" id="modePill">${if (readOnly) "Read-Only" else "Read &amp; Write"}</span>
      <span class="pill amber">${if (anonymousAllowed) "Zero-Login LAN" else "Password Protected"}</span>
      <a class="btn sm" href="/files/explorer.bat" download="Open_ZapFox_FTP_Explorer.bat">Open in Windows Explorer (.bat)</a>
    </div>
  </div>

  <div class="explorer-bar">
    <div>
      Prefer native Windows File Explorer? Click <strong>Open in Windows Explorer (.bat)</strong> above, or press <strong>Win+E</strong> &rarr; click the Address Bar &rarr; paste <span class="mono">$safeFtpUrl</span>
    </div>
    <button class="btn sm" id="copyFtpBtn">Copy FTP Path</button>
  </div>

  <div class="auth-card" id="authCard">
    <h2>Sign in to $safeDevice</h2>
    <p>This ZapFox folder is password-protected. Enter the FTP username and password shown on your phone.</p>
    <div class="err" id="authErr"></div>
    <input class="field" id="authUser" placeholder="Username" autocomplete="username" />
    <input class="field" id="authPass" type="password" placeholder="Password" autocomplete="current-password" />
    <button class="btn primary" style="width:100%;justify-content:center" id="authSubmit">Unlock Folder</button>
  </div>

  <div id="mainApp" style="display:none">
    <div class="toolbar">
      <div class="crumbs" id="crumbs"></div>
      <div class="actions">
        <input class="search" id="searchInput" placeholder="Filter this folder..." />
        <select class="search" id="sortSelect" style="min-width:132px" aria-label="Sort files by">
          <option value="name">Sort: Name</option>
          <option value="size">Sort: Size</option>
          <option value="date">Sort: Modified</option>
        </select>
        <button class="btn sm" id="sortDirBtn" title="Toggle sort direction" aria-label="Toggle sort direction">&#8593; Asc</button>
        <button class="btn sm active" id="viewListBtn" title="List View">List</button>
        <button class="btn sm" id="viewGridBtn" title="Thumbnail Grid View">Grid</button>
        <button class="btn" id="refreshBtn">Refresh</button>
        <a class="btn" id="zipFolderBtn" href="#">Download Folder (.zip)</a>
        <button class="btn" id="mkdirBtn">+ New Folder</button>
        <button class="btn primary" id="uploadBtn">Upload Files</button>
        <input type="file" id="fileInput" multiple style="display:none" />
      </div>
    </div>

    <div class="dropzone" id="dropzone">
      <span id="dropText">Drag &amp; drop files here to upload straight into this phone folder, or click <strong>Upload Files</strong>.</span>
      <div class="progress-wrap" id="progressWrap">
        <div id="progressLabel" style="font-size:12px;color:#F8FAFC;font-weight:700">Uploading...</div>
        <div class="progress-bar"><div class="progress-fill" id="progressFill"></div></div>
      </div>
    </div>

    <div class="sel-bar" id="selBar">
      <div class="sel-count" id="selCount">0 selected</div>
      <div class="actions">
        <button class="btn sm" id="selAllBtn">Select All</button>
        <button class="btn sm" id="selClearBtn">Clear</button>
        <button class="btn sm primary" id="batchZipBtn">Download Selected (.zip)</button>
        <button class="btn sm danger" id="batchDeleteBtn">Delete Selected</button>
      </div>
    </div>

    <div class="panel">
      <div class="row head" id="listHeader">
        <div><input type="checkbox" class="chk" id="selectAllChk" title="Select all in folder" /></div>
        <div>Name</div>
        <div class="hide-sm">Size</div>
        <div class="hide-sm">Modified</div>
        <div style="text-align:right">Actions</div>
      </div>
      <div id="listBody"></div>
    </div>
  </div>
</div>

<form id="batchZipForm" method="POST" action="/api/v1/ftp/batch-zip" style="display:none">
  <input type="hidden" name="paths" id="batchZipPaths" />
  <input type="hidden" name="ftok" id="batchZipTok" />
</form>

<div class="lightbox" id="lightbox">
  <div class="lb-box">
    <div class="lb-head">
      <div class="lb-title-wrap">
        <div class="lb-title" id="lbTitle">Preview</div>
        <div class="lb-counter" id="lbCounter"></div>
      </div>
      <div style="display:flex;gap:8px;align-items:center">
        <a class="btn sm" id="lbOpenTab" href="#" target="_blank" rel="noopener" style="display:none">Open Tab</a>
        <a class="btn sm primary" id="lbDownload" href="#">Download</a>
        <button class="btn sm" id="lbClose">Close</button>
      </div>
    </div>
    <div class="lb-stage-wrap" id="lbStageWrap">
      <button class="lb-nav prev" id="lbPrev" title="Previous (Left Arrow)" aria-label="Previous">&#8249;</button>
      <div class="lb-stage" id="lbStage"></div>
      <button class="lb-nav next" id="lbNext" title="Next (Right Arrow)" aria-label="Next">&#8250;</button>
    </div>
  </div>
</div>

<div class="toast" id="toast"></div>

<script>
const CFG = $cfgJson;
const IMG_EXT = new Set(['jpg','jpeg','png','webp','bmp','gif','heic','heif']);
const VID_EXT = new Set(['mp4','mkv','mov','webm','3gp','avi','m4v']);
const PDF_EXT = new Set(['pdf']);

let currentPath = '/';
let currentItems = [];
let selectedPaths = new Set();
let mediaPlaylist = [];
let lightboxIndex = -1;
let lbTouchStartX = 0;
let viewMode = localStorage.getItem('zapfox_view_mode') === 'grid' ? 'grid' : 'list';
let savedSortBy = localStorage.getItem('zapfox_sort_by');
let sortBy = ['name', 'size', 'date'].includes(savedSortBy) ? savedSortBy : 'name';
let sortDir = localStorage.getItem('zapfox_sort_dir') === 'desc' ? 'desc' : 'asc';
let token = sessionStorage.getItem('zapfox_ftp_tok') || '';

const authCard = document.getElementById('authCard');
const mainApp = document.getElementById('mainApp');
const listHeader = document.getElementById('listHeader');
const listBody = document.getElementById('listBody');
const crumbsEl = document.getElementById('crumbs');
const searchInput = document.getElementById('searchInput');
const sortSelect = document.getElementById('sortSelect');
const sortDirBtn = document.getElementById('sortDirBtn');
const viewListBtn = document.getElementById('viewListBtn');
const viewGridBtn = document.getElementById('viewGridBtn');
const selBar = document.getElementById('selBar');
const selCount = document.getElementById('selCount');
const selectAllChk = document.getElementById('selectAllChk');
const batchDeleteBtn = document.getElementById('batchDeleteBtn');
const dropzone = document.getElementById('dropzone');
const fileInput = document.getElementById('fileInput');
const progressWrap = document.getElementById('progressWrap');
const progressLabel = document.getElementById('progressLabel');
const progressFill = document.getElementById('progressFill');
const lightbox = document.getElementById('lightbox');
const lbStage = document.getElementById('lbStage');
const lbStageWrap = document.getElementById('lbStageWrap');
const lbCounter = document.getElementById('lbCounter');
const lbPrev = document.getElementById('lbPrev');
const lbNext = document.getElementById('lbNext');
const toastEl = document.getElementById('toast');

function showToast(msg) {
  toastEl.textContent = msg;
  toastEl.classList.add('show');
  clearTimeout(window._toastTimer);
  window._toastTimer = setTimeout(() => toastEl.classList.remove('show'), 2800);
}

function getExt(name) {
  const i = name.lastIndexOf('.');
  return i >= 0 ? name.slice(i + 1).toLowerCase() : '';
}

function isImageFile(name) { return IMG_EXT.has(getExt(name)); }
function isVideoFile(name) { return VID_EXT.has(getExt(name)); }
function isPdfFile(name) { return PDF_EXT.has(getExt(name)); }
function isMediaFile(name) { return isImageFile(name) || isVideoFile(name); }
function isPreviewableFile(name) { return isMediaFile(name) || isPdfFile(name); }

function fmtBytes(b) {
  if (!b || b <= 0) return '0 B';
  const u = ['B', 'KB', 'MB', 'GB', 'TB'];
  const i = Math.min(Math.floor(Math.log(b) / Math.log(1024)), u.length - 1);
  return (b / Math.pow(1024, i)).toFixed(i === 0 ? 0 : 1) + ' ' + u[i];
}

function fmtDate(ms) {
  if (!ms) return '';
  try { return new Date(ms).toLocaleString(); } catch { return ''; }
}

function joinPath(base, name) {
  const clean = base === '/' ? '' : base.replace(/\/+$/, '');
  return clean + '/' + name;
}

function authHeaders(extra) {
  const h = Object.assign({}, extra || {});
  if (token) h['X-Ftp-Token'] = token;
  return h;
}

function withTokenQuery(url) {
  if (!token) return url;
  return url + (url.includes('?') ? '&' : '?') + 'ftok=' + encodeURIComponent(token);
}

function setViewMode(mode) {
  viewMode = mode;
  localStorage.setItem('zapfox_view_mode', mode);
  viewListBtn.classList.toggle('active', mode === 'list');
  viewGridBtn.classList.toggle('active', mode === 'grid');
  renderItems();
}

viewListBtn.onclick = () => setViewMode('list');
viewGridBtn.onclick = () => setViewMode('grid');

function updateSelectionUi(visiblePaths) {
  const count = selectedPaths.size;
  selBar.classList.toggle('open', count > 0);
  selCount.textContent = count + ' selected';
  const v = visiblePaths || getFilteredItems().map(it => joinPath(currentPath, it.name));
  selectAllChk.checked = v.length > 0 && v.every(p => selectedPaths.has(p));
  selectAllChk.indeterminate = v.some(p => selectedPaths.has(p)) && !selectAllChk.checked;
}

function toggleSelectPath(full, checked) {
  if (checked) selectedPaths.add(full);
  else selectedPaths.delete(full);
  renderItems();
}

function updateSortUi() {
  sortSelect.value = sortBy;
  sortDirBtn.innerHTML = sortDir === 'asc' ? '&#8593; Asc' : '&#8595; Desc';
}

function getFilteredItems() {
  const q = searchInput.value.trim().toLowerCase();
  const dir = sortDir === 'asc' ? 1 : -1;
  return currentItems
    .filter(it => !q || it.name.toLowerCase().includes(q))
    .slice()
    .sort((a, b) => {
      if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
      let cmp = 0;
      if (sortBy === 'size') {
        cmp = (a.sizeBytes || 0) - (b.sizeBytes || 0);
      } else if (sortBy === 'date') {
        cmp = (a.lastModifiedMs || 0) - (b.lastModifiedMs || 0);
      }
      if (cmp === 0) {
        cmp = (a.name || '').localeCompare(b.name || '', undefined, { numeric: true, sensitivity: 'base' });
      }
      return cmp * dir;
    });
}

function renderLightboxAt(idx) {
  if (idx < 0 || idx >= mediaPlaylist.length) return;
  lightboxIndex = idx;
  const { item, full } = mediaPlaylist[idx];
  document.getElementById('lbTitle').textContent = item.name;
  lbCounter.textContent = (idx + 1) + ' / ' + mediaPlaylist.length + '  (Use ← / → keys)';
  lbPrev.style.display = mediaPlaylist.length > 1 ? 'flex' : 'none';
  lbNext.style.display = mediaPlaylist.length > 1 ? 'flex' : 'none';
  lbPrev.disabled = idx <= 0;
  lbNext.disabled = idx >= mediaPlaylist.length - 1;
  document.getElementById('lbDownload').href = withTokenQuery('/api/v1/ftp/get?path=' + encodeURIComponent(full));
  lbStage.innerHTML = '';
  const inlineUrl = withTokenQuery('/api/v1/ftp/get?inline=1&path=' + encodeURIComponent(full));
  const openTabBtn = document.getElementById('lbOpenTab');
  if (isPdfFile(item.name)) {
    openTabBtn.style.display = 'inline-flex';
    openTabBtn.href = inlineUrl;
    const frame = document.createElement('iframe');
    frame.src = inlineUrl;
    frame.title = item.name;
    lbStage.appendChild(frame);
  } else if (isVideoFile(item.name)) {
    openTabBtn.style.display = 'none';
    const v = document.createElement('video');
    v.src = inlineUrl;
    v.controls = true;
    v.autoplay = true;
    v.playsInline = true;
    lbStage.appendChild(v);
  } else {
    openTabBtn.style.display = 'none';
    const img = document.createElement('img');
    img.src = inlineUrl;
    img.alt = item.name;
    lbStage.appendChild(img);
  }
  lightbox.classList.add('open');
}

function openLightbox(item, full) {
  mediaPlaylist = getFilteredItems()
    .filter(it => !it.isDir && isPreviewableFile(it.name))
    .map(it => ({ item: it, full: joinPath(currentPath, it.name) }));
  const idx = mediaPlaylist.findIndex(m => m.full === full);
  if (idx >= 0) renderLightboxAt(idx);
  else {
    mediaPlaylist = [{ item, full }];
    renderLightboxAt(0);
  }
}

function stepLightbox(delta) {
  if (!lightbox.classList.contains('open')) return;
  const next = lightboxIndex + delta;
  if (next >= 0 && next < mediaPlaylist.length) renderLightboxAt(next);
}

function closeLightbox() {
  lightbox.classList.remove('open');
  lbStage.innerHTML = '';
}
document.getElementById('lbClose').onclick = closeLightbox;
lbPrev.onclick = (e) => { e.stopPropagation(); stepLightbox(-1); };
lbNext.onclick = (e) => { e.stopPropagation(); stepLightbox(1); };
lightbox.addEventListener('click', (e) => { if (e.target === lightbox) closeLightbox(); });
document.addEventListener('keydown', (e) => {
  if (!lightbox.classList.contains('open')) return;
  if (e.key === 'Escape') closeLightbox();
  else if (e.key === 'ArrowLeft') stepLightbox(-1);
  else if (e.key === 'ArrowRight') stepLightbox(1);
});
lbStageWrap.addEventListener('touchstart', (e) => {
  if (e.touches && e.touches.length === 1) lbTouchStartX = e.touches[0].clientX;
}, { passive: true });
lbStageWrap.addEventListener('touchend', (e) => {
  if (!e.changedTouches || e.changedTouches.length !== 1) return;
  const dx = e.changedTouches[0].clientX - lbTouchStartX;
  if (Math.abs(dx) > 52) stepLightbox(dx < 0 ? 1 : -1);
}, { passive: true });

selectAllChk.onchange = () => {
  const visible = getFilteredItems().map(it => joinPath(currentPath, it.name));
  if (selectAllChk.checked) visible.forEach(p => selectedPaths.add(p));
  else visible.forEach(p => selectedPaths.delete(p));
  renderItems();
};
document.getElementById('selAllBtn').onclick = () => {
  getFilteredItems().forEach(it => selectedPaths.add(joinPath(currentPath, it.name)));
  renderItems();
};
document.getElementById('selClearBtn').onclick = () => {
  selectedPaths.clear();
  renderItems();
};
document.getElementById('batchZipBtn').onclick = () => {
  const list = Array.from(selectedPaths);
  if (!list.length) return;
  document.getElementById('batchZipPaths').value = JSON.stringify(list);
  document.getElementById('batchZipTok').value = token || '';
  document.getElementById('batchZipForm').submit();
  showToast('Preparing ZIP for ' + list.length + ' item(s)...');
};
batchDeleteBtn.onclick = async () => {
  if (CFG.readOnly) { showToast('Server is in Read-Only mode'); return; }
  const list = Array.from(selectedPaths);
  if (!list.length) return;
  if (!confirm('Delete ' + list.length + ' selected item(s) from your phone?')) return;
  const res = await fetch('/api/v1/ftp/batch-delete', {
    method: 'POST',
    headers: authHeaders({ 'Content-Type': 'application/json' }),
    body: JSON.stringify({ paths: list })
  });
  const data = await res.json().catch(() => ({}));
  if (res.ok) {
    selectedPaths.clear();
    showToast('Deleted ' + (data.deleted || list.length) + ' item(s)');
    loadDir(currentPath);
  } else {
    showToast(data.error || 'Batch delete failed');
  }
};

function applyReadOnlyUi() {
  if (CFG.readOnly) {
    document.getElementById('mkdirBtn').style.display = 'none';
    document.getElementById('uploadBtn').style.display = 'none';
    batchDeleteBtn.style.display = 'none';
    dropzone.style.display = 'none';
  }
}

document.getElementById('copyFtpBtn').onclick = () => {
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(CFG.ftpUrl).then(() => showToast('Copied ' + CFG.ftpUrl));
  } else {
    prompt('Copy FTP URL for Windows File Explorer:', CFG.ftpUrl);
  }
};

document.getElementById('authSubmit').onclick = async () => {
  const username = document.getElementById('authUser').value.trim();
  const password = document.getElementById('authPass').value;
  document.getElementById('authErr').textContent = '';
  try {
    const res = await fetch('/api/v1/ftp/auth', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, password })
    });
    const data = await res.json();
    if (!res.ok) {
      document.getElementById('authErr').textContent = data.error || 'Invalid username or password';
      return;
    }
    token = data.token || '';
    sessionStorage.setItem('zapfox_ftp_tok', token);
    authCard.style.display = 'none';
    mainApp.style.display = 'block';
    loadDir('/');
  } catch (e) {
    document.getElementById('authErr').textContent = 'Connection error — ensure phone is on the same Wi-Fi.';
  }
};

document.getElementById('authPass').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') document.getElementById('authSubmit').click();
});

async function loadDir(path) {
  try {
    const res = await fetch('/api/v1/ftp/list?path=' + encodeURIComponent(path), { headers: authHeaders() });
    if (res.status === 401) {
      sessionStorage.removeItem('zapfox_ftp_tok');
      token = '';
      mainApp.style.display = 'none';
      authCard.style.display = 'block';
      return;
    }
    if (res.status === 503) {
      location.reload();
      return;
    }
    const data = await res.json();
    if (!res.ok) {
      showToast(data.error || 'Could not open folder');
      return;
    }
    currentPath = data.path || '/';
    currentItems = data.items || [];
    selectedPaths.clear();
    authCard.style.display = 'none';
    mainApp.style.display = 'block';
    renderCrumbs();
    renderItems();
    document.getElementById('zipFolderBtn').href = withTokenQuery('/api/v1/ftp/zip?path=' + encodeURIComponent(currentPath));
  } catch (e) {
    showToast('Unable to reach phone — check Wi-Fi connection');
  }
}

function renderCrumbs() {
  crumbsEl.innerHTML = '';
  const rootBtn = document.createElement('button');
  rootBtn.className = 'crumb';
  rootBtn.textContent = CFG.folderLabel || 'Root';
  rootBtn.onclick = () => loadDir('/');
  crumbsEl.appendChild(rootBtn);

  const parts = currentPath.split('/').filter(Boolean);
  let acc = '';
  parts.forEach((p) => {
    acc += '/' + p;
    const target = acc;
    const sep = document.createElement('span');
    sep.textContent = '/';
    sep.style.color = '#64748B';
    crumbsEl.appendChild(sep);

    const b = document.createElement('button');
    b.className = 'crumb';
    b.textContent = p;
    b.onclick = () => loadDir(target);
    crumbsEl.appendChild(b);
  });
}

function buildVisualElement(item, full, isGrid) {
  const box = document.createElement('div');
  box.className = isGrid ? 'gthumb' : ('icon-box ' + (item.isDir ? 'dir' : 'file'));
  if (item.isDir) {
    box.textContent = '📁';
    return box;
  }
  if (isMediaFile(item.name)) {
    const img = document.createElement('img');
    img.className = 'thumb-img';
    img.loading = 'lazy';
    img.alt = item.name;
    img.src = withTokenQuery('/api/v1/ftp/thumb?path=' + encodeURIComponent(full));
    img.onerror = () => {
      box.textContent = isVideoFile(item.name) ? '🎬' : '🖼️';
    };
    box.appendChild(img);
    if (isVideoFile(item.name)) {
      const badge = document.createElement('span');
      badge.className = 'play-badge';
      badge.textContent = '▶';
      box.appendChild(badge);
    }
    return box;
  }
  if (isPdfFile(item.name)) {
    box.textContent = 'PDF';
    box.style.fontSize = isGrid ? '18px' : '11px';
    box.style.fontWeight = '700';
    box.style.letterSpacing = '0.04em';
    return box;
  }
  box.textContent = '📄';
  return box;
}

function createItemActionButtons(item, full, compact) {
  const frag = document.createDocumentFragment();
  const sz = compact ? 'btn sm' : 'btn sm';
  if (item.isDir) {
    const openBtn = document.createElement('button');
    openBtn.className = sz;
    openBtn.textContent = 'Open';
    openBtn.onclick = () => loadDir(full);
    frag.appendChild(openBtn);

    const zipBtn = document.createElement('a');
    zipBtn.className = sz;
    zipBtn.textContent = 'ZIP';
    zipBtn.href = withTokenQuery('/api/v1/ftp/zip?path=' + encodeURIComponent(full));
    frag.appendChild(zipBtn);
  } else {
    if (isPreviewableFile(item.name)) {
      const prevBtn = document.createElement('button');
      prevBtn.className = sz;
      prevBtn.textContent = 'Preview';
      prevBtn.onclick = () => openLightbox(item, full);
      frag.appendChild(prevBtn);
    }
    const dlBtn = document.createElement('a');
    dlBtn.className = sz + ' primary';
    dlBtn.textContent = 'Download';
    dlBtn.href = withTokenQuery('/api/v1/ftp/get?path=' + encodeURIComponent(full));
    frag.appendChild(dlBtn);
  }

  if (!CFG.readOnly) {
    const renBtn = document.createElement('button');
    renBtn.className = sz;
    renBtn.textContent = 'Rename';
    renBtn.onclick = async () => {
      const next = prompt('Rename "' + item.name + '" to:', item.name);
      if (!next || !next.trim() || next.trim() === item.name) return;
      const dst = joinPath(currentPath, next.trim().replace(/[\\/]/g, '_'));
      const res = await fetch('/api/v1/ftp/rename', {
        method: 'POST',
        headers: authHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify({ from: full, to: dst })
      });
      if (res.ok) { showToast('Renamed to ' + next.trim()); loadDir(currentPath); }
      else showToast('Rename failed');
    };
    frag.appendChild(renBtn);

    const delBtn = document.createElement('button');
    delBtn.className = sz + ' danger';
    delBtn.textContent = 'Delete';
    delBtn.onclick = async () => {
      if (!confirm('Delete "' + item.name + '" from your phone?')) return;
      const res = await fetch('/api/v1/ftp/delete', {
        method: 'POST',
        headers: authHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify({ path: full })
      });
      if (res.ok) { showToast('Deleted ' + item.name); loadDir(currentPath); }
      else showToast('Delete failed');
    };
    frag.appendChild(delBtn);
  }
  return frag;
}

function renderItems() {
  const q = searchInput.value.trim().toLowerCase();
  listBody.innerHTML = '';
  const isGrid = viewMode === 'grid';
  listHeader.style.display = isGrid ? 'none' : 'grid';
  listBody.className = isGrid ? 'grid-body' : '';

  if (currentPath !== '/') {
    const parts = currentPath.split('/').filter(Boolean);
    parts.pop();
    const parent = '/' + parts.join('/');
    if (isGrid) {
      const upCard = document.createElement('div');
      upCard.className = 'gcard';
      const th = document.createElement('div');
      th.className = 'gthumb';
      th.textContent = '↩';
      th.onclick = () => loadDir(parent || '/');
      const info = document.createElement('div');
      info.className = 'ginfo';
      const lbl = document.createElement('div');
      lbl.className = 'fname';
      lbl.textContent = '.. (Parent Folder)';
      info.appendChild(lbl);
      upCard.append(th, info);
      listBody.appendChild(upCard);
    } else {
      const upRow = document.createElement('div');
      upRow.className = 'row item';
      const cell = document.createElement('div');
      cell.className = 'name-cell';
      cell.onclick = () => loadDir(parent || '/');
      const icon = document.createElement('div');
      icon.className = 'icon-box dir';
      icon.textContent = '↩';
      const lbl = document.createElement('div');
      lbl.className = 'fname';
      lbl.textContent = '.. (Parent Folder)';
      cell.append(icon, lbl);
      upRow.append(document.createElement('div'), cell, document.createElement('div'), document.createElement('div'), document.createElement('div'));
      listBody.appendChild(upRow);
    }
  }

  const filtered = getFilteredItems();
  updateSelectionUi(filtered.map(it => joinPath(currentPath, it.name)));
  if (filtered.length === 0) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    empty.textContent = q ? 'No matching files in this folder.' : 'This folder is empty. Drag files above to upload.';
    listBody.appendChild(empty);
    return;
  }

  filtered.forEach((item) => {
    const full = joinPath(currentPath, item.name);
    const isSel = selectedPaths.has(full);
    const onPrimaryTap = () => {
      if (item.isDir) loadDir(full);
      else if (isPreviewableFile(item.name)) openLightbox(item, full);
      else window.location.href = withTokenQuery('/api/v1/ftp/get?path=' + encodeURIComponent(full));
    };

    const chk = document.createElement('input');
    chk.type = 'checkbox';
    chk.className = 'chk';
    chk.checked = isSel;
    chk.title = 'Select ' + item.name;
    chk.onclick = (e) => e.stopPropagation();
    chk.onchange = () => toggleSelectPath(full, chk.checked);

    if (isGrid) {
      const card = document.createElement('div');
      card.className = 'gcard' + (isSel ? ' selected' : '');
      const chkWrap = document.createElement('div');
      chkWrap.className = 'gchk-wrap';
      chkWrap.appendChild(chk);
      const visual = buildVisualElement(item, full, true);
      visual.onclick = onPrimaryTap;
      const info = document.createElement('div');
      info.className = 'ginfo';
      const fname = document.createElement('div');
      fname.className = 'fname';
      fname.textContent = item.name;
      fname.title = item.name;
      const meta = document.createElement('div');
      meta.className = 'meta';
      meta.textContent = item.isDir ? 'Folder' : fmtBytes(item.sizeBytes);
      const acts = document.createElement('div');
      acts.className = 'gacts';
      acts.appendChild(createItemActionButtons(item, full, true));
      info.append(fname, meta, acts);
      card.append(chkWrap, visual, info);
      listBody.appendChild(card);
    } else {
      const row = document.createElement('div');
      row.className = 'row item' + (isSel ? ' selected' : '');
      const chkCell = document.createElement('div');
      chkCell.appendChild(chk);
      const nameCell = document.createElement('div');
      nameCell.className = 'name-cell';
      nameCell.onclick = onPrimaryTap;
      const visual = buildVisualElement(item, full, false);
      const fname = document.createElement('div');
      fname.className = 'fname';
      fname.textContent = item.name;
      fname.title = item.name;
      nameCell.append(visual, fname);
      const sizeEl = document.createElement('div');
      sizeEl.className = 'meta hide-sm';
      sizeEl.textContent = item.isDir ? 'Folder' : fmtBytes(item.sizeBytes);
      const modEl = document.createElement('div');
      modEl.className = 'meta hide-sm';
      modEl.textContent = fmtDate(item.lastModifiedMs);
      const acts = document.createElement('div');
      acts.className = 'row-actions';
      acts.appendChild(createItemActionButtons(item, full, false));
      row.append(chkCell, nameCell, sizeEl, modEl, acts);
      listBody.appendChild(row);
    }
  });
}

searchInput.addEventListener('input', renderItems);
sortSelect.addEventListener('change', () => {
  sortBy = sortSelect.value;
  localStorage.setItem('zapfox_sort_by', sortBy);
  updateSortUi();
  renderItems();
});
sortDirBtn.onclick = () => {
  sortDir = sortDir === 'asc' ? 'desc' : 'asc';
  localStorage.setItem('zapfox_sort_dir', sortDir);
  updateSortUi();
  renderItems();
};
document.getElementById('refreshBtn').onclick = () => loadDir(currentPath);

document.getElementById('mkdirBtn').onclick = async () => {
  const name = prompt('New folder name:');
  if (!name || !name.trim()) return;
  const target = joinPath(currentPath, name.trim().replace(/[\\/]/g, '_'));
  const res = await fetch('/api/v1/ftp/mkdir', {
    method: 'POST',
    headers: authHeaders({ 'Content-Type': 'application/json' }),
    body: JSON.stringify({ path: target })
  });
  if (res.ok) { showToast('Created folder ' + name.trim()); loadDir(currentPath); }
  else showToast('Could not create folder');
};

document.getElementById('uploadBtn').onclick = () => fileInput.click();
fileInput.onchange = () => {
  if (fileInput.files && fileInput.files.length > 0) uploadFiles(Array.from(fileInput.files));
  fileInput.value = '';
};

['dragenter', 'dragover'].forEach(ev => dropzone.addEventListener(ev, (e) => {
  e.preventDefault();
  dropzone.classList.add('over');
}));
['dragleave', 'drop'].forEach(ev => dropzone.addEventListener(ev, (e) => {
  e.preventDefault();
  dropzone.classList.remove('over');
}));
dropzone.addEventListener('drop', (e) => {
  const files = e.dataTransfer && e.dataTransfer.files ? Array.from(e.dataTransfer.files) : [];
  if (files.length > 0) uploadFiles(files);
});

async function uploadFiles(files) {
  if (CFG.readOnly) { showToast('Server is in Read-Only mode'); return; }
  progressWrap.style.display = 'block';
  let doneCount = 0;
  for (let i = 0; i < files.length; i++) {
    const file = files[i];
    const ok = await uploadSingleFile(file, i + 1, files.length);
    if (ok) doneCount++;
  }
  progressWrap.style.display = 'none';
  progressFill.style.width = '0%';
  showToast('Uploaded ' + doneCount + ' of ' + files.length + ' file(s)');
  loadDir(currentPath);
}

function uploadSingleFile(file, idx, total) {
  return new Promise((resolve) => {
    const xhr = new XMLHttpRequest();
    const url = '/api/v1/ftp/upload?path=' + encodeURIComponent(currentPath) + '&name=' + encodeURIComponent(file.name);
    xhr.open('POST', url, true);
    if (token) xhr.setRequestHeader('X-Ftp-Token', token);
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) {
        const pct = Math.round((e.loaded * 100) / e.total);
        progressFill.style.width = pct + '%';
        progressLabel.textContent = 'Uploading (' + idx + '/' + total + '): ' + file.name + ' (' + pct + '%)';
      }
    };
    xhr.onload = () => resolve(xhr.status >= 200 && xhr.status < 300);
    xhr.onerror = () => resolve(false);
    xhr.send(file);
  });
}

applyReadOnlyUi();
updateSortUi();
viewListBtn.classList.toggle('active', viewMode === 'list');
viewGridBtn.classList.toggle('active', viewMode === 'grid');
loadDir('/');
</script>
</body>
</html>"""
    }

    private fun escapeHtml(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }
}
