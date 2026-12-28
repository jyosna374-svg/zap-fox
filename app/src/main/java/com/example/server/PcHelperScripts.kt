package com.example.server

object PcHelperScripts {

    fun windowsBatchHelper(baseUrl: String, pin: String, deviceName: String): String {
        val safeName = deviceName.replace("\"", "").replace("'", "")
        return """@echo off
setlocal
title ZapFox 1 Gbps PC Sync Helper (%COMPUTERNAME%)
echo ====================================================================
echo   ZapFox Native PC Sync Helper:
echo   - Real-Time Two-Way Text ^& Screenshot/Image Clipboard Sync
echo     (Ctrl+C text or Win+Shift+S screenshots sync PC ^<^=^> Phone!)
echo   - Automatic High-Speed File Saving to %USERPROFILE%\Downloads\ZapFox
echo   Connected Device: $safeName ($baseUrl)
echo   Keep this window minimized in the taskbar.
echo ====================================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
"${'$'}ErrorActionPreference='SilentlyContinue'; ^
${'$'}base='$baseUrl'; ${'$'}token='$pin'; ^
${'$'}dlDir=Join-Path ${'$'}env:USERPROFILE 'Downloads\ZapFox'; ^
New-Item -ItemType Directory -Force -Path ${'$'}dlDir | Out-Null; ^
Add-Type -AssemblyName System.Windows.Forms; ^
Add-Type -AssemblyName System.Drawing; ^
${'$'}sync = [hashtable]::Synchronized(@{ lastText = ''; lastImgHash = ''; base = ${'$'}base; token = ${'$'}token; pendingImgPath = ''; pendingText = '' }); ^
${'$'}rs = [runspacefactory]::CreateRunspace(); ${'$'}rs.ApartmentState='STA'; ${'$'}rs.Open(); ^
${'$'}rs.SessionStateProxy.SetVariable('sync', ${'$'}sync); ^
${'$'}psClip = [powershell]::Create(); ${'$'}psClip.Runspace = ${'$'}rs; ^
[void]${'$'}psClip.AddScript({ ^
  Add-Type -AssemblyName System.Windows.Forms; ^
  Add-Type -AssemblyName System.Drawing; ^
  ${'$'}sha = [System.Security.Cryptography.SHA256]::Create(); ^
  while (${'$'}true) { ^
    Start-Sleep -Milliseconds 450; ^
    try { ^
      if (-not [string]::IsNullOrEmpty(${'$'}sync.pendingText)) { ^
        ${'$'}t = ${'$'}sync.pendingText; ${'$'}sync.pendingText = ''; ^
        ${'$'}sync.lastText = ${'$'}t; ^
        [System.Windows.Forms.Clipboard]::SetText(${'$'}t); ^
        continue; ^
      } ^
      if (-not [string]::IsNullOrEmpty(${'$'}sync.pendingImgPath) -and (Test-Path ${'$'}sync.pendingImgPath)) { ^
        ${'$'}p = ${'$'}sync.pendingImgPath; ${'$'}sync.pendingImgPath = ''; ^
        ${'$'}img = [System.Drawing.Image]::FromFile(${'$'}p); ^
        ${'$'}bmp = New-Object System.Drawing.Bitmap(${'$'}img); ^
        ${'$'}img.Dispose(); ^
        ${'$'}ms = New-Object System.IO.MemoryStream; ^
        ${'$'}bmp.Save(${'$'}ms, [System.Drawing.Imaging.ImageFormat]::Png); ^
        ${'$'}h = [BitConverter]::ToString(${'$'}sha.ComputeHash(${'$'}ms.ToArray())).Replace('-','').ToLower(); ^
        ${'$'}ms.Dispose(); ^
        ${'$'}sync.lastImgHash = ${'$'}h; ^
        [System.Windows.Forms.Clipboard]::SetImage(${'$'}bmp); ^
        ${'$'}bmp.Dispose(); ^
        Remove-Item -Force ${'$'}p -ErrorAction SilentlyContinue; ^
        continue; ^
      } ^
      if ([System.Windows.Forms.Clipboard]::ContainsImage()) { ^
        ${'$'}img = [System.Windows.Forms.Clipboard]::GetImage(); ^
        if (${'$'}img) { ^
          ${'$'}ms = New-Object System.IO.MemoryStream; ^
          ${'$'}img.Save(${'$'}ms, [System.Drawing.Imaging.ImageFormat]::Png); ^
          ${'$'}bytes = ${'$'}ms.ToArray(); ${'$'}ms.Dispose(); ${'$'}img.Dispose(); ^
          ${'$'}h = [BitConverter]::ToString(${'$'}sha.ComputeHash(${'$'}bytes)).Replace('-','').ToLower(); ^
          if (${'$'}bytes.Length -gt 0 -and ${'$'}bytes.Length -lt 16000000 -and ${'$'}h -ne ${'$'}sync.lastImgHash) { ^
            ${'$'}sync.lastImgHash = ${'$'}h; ^
            ${'$'}wc = New-Object System.Net.WebClient; ^
            ${'$'}wc.Headers.Add('X-Beam-Token', ${'$'}sync.token); ^
            ${'$'}wc.Headers.Add('Content-Type', 'image/png'); ^
            ${'$'}wc.Headers.Add('X-Clip-Label', 'PC Screenshot'); ^
            [void]${'$'}wc.UploadData(\"${'$'}(${'$'}sync.base)/api/v1/clipboard/image\", 'POST', ${'$'}bytes); ^
          } ^
        } ^
      } elseif ([System.Windows.Forms.Clipboard]::ContainsText()) { ^
        ${'$'}cur = [System.Windows.Forms.Clipboard]::GetText(); ^
        if (-not [string]::IsNullOrWhiteSpace(${'$'}cur) -and ${'$'}cur -ne ${'$'}sync.lastText) { ^
          ${'$'}sync.lastText = ${'$'}cur; ^
          ${'$'}body = (@{ content = ${'$'}cur } | ConvertTo-Json -Compress); ^
          Invoke-RestMethod -Method Post -Uri (\"${'$'}(${'$'}sync.base)/api/v1/clipboard\") -Headers @{'X-Beam-Token'=${'$'}sync.token} -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes(${'$'}body)) | Out-Null; ^
        } ^
      } ^
    } catch {} ^
  } ^
}); ^
[void]${'$'}psClip.BeginInvoke(); ^
Write-Host '[CONNECTED] Live 2-way text & screenshot clipboard + auto-download active for $safeName'; ^
${'$'}seen = @{}; ^
while (${'$'}true) { ^
  try { ^
    ${'$'}req = [System.Net.HttpWebRequest]::Create(\"${'$'}base/api/v1/events?token=${'$'}token\"); ^
    ${'$'}req.Timeout = [System.Threading.Timeout]::Infinite; ^
    ${'$'}req.ReadWriteTimeout = [System.Threading.Timeout]::Infinite; ^
    ${'$'}resp = ${'$'}req.GetResponse(); ^
    ${'$'}reader = New-Object System.IO.StreamReader(${'$'}resp.GetResponseStream()); ^
    ${'$'}ev = ''; ^
    while (-not ${'$'}reader.EndOfStream) { ^
      ${'$'}line = ${'$'}reader.ReadLine(); ^
      if (${'$'}line.StartsWith('event:')) { ${'$'}ev = ${'$'}line.Substring(6).Trim() } ^
      elseif (${'$'}line.StartsWith('data:')) { ^
        ${'$'}raw = ${'$'}line.Substring(5).Trim(); ^
        try { ${'$'}obj = ${'$'}raw | ConvertFrom-Json } catch { ${'$'}obj = ${'$'}null }; ^
        if (${'$'}ev -eq 'transfer_queued' -and ${'$'}obj -and ${'$'}obj.transferId) { ^
          ${'$'}tid = ${'$'}obj.transferId; ^
          if (-not ${'$'}seen.ContainsKey(${'$'}tid)) { ^
            ${'$'}seen[${'$'}tid] = ${'$'}true; ^
            ${'$'}fname = (${'$'}obj.fileName -replace '[\\/:*?\"<>|]', '_'); ^
            ${'$'}dest = Join-Path ${'$'}dlDir ${'$'}fname; ^
            Write-Host \"[AUTO-DOWNLOAD] Receiving ${'$'}fname ...\"; ^
            ${'$'}wc = New-Object System.Net.WebClient; ^
            ${'$'}wc.Headers.Add('X-Beam-Token', ${'$'}token); ^
            ${'$'}wc.DownloadFile(\"${'$'}base/api/v1/transfers/${'$'}tid/download\", ${'$'}dest); ^
            Write-Host \"[SAVED] ${'$'}dest\"; ^
          } ^
        } elseif (${'$'}ev -eq 'clipboard' -and ${'$'}obj -and ${'$'}obj.origin -eq 'PHONE') { ^
          if (${'$'}obj.type -eq 'IMAGE' -and ${'$'}obj.imageUrl) { ^
            try { ^
              ${'$'}tmp = Join-Path ${'$'}env:TEMP ('beam_clip_' + [Guid]::NewGuid().ToString('N') + '.png'); ^
              ${'$'}wc = New-Object System.Net.WebClient; ^
              ${'$'}wc.Headers.Add('X-Beam-Token', ${'$'}token); ^
              ${'$'}wc.DownloadFile(\"${'$'}base${'$'}(${'$'}obj.imageUrl)\", ${'$'}tmp); ^
              ${'$'}sync.pendingImgPath = ${'$'}tmp; ^
              Write-Host '[CLIPBOARD] Phone Image/Screenshot -> PC Clipboard synced (ready to Ctrl+V)'; ^
            } catch {} ^
          } elseif (${'$'}obj.content) { ^
            ${'$'}sync.pendingText = [string]${'$'}obj.content; ^
            Write-Host '[CLIPBOARD] Phone Text -> PC Clipboard synced (ready to Ctrl+V)'; ^
          } ^
        } ^
      } ^
    } ^
  } catch { ^
    Write-Host '[RECONNECTING] Waiting for phone on Wi-Fi...'; ^
    Start-Sleep -Seconds 3; ^
  } ^
}"
pause
"""
    }

    fun pythonCrossPlatformHelper(baseUrl: String, pin: String, deviceName: String): String {
        val safeName = deviceName.replace("\"", "").replace("'", "")
        return """#!/usr/bin/env python3
\"\"\"
ZapFox Open-Source PC Sync Helper
- Real-Time Two-Way Text & Screenshot/Image OS Clipboard Sync (PC <-> Mobile)
- Automatic High-Speed File Downloads to ~/Downloads/ZapFox
Works on Windows, macOS, and Linux using Python 3 standard library only.
\"\"\"
import hashlib
import json
import os
import platform
import shutil
import subprocess
import tempfile
import threading
import time
import urllib.request

BASE_URL = "$baseUrl"
TOKEN = "$pin"
DEVICE_NAME = "$safeName"
DOWNLOAD_DIR = os.path.join(os.path.expanduser("~"), "Downloads", "ZapFox")
os.makedirs(DOWNLOAD_DIR, exist_ok=True)

clip_lock = threading.Lock()
last_synced_text = ""
last_synced_img_hash = ""


def read_os_clipboard_text() -> str:
    sys_name = platform.system()
    try:
        if sys_name == "Darwin":
            return subprocess.check_output(["pbpaste"], timeout=2).decode("utf-8", errors="ignore").strip()
        elif sys_name == "Linux":
            if shutil.which("wl-paste"):
                return subprocess.check_output(["wl-paste", "--no-newline"], timeout=2).decode("utf-8", errors="ignore").strip()
            if shutil.which("xclip"):
                return subprocess.check_output(["xclip", "-o", "-selection", "clipboard"], timeout=2).decode("utf-8", errors="ignore").strip()
            if shutil.which("xsel"):
                return subprocess.check_output(["xsel", "--clipboard", "--output"], timeout=2).decode("utf-8", errors="ignore").strip()
        elif sys_name == "Windows":
            return subprocess.check_output(["powershell", "-NoProfile", "-Command", "Get-Clipboard -Raw"], timeout=2).decode("utf-8", errors="ignore").strip()
    except Exception:
        pass
    return ""


def read_os_clipboard_png() -> bytes:
    sys_name = platform.system()
    try:
        if sys_name == "Linux":
            if shutil.which("wl-paste"):
                types = subprocess.check_output(["wl-paste", "--list-types"], timeout=1.5).decode("utf-8", errors="ignore")
                if "image/png" in types:
                    return subprocess.check_output(["wl-paste", "--type", "image/png"], timeout=3)
            elif shutil.which("xclip"):
                targets = subprocess.check_output(["xclip", "-selection", "clipboard", "-t", "TARGETS", "-o"], timeout=1.5).decode("utf-8", errors="ignore")
                if "image/png" in targets:
                    return subprocess.check_output(["xclip", "-selection", "clipboard", "-t", "image/png", "-o"], timeout=3)
        elif sys_name == "Darwin":
            if shutil.which("pngpaste"):
                return subprocess.check_output(["pngpaste", "-"], timeout=2)
    except Exception:
        pass
    return b""


def write_os_clipboard_text(text: str):
    sys_name = platform.system()
    data = text.encode("utf-8")
    try:
        if sys_name == "Darwin":
            p = subprocess.Popen(["pbcopy"], stdin=subprocess.PIPE)
            p.communicate(data, timeout=2)
        elif sys_name == "Linux":
            if shutil.which("wl-copy"):
                p = subprocess.Popen(["wl-copy"], stdin=subprocess.PIPE)
                p.communicate(data, timeout=2)
            elif shutil.which("xclip"):
                p = subprocess.Popen(["xclip", "-i", "-selection", "clipboard"], stdin=subprocess.PIPE)
                p.communicate(data, timeout=2)
            elif shutil.which("xsel"):
                p = subprocess.Popen(["xsel", "--clipboard", "--input"], stdin=subprocess.PIPE)
                p.communicate(data, timeout=2)
        elif sys_name == "Windows":
            p = subprocess.Popen(["clip"], stdin=subprocess.PIPE)
            p.communicate(data, timeout=2)
    except Exception:
        pass


def write_os_clipboard_image(img_bytes: bytes):
    sys_name = platform.system()
    try:
        if sys_name == "Linux":
            if shutil.which("wl-copy"):
                p = subprocess.Popen(["wl-copy", "--type", "image/png"], stdin=subprocess.PIPE)
                p.communicate(img_bytes, timeout=3)
            elif shutil.which("xclip"):
                p = subprocess.Popen(["xclip", "-selection", "clipboard", "-t", "image/png", "-i"], stdin=subprocess.PIPE)
                p.communicate(img_bytes, timeout=3)
        elif sys_name == "Darwin":
            fd, tmp_path = tempfile.mkstemp(suffix=".png")
            with os.fdopen(fd, "wb") as f:
                f.write(img_bytes)
            subprocess.call(["osascript", "-e", f'set the clipboard to (read (POSIX file "{tmp_path}") as «class PNGf»)'])
            os.remove(tmp_path)
    except Exception:
        pass


def clipboard_watcher_loop():
    global last_synced_text, last_synced_img_hash
    with clip_lock:
        last_synced_text = read_os_clipboard_text()
    while True:
        time.sleep(0.55)
        img_bytes = read_os_clipboard_png()
        if img_bytes and len(img_bytes) < 16 * 1024 * 1024:
            h = hashlib.sha256(img_bytes).hexdigest()
            with clip_lock:
                if h != last_synced_img_hash:
                    last_synced_img_hash = h
                    try:
                        req = urllib.request.Request(
                            f"{BASE_URL}/api/v1/clipboard/image",
                            data=img_bytes,
                            headers={
                                "X-Beam-Token": TOKEN,
                                "Content-Type": "image/png",
                                "X-Clip-Label": "PC Screenshot",
                            },
                            method="POST",
                        )
                        with urllib.request.urlopen(req, timeout=8):
                            print("[CLIPBOARD] PC Image/Screenshot -> Phone synced")
                    except Exception:
                        pass
            continue

        current = read_os_clipboard_text()
        if not current:
            continue
        with clip_lock:
            if current == last_synced_text:
                continue
            last_synced_text = current
        try:
            body = json.dumps({"content": current}).encode("utf-8")
            req = urllib.request.Request(
                f"{BASE_URL}/api/v1/clipboard",
                data=body,
                headers={"X-Beam-Token": TOKEN, "Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=5):
                print("[CLIPBOARD] PC Text -> Phone synced")
        except Exception:
            pass


def auto_download(transfer_id: str, file_name: str):
    safe = "".join(c if c not in '\\/:*?"<>|' else "_" for c in (file_name or "beam_file"))
    dest = os.path.join(DOWNLOAD_DIR, safe)
    req = urllib.request.Request(
        f"{BASE_URL}/api/v1/transfers/{transfer_id}/download",
        headers={"X-Beam-Token": TOKEN},
    )
    received = 0
    with urllib.request.urlopen(req) as resp, open(dest, "wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        while True:
            chunk = resp.read(1048576)
            if not chunk:
                break
            out.write(chunk)
            received += len(chunk)
            if total > 0:
                pct = int((received / total) * 100)
                print(f"\r[AUTO-DOWNLOAD] {safe}: {pct}% ({received}/{total} B)", end="", flush=True)
    print(f"\n[SAVED] {dest}")


def main():
    global last_synced_text, last_synced_img_hash
    print(f"ZapFox PC Helper connected to {DEVICE_NAME} ({BASE_URL})")
    print(f"2-Way Text & Screenshot Clipboard active | Auto-downloads: {DOWNLOAD_DIR}")
    threading.Thread(target=clipboard_watcher_loop, daemon=True).start()
    downloaded = set()
    while True:
        try:
            req = urllib.request.Request(f"{BASE_URL}/api/v1/events?token={TOKEN}")
            with urllib.request.urlopen(req, timeout=300) as stream:
                event_name = ""
                for raw_line in stream:
                    line = raw_line.decode("utf-8", errors="ignore").strip()
                    if line.startswith("event:"):
                        event_name = line[6:].strip()
                    elif line.startswith("data:"):
                        payload_str = line[5:].strip()
                        try:
                            data = json.loads(payload_str)
                        except Exception:
                            data = {}
                        if event_name == "transfer_queued":
                            tid = data.get("transferId")
                            if tid and tid not in downloaded:
                                downloaded.add(tid)
                                auto_download(tid, data.get("fileName", "beam_file"))
                        elif event_name == "clipboard" and data.get("origin") == "PHONE":
                            if data.get("type") == "IMAGE" and data.get("imageUrl"):
                                try:
                                    img_req = urllib.request.Request(
                                        f"{BASE_URL}{data['imageUrl']}",
                                        headers={"X-Beam-Token": TOKEN},
                                    )
                                    with urllib.request.urlopen(img_req, timeout=10) as r:
                                        img_bytes = r.read()
                                    if img_bytes:
                                        with clip_lock:
                                            last_synced_img_hash = hashlib.sha256(img_bytes).hexdigest()
                                        write_os_clipboard_image(img_bytes)
                                        print("[CLIPBOARD] Phone Image -> PC synced")
                                except Exception:
                                    pass
                            elif data.get("content"):
                                content = str(data.get("content")).strip()
                                if content:
                                    with clip_lock:
                                        last_synced_text = content
                                    write_os_clipboard_text(content)
                                    print("[CLIPBOARD] Phone Text -> PC synced")
        except KeyboardInterrupt:
            print("\nStopped ZapFox PC Helper.")
            break
        except Exception as e:
            print(f"[RECONNECTING] {e}")
            time.sleep(3)


if __name__ == "__main__":
    main()
"""
    }

    /**
     * 1-Click Windows Desktop App Shortcut installer: creates a real ZapFox PC.lnk
     * on the user's Desktop that opens in borderless standalone desktop app mode (--app=).
     */
    fun windowsDesktopShortcutInstaller(baseUrl: String, pin: String, deviceName: String): String {
        val url = "$baseUrl/?token=$pin"
        val safeName = deviceName.replace("\"", "").replace("'", "")
        return """@echo off
setlocal
echo Creating ZapFox Desktop App shortcut for $safeName...
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
"${'$'}url = '$url'; ^
${'$'}desktop = [Environment]::GetFolderPath('Desktop'); ^
${'$'}lnkPath = Join-Path ${'$'}desktop 'ZapFox PC.lnk'; ^
${'$'}browsers = @( ^
  \"\${'$'}env:ProgramFiles\BraveSoftware\Brave-Browser\Application\brave.exe\", ^
  \"\${'$'}env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe\", ^
  \"\${'$'}env:ProgramFiles\Google\Chrome\Application\chrome.exe\", ^
  \"\${'$'}env:ProgramFiles(x86)\Google\Chrome\Application\chrome.exe\", ^
  \"\${'$'}env:ProgramFiles(x86)\Microsoft\Edge\Application\msedge.exe\", ^
  \"\${'$'}env:ProgramFiles\Microsoft\Edge\Application\msedge.exe\" ^
); ^
${'$'}exe = ${'$'}browsers | Where-Object { Test-Path ${'$'}_ } | Select-Object -First 1; ^
${'$'}ws = New-Object -ComObject WScript.Shell; ^
${'$'}sc = ${'$'}ws.CreateShortcut(${'$'}lnkPath); ^
if (${'$'}exe) { ^
  ${'$'}sc.TargetPath = ${'$'}exe; ^
  ${'$'}sc.Arguments = \"--app=${'$'}url\"; ^
  ${'$'}sc.IconLocation = \"${'$'}exe,0\"; ^
} else { ^
  ${'$'}sc.TargetPath = ${'$'}url; ^
} ^
${'$'}sc.Description = 'ZapFox PC Companion ($safeName)'; ^
${'$'}sc.Save(); ^
Write-Host \"Created Desktop shortcut: ${'$'}lnkPath\"; ^
if (${'$'}exe) { Start-Process ${'$'}exe \"--app=${'$'}url\" } else { Start-Process ${'$'}url }"
timeout /t 2 >nul
"""
    }

    fun unixDesktopEntry(baseUrl: String, pin: String, deviceName: String): String {
        val url = "$baseUrl/?token=$pin"
        val safeName = deviceName.replace("\"", "").replace("'", "")
        return """[Desktop Entry]
Type=Application
Name=ZapFox ($safeName)
Comment=1 Gbps Offline File Share & 2-Way Clipboard Sync
Exec=xdg-open "$url"
Terminal=false
Categories=Network;Utility;
"""
    }
}
