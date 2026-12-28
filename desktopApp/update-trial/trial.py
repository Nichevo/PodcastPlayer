"""Updates the real app on a Windows build machine, with this PC standing in for GitHub.

trial.py <update zip> <folder to work in>

Three times: a normal update, one where the app takes 6 seconds to close, and one with a program
that can't start, after which the version from before has to be back.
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


def picture(name, click=None):
    """What's on the screen, for a person to look at."""
    u = ctypes.windll.user32
    w = u.FindWindowW(None, "PodcastPlayer")
    if w:
        u.MoveWindow(w, 0, 0, 1000, 740, True); u.SetForegroundWindow(w); time.sleep(1.5)
        if click:
            u.SetCursorPos(*click); u.mouse_event(2, 0, 0, 0, 0); u.mouse_event(4, 0, 0, 0, 0); time.sleep(2)
    out = os.path.join(WORK, "pictures"); os.makedirs(out, exist_ok=True)
    subprocess.run(["powershell", "-NoProfile", "-Command", "Add-Type -AssemblyName System.Drawing,System.Windows.Forms; $b=[Windows.Forms.SystemInformation]::VirtualScreen; $i=New-Object Drawing.Bitmap $b.Width,$b.Height; [Drawing.Graphics]::FromImage($i).CopyFromScreen($b.Location,[Drawing.Point]::Empty,$b.Size); $i.Save('" + os.path.join(out, name + ".jpg") + "', [Drawing.Imaging.ImageFormat]::Jpeg)"])
    # In the log too, for whoever can read that and not the artifact.
    print(f"SHOT {name} " + base64.b64encode(open(os.path.join(out, name + ".jpg"), "rb").read()).decode(), flush=True)


def has(name): return os.path.exists(os.path.join(APP, name))
def log(): return open(os.path.join(DATA, "update.log"), encoding="utf-8", errors="replace").read()
def tidy(): return not os.listdir(os.path.join(DATA, "updates")) and not os.path.exists(APP + "-new")


def check(what, ok):
    print(("ok    " if ok else "WRONG ") + what, flush=True)
    if not ok: picture("wrong"); raise SystemExit(what)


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
