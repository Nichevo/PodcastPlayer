"""Updates the real app on a Windows build machine, with this PC standing in for GitHub.

trial.py <update zip> <folder to work in>

Three times: a normal update, one where the app takes 6 seconds to close, and one with a program
that can't start, after which the version from before has to be back. Before that it opens Windows'
own windows for a folder and for files from the app, and asks which programs make a sound.
"""
import base64, ctypes, hashlib, http.server, json, os, shutil, subprocess, sys, threading, time, zipfile

ZIP, WORK = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2])
APPS = os.path.join(WORK, "My apps")  # With a space, as in Program Files.
APP = os.path.join(APPS, "PodcastPlayer")
DATA = os.path.join(WORK, "data", "PodcastPlayer")
REPO = "/Nichevo/PodcastPlayer"
TOOLS = os.path.basename(ZIP).split("-tools-")[1].removesuffix(".zip")
offer = {"zip": None, "asked": []}


class GitHub(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_GET(self):
        offer["asked"].append(self.path)
        if self.path.startswith("/repos" + REPO + "/releases"):
            body = json.dumps(offered()).encode()
            self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
        elif self.path.startswith(REPO + "/releases/download/"):
            # GitHub passes a download on to another address too.
            self.send_response(302); self.send_header("Location", "/elsewhere"); self.send_header("Content-Length", "0"); self.end_headers()
        elif self.path == "/elsewhere" and offer["zip"]:
            path, offer["zip"] = offer["zip"], None  # Offered once, or the updated app would do it again.
            self.send_response(200); self.send_header("Content-Length", str(os.path.getsize(path))); self.end_headers()
            with open(path, "rb") as f: shutil.copyfileobj(f, self.wfile, 1 << 20)
        else:
            self.send_error(404)


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), GitHub)
threading.Thread(target=server.serve_forever, daemon=True).start()
BASE = f"http://127.0.0.1:{server.server_port}"


def offered():
    path = offer["zip"]
    if not path: return []
    sha = hashlib.sha256(open(path, "rb").read()).hexdigest()
    names = [f"PodcastPlayer-9.9.9-tools-{TOOLS}.zip", "PodcastPlayer-9.9.9-windows.zip"]
    return [{"tag_name": "v9.9.9", "body": "A trial of the updates\n", "published_at": "2026-01-01T00:00:00Z", "assets": [
        {"name": n, "size": os.path.getsize(path), "digest": "sha256:" + sha, "browser_download_url": f"{BASE}{REPO}/releases/download/v9.9.9/{n}"} for n in names]}]


def variant(name, broken=False):
    """The same app with a file more, so that it can be told apart."""
    path = os.path.join(WORK, name + ".zip")
    with zipfile.ZipFile(ZIP) as old, zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as new:
        for i in old.infolist():
            body = b"" if i.is_dir() else old.read(i)
            new.writestr(i, b"not a program" if broken and i.filename.endswith("/PodcastPlayer.exe") else body)
        new.writestr(f"PodcastPlayer/{name}.txt", name)
    return path


def running():
    out = subprocess.run(["powershell", "-NoProfile", "-Command", "Get-Process PodcastPlayer -ErrorAction SilentlyContinue | ForEach-Object { \"$($_.Id) $($_.Path)\" }"], capture_output=True, text=True).stdout
    return [int(l.split(" ", 1)[0]) for l in out.splitlines() if APP.lower() + "\\" in l.lower()]


def stop():
    for pid in running(): subprocess.run(["taskkill", "/F", "/PID", str(pid)], capture_output=True)
    wait("the app to be gone", lambda: not running(), 20)


def wait(what, ready, seconds):
    until = time.time() + seconds
    while not ready():
        if time.time() > until:
            picture("failed")
            for f in ("update.log", "updates.json", "helper.log"):
                p = os.path.join(DATA, f)
                if os.path.exists(p): print(f"--- {f}\n" + open(p, encoding="utf-8", errors="replace").read()[-3000:])
            print("updates:", os.listdir(os.path.join(DATA, "updates")) if os.path.isdir(os.path.join(DATA, "updates")) else None, "apps:", os.listdir(APPS), "asked:", offer["asked"])
            raise SystemExit(f"Waited {seconds} s for {what}")
        time.sleep(0.5)


def start(press=True, slow=0):
    env = dict(os.environ, LOCALAPPDATA=os.path.join(WORK, "data"), PODCASTPLAYER_UPDATE_TEST=BASE, PODCASTPLAYER_UPDATE_PRESS="1" if press else "0", PODCASTPLAYER_UPDATE_SLOW=str(slow))
    env["SKIKO_RENDER_API"] = "SOFTWARE"
    p = os.path.join(DATA, "updates.json")
    if os.path.exists(p):  # It looked a moment ago, and would wait six hours.
        s = json.load(open(p)); s.update(checkedAt=0, failedAt=0, releases=[]); json.dump(s, open(p, "w"))
    subprocess.Popen([os.path.join(APP, "PodcastPlayer.exe")], env=env, cwd=APP)


def picture(name, click=None, front=True):
    """What's on the screen, for a person to look at."""
    u = ctypes.windll.user32
    w = u.FindWindowW(None, "PodcastPlayer")
    if w and front:
        u.MoveWindow(w, 0, 0, 1000, 740, True); u.SetForegroundWindow(w); time.sleep(1.5)
        if click:
            u.SetCursorPos(*click); u.mouse_event(2, 0, 0, 0, 0); u.mouse_event(4, 0, 0, 0, 0); time.sleep(2)
    out = os.path.join(WORK, "pictures"); os.makedirs(out, exist_ok=True)
    subprocess.run(["powershell", "-NoProfile", "-Command", "Add-Type -AssemblyName System.Drawing,System.Windows.Forms; $b=[Windows.Forms.SystemInformation]::VirtualScreen; $i=New-Object Drawing.Bitmap $b.Width,$b.Height; [Drawing.Graphics]::FromImage($i).CopyFromScreen($b.Location,[Drawing.Point]::Empty,$b.Size); $i.Save('" + os.path.join(out, name + ".jpg") + "', [Drawing.Imaging.ImageFormat]::Jpeg)"])
    # In the log too, for whoever can read that and not the artifact.
    print(f"SHOT {name} " + base64.b64encode(open(os.path.join(out, name + ".jpg"), "rb").read()).decode(), flush=True)


user32 = ctypes.windll.user32
user32.GetWindow.restype = user32.FindWindowW.restype = ctypes.c_void_p
user32.GetWindow.argtypes = [ctypes.c_void_p, ctypes.c_uint]


def click(x, y):
    user32.SetCursorPos(x, y); user32.mouse_event(2, 0, 0, 0, 0); user32.mouse_event(4, 0, 0, 0, 0)


def keys(text):
    for c in text:
        k = {"\r": 13, "\x1b": 27}.get(c) or user32.VkKeyScanW(ctypes.c_wchar(c)); shift = k & 0x100
        if shift: user32.keybd_event(16, 0, 0, 0)
        user32.keybd_event(k & 255, 0, 0, 0); user32.keybd_event(k & 255, 0, 2, 0)
        if shift: user32.keybd_event(16, 0, 2, 0)
        time.sleep(0.02)


def big_button():
    """The middle of the first wide button in the app's button colour, 5B52D6."""
    path = os.path.join(WORK, "screen.bmp")
    subprocess.run(["powershell", "-NoProfile", "-Command", "Add-Type -AssemblyName System.Drawing,System.Windows.Forms; $b=[Windows.Forms.SystemInformation]::VirtualScreen; $i=New-Object Drawing.Bitmap $b.Width,$b.Height,([Drawing.Imaging.PixelFormat]::Format24bppRgb); [Drawing.Graphics]::FromImage($i).CopyFromScreen($b.Location,[Drawing.Point]::Empty,$b.Size); $i.Save('" + path + "', [Drawing.Imaging.ImageFormat]::Bmp)"])
    b = open(path, "rb").read()
    start, wide, high = (int.from_bytes(b[i:i + 4], "little") for i in (10, 18, 22))
    line = (wide * 3 + 3) // 4 * 4
    for y in range(high):
        at = b[start + (high - 1 - y) * line:][:wide * 3].find(bytes((0xD6, 0x52, 0x5B)) * 60, 440 * 3)  # Right of the menu.
        if at >= 0: return at // 3 + 30, y + 14
    return None


def window(title): return user32.FindWindowW("#32770", title)


def answer(title, text, shot):
    wait(f"the window \"{title}\"", lambda: window(title), 30)
    time.sleep(2); picture(shot, front=False)
    user32.SetForegroundWindow(ctypes.c_void_p(window(title))); time.sleep(0.5)
    keys(text); time.sleep(1)
    for _ in range(3):  # For a folder the first Enter goes into it, the next one takes it.
        if window(title): keys("\r"); time.sleep(2)
    wait(f"the window \"{title}\" to close", lambda: not window(title), 20)


def file_windows():
    books = os.path.join(WORK, "Books here"); os.makedirs(books)
    picture("library", click=(100, 337))
    for go in ("\x1b", books):  # Esc first: the app has to go on as before.
        at = big_button(); check("there is a button to add a folder", at is not None)
        began = time.time(); click(*at)
        while not window("Folder with books") and time.time() < began + 30: time.sleep(0.02)
        print(f"The folder window took {time.time() - began:.2f} s")
        w = window("Folder with books"); check("it's Windows' own window", w)
        check("it stays in front of the app", user32.GetWindow(w, 4) == user32.FindWindowW(None, "PodcastPlayer"))
        if go == "\x1b":
            time.sleep(2); picture("folder-window", front=False); keys(go)
            wait("the folder window to close", lambda: not window("Folder with books"), 20); time.sleep(1.5)
        else: answer("Folder with books", books, "folder-typed")
    settings = os.path.join(DATA, "player-settings.json")
    wait("the folder to be in the app", lambda: os.path.exists(settings) and json.load(open(settings, encoding="utf-8")).get("bookFolders") == [books], 20)
    check("the folder is in the app", True); picture("library-after")

    opened, saved, out = (os.path.join(books, n) for n in ("a list.csv", "new", "answers.txt"))
    open(opened, "w").write("Title\n")
    subprocess.Popen([os.path.join(APP, "PodcastPlayer.exe"), "--file-window-trial", out])
    answer("Trial: open", opened, "open-window"); answer("Trial: save", saved, "save-window")
    wait("the answers", lambda: os.path.exists(out) and os.path.getsize(out), 20); time.sleep(0.5)
    got = open(out, encoding="utf-8").read().split("\n"); print(got)
    check("files are opened and saved through Windows' own windows", got == [opened, saved + ".csv", "null"])


def other_sounds():
    """Asks Windows which programs make a sound. This machine may have no sound card, but it has to answer."""
    out = os.path.join(WORK, "sounds.txt")
    subprocess.Popen([os.path.join(APP, "PodcastPlayer.exe"), "--auto-pause-trial", out, "3"])
    wait("the answer about sounds", lambda: os.path.exists(out) and "done" in open(out, encoding="utf-8").read(), 40)
    said = open(out, encoding="utf-8").read(); print(said)
    check("Windows tells which programs make a sound", "deaf=false" in said and "deaf=true" not in said)


# Presses pause, next, previous and play the way the controls next to the volume do. A player of Windows' own is put next
# to the app: if Windows doesn't list that one either, this machine has no media controls to try.
CONTROLS = r"""
$ProgressPreference = 'SilentlyContinue'
Get-Service NPSM* | % { "service $($_.Name) $($_.Status)" }
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$as = ([System.WindowsRuntimeSystemExtensions].GetMethods() | ? { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
function Wait-For($op, $type) { $t = $as.MakeGenericMethod($type).Invoke($null, @($op)); [void]$t.Wait(10000); $t.Result }
$kind = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$player = [Windows.Media.Playback.MediaPlayer, Windows.Media.Playback, ContentType = WindowsRuntime]::new()
$player.CommandManager.IsEnabled = $false
$own = $player.SystemMediaTransportControls
$own.IsPlayEnabled = $true; $own.IsPauseEnabled = $true; $own.IsEnabled = $true
$own.DisplayUpdater.Type = 'Music'; $own.DisplayUpdater.MusicProperties.Title = 'Windows own'; $own.DisplayUpdater.Update()
$own.PlaybackStatus = 'Playing'
Start-Sleep 3
$m = Wait-For ($kind::RequestAsync()) $kind
"manager $($m -ne $null)"
foreach ($s in $m.GetSessions()) {
  "session $($s.SourceAppUserModelId) $($s.GetPlaybackInfo().PlaybackStatus)"
  if ($s.SourceAppUserModelId -notmatch 'PodcastPlayer') { continue }
  foreach ($do in 'TryPauseAsync', 'TrySkipNextAsync', 'TrySkipPreviousAsync', 'TryPlayAsync') { "$do $(Wait-For ($s.$do()) ([bool]))"; Start-Sleep -Milliseconds 1500 }
}
"""


def media_keys():
    """Presses play, next and previous: on the keyboard, and through Windows' own media controls."""
    out = os.path.join(WORK, "keys.txt")
    said = lambda: open(out, encoding="utf-8").read() if os.path.exists(out) else ""
    came = lambda: (said().split("\n") + ["", ""])[1].split()
    trial = subprocess.Popen([os.path.join(APP, "PodcastPlayer.exe"), "--media-keys-trial", out])
    wait("the media keys", lambda: "problem" in said(), 60)
    time.sleep(3); print(said())
    check("Windows takes what's playing", "ready true" in said() and "no problem" in said())
    all_four = ["PAUSE", "NEXT", "PREVIOUS", "PLAY"]
    for k in (0xB3, 0xB0, 0xB1, 0xB3):
        user32.keybd_event(k, 0, 1, 0); user32.keybd_event(k, 0, 3, 0); time.sleep(1.5)
    keyboard = came()
    # Which program gets a key is up to Windows' desktop, and a server's may not hand them out at all. So this is said, not demanded.
    print("The keyboard's keys " + ("arrive" if keyboard == all_four else f"don't all arrive on this machine: {keyboard}"), flush=True)
    r = subprocess.run(["powershell", "-NoProfile", "-EncodedCommand", base64.b64encode(CONTROLS.encode("utf-16-le")).decode()], capture_output=True, text=True, timeout=60)
    print(r.stdout, r.stderr[-1500:], flush=True); time.sleep(1)
    if "manager True" in r.stdout and "session " not in r.stdout:
        print("This machine lists no media at all, not Windows' own player either: the presses can't be tried here", flush=True)
    else: check("the presses arrive", came()[len(keyboard):] == all_four)
    trial.kill()


def has(name): return os.path.exists(os.path.join(APP, name))
def log(): return open(os.path.join(DATA, "update.log"), encoding="utf-8", errors="replace").read()
def tidy(): return not os.listdir(os.path.join(DATA, "updates")) and not os.path.exists(APP + "-new")


def check(what, ok):
    print(("ok    " if ok else "WRONG ") + what, flush=True)
    if not ok:
        picture("wrong")
        p = os.path.join(DATA, "helper.log")
        if os.path.exists(p): print(open(p, encoding="utf-8", errors="replace").read()[-2000:])
        raise SystemExit(what)


# The app as it's installed by hand, with its tools (stand-ins), a file of the owner's own, and its data.
os.makedirs(APPS)
zipfile.ZipFile(ZIP).extractall(APPS)
os.makedirs(os.path.join(APP, "tools"))
open(os.path.join(APP, "tools", "version.txt"), "w").write(TOOLS)
open(os.path.join(APP, "mine.txt"), "w").write("mine")
os.makedirs(DATA)
open(os.path.join(DATA, "mine.json"), "w").write('{"mine":1}')

offer["zip"] = variant("ONE")
start(press=False)
wait("the app to look for versions", lambda: any("/repos/" in a for a in offer["asked"]), 90)
time.sleep(4)
picture("menu"); picture("settings", click=(100, 585))
file_windows()
other_sounds()
media_keys()
stop()

for name, slow in (("ONE", 0), ("TWO", 6000)):
    offer["zip"] = variant(name)
    began = time.time()
    start(slow=slow)
    wait(f"{name} to be in place", lambda: has(name + ".txt") and "has started" in (log() if os.path.exists(os.path.join(DATA, "update.log")) else ""), 180)
    print(f"{name}: {time.time() - began:.0f} s from start to start")
    check("the app runs again", len(running()) > 0)
    check("the tools came along", has("tools/version.txt")); check("a file of your own came along", has("mine.txt"))
    check("the version from before is kept", os.path.exists(APP + "-previous"))
    check("the data is the same", json.load(open(os.path.join(DATA, "mine.json"))) == {"mine": 1})
    check("the data was backed up", os.path.exists(os.path.join(DATA, "update-backups", "before-9.9.9", "mine.json")))
    wait("the updates folder to be empty", tidy, 60)
    stop()

offer["zip"] = variant("BROKEN", broken=True)
start()
wait("the version from before to be back", lambda: "is back" in log(), 180)
wait("the app to run again", lambda: len(running()) > 0, 60)
check("the broken version is gone", not has("BROKEN.txt")); check("the one from before is there", has("TWO.txt"))
check("its tools are back", has("tools/version.txt")); check("your own file is back", has("mine.txt"))
wait("the updates folder to be empty", tidy, 60)
check("the data is the same", json.load(open(os.path.join(DATA, "mine.json"))) == {"mine": 1})
picture("after-a-failure", click=(100, 640))
stop()
print("All three went as they should")
