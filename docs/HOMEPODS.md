# Playing on HomePods: handover

What this branch adds, and what is left to do.

## Where it stands

- `PlayOn.kt` picks the output (this PC or HomePods), `HomePods.kt` talks to the sender, `PlayOnScreens.kt` is the menu.
  `AudioEngine.kt` writes to a `SoundOut` in place of the sound card's line.
- The app's volume (`PcVolume`) is applied in `PcOut`, and the check for a sound card that stands still (`AudioEngine.watch`) is only for
  outputs with `canStick`. HomePods have their own volume and their own errors.
- `BothOut.kt` plays on this PC as well: the HomePods lead, and the PC follows what the sender says was heard, by playing up to 0.3 %
  faster or slower. `pcLaterMs` in the settings is set by ear. `BothOutTest.kt` checks it with clocks that run apart.
- `PlayOnTest.kt` runs against a pretend sender. The app has played to three real HomePods, with this PC along too.
- The sender on its own has: a 10-second tone on one HomePod mini, and one on three together that sounded in time.
- Untested on real HomePods: pause, jumps, speed, volume, keeping the connection between those, and long playback.

## Rules from the owner

- Free only. Windows first, the phone second (as a remote for the PC).
- "All HomePods" must be a choice. HomePods that were grouped may get split; that's fine.
- Don't disturb how the HomePods are used now: nothing plays there, and no volume changes, without a clear yes or a pick in the menu.
- Don't work around App Control on the PC. It allows programs on `D:\`, not in the app's data folder or temporary folders.

## The sender

A separate Rust program, version 0.1.0, built on MIT-licensed code. Its source is in a git repository of its own that isn't
on GitHub yet. The program is `target\release\homepod-sender.exe` there (SHA-256
`21042220e199a29927f386b140f0feccfcd054c60d16b98a91443dab7209dd1d`). Ship the files in its `licenses` folder with it.
It isn't in the app's download yet. The app looks in its `tools` folder, then in `homepod-sender` next to the app.
From a new place, Windows Firewall will probably ask again; private networks are enough.

### Starting and stopping

`homepod-sender.exe serve --port 0 --exit-with-stdin yes --allow "<name>" --allow "<name>"`, with a fresh random
`HOMEPOD_SENDER_TOKEN` (16 or more visible ASCII characters) in its environment.

- First line out: `{"ready":true,"port":51234,"version":"0.1.0"}`, or `{"ready":false,"code":"already_running|bad_token|port","error":"..."}`.
- Close its standard input to stop it, and give it about 6 seconds: it restores volumes and lets go of the speakers. Ending it by force skips that.
- Only names given with `--allow` can be used. One runs at a time. Its log goes to standard error, which must be read or sent to a file.

### Calls

On `http://127.0.0.1:<port>`, one request per connection, with the header `X-HomePod-Sender: <token>`. Requests with an `Origin` are refused.
Errors are `{"error","code"}`: 400, 403, 404, or 409 with `not_connected`, `replaced` or `refused`.

| Call | What it does |
|---|---|
| `GET /v1/devices` | Looks for speakers, 4 seconds. One look can miss some. |
| `GET /v1/status` | `state` (waiting, playing, paused, ended, failed, idle), `stream`, `frames_heard`, `devices` with `volume` |
| `POST /v1/play` | `{"devices":["A",{"name":"B","volume":20,"offset_ms":0}]}`: a new stream. All of them connect or none. Allow 45 seconds. The same speakers again: at once. |
| `POST /v1/pcm?stream=N` | Raw s16le, 44100 Hz, stereo. Stops reading after 10 seconds ahead. |
| `POST /v1/drain` | `{"stream":N,"frames":F}`: waits until F frames were heard |
| `POST /v1/pause`, `/v1/resume`, `/v1/flush`, `/v1/stop` | Flush: silence and a new stream. Stop: lets go of the speakers. |
| `POST /v1/volume` | `{"device","volume"}`, 0 to 100. Put back when they're let go. |
| `POST /v1/offset` | `{"device","offset_ms"}`, -500 to 500 |

`state` is already `playing` in the 1.5 seconds before anything is heard; only `frames_heard` tells when it is.
Sound starts about 1.5 seconds after the first 0.4 seconds have arrived. `frames_heard` is worked out from the clock; HomePods don't
report it. After 120 seconds without sound the speakers are let go, and `play` connects them again.

## Left to do

1. Try the app on real HomePods, with the owner there: one first, then all; play, pause, jump, speed, volume, a whole episode, back to this PC.
2. Decide how the sender gets into the app's download, and where its source lives.
3. The phone as a remote. It needs a sign-in between the two and the owner's yes to opening the PC to the home network.
