# PC helper

The PC helper is a small Windows app that transcribes episodes on the computer's graphics card
and sends the transcripts back to the phone. A desktop GPU does an hour of audio in well under a
minute, against many minutes on a phone. The phone and the PC each work on their own: when the PC
is off or paused, the phone transcribes by itself as before.

## Setting it up

1. On the phone, set up the export to Dropbox (Settings › Export › Dropbox). For exact ad times,
   also set Episode audio to "+ Up Next", so the PC can use the phone's own audio files.
2. On the phone, turn on **Let the PC helper transcribe** under Settings › Export.
3. On the PC, download the file that ends in `-windows.zip` from the latest
   [release](https://github.com/Nichevo/PodcastPlayer/releases), unzip it anywhere you can write
   to and run `PodcastPlayer.exe`. After that it updates itself (see [Updates](#updates)).
   It needs an NVIDIA graphics card (RTX 30 series or newer) and its driver; nothing else.
4. In the helper, paste the same Dropbox app key as on the phone, sign in, and download a
   Whisper model (Large v3 Turbo is the default, 1.6 GB).

5. Optional: run [Ollama](https://ollama.com) on the same PC with a chat model (for example
   `ollama pull qwen3:14b`). The helper then has the model read each transcript: it checks for ads,
   names chapters and writes a short summary. The helper picks the best installed model by itself,
   or choose one under "Ads, chapters and summaries". Without Ollama, transcripts still go to the
   phone, which finds ads with its own rules. The model is unloaded as soon as an episode has been
   read, so it doesn't hold graphics memory in between.

The helper avoids running the models twice for the same episode: a saved video reuses the
transcript of its podcast audio (and the other way round) when both are the same length, and an
episode the PC already did for itself is sent to the phone as it is. When an episode is done again
(for example once the phone's own copy arrives, so ad times match), the log says why. The phone
offers its backed-up copy only when that is the very file it has downloaded; after a new download
(which can have other ads) the backup is sent again and the PC does the episode again from it.

When Dropbox can't be reached, the PC goes on with its own episodes and the phone's wait. A transcript
that's finished but couldn't be sent is kept, and only the sending is tried again.

Closing the window keeps the helper working in the system tray. Use the tray icon to open it again,
pause it or quit. Only one copy of the app runs: starting it again shows the window of the one that's
already running.

## Updates

Every merge into `main` that passes all checks is published as a release. The app looks at the list
shortly after it starts and every six hours (**Settings › This version**, where that can be switched
off), and shows **New version** in the side menu. Nothing is installed without a click on
**Update and restart**. No account or key is needed, and nothing is sent but the two requests.

- A release has two files: the whole app (`-windows.zip`), and one without Whisper and ffmpeg
  (`-tools-<their id>.zip`). The small one is used while the tools on the PC are the ones it goes
  with (`tools\version.txt`).
- The download is compared with the SHA-256 that GitHub gives, and unpacked beside the app as
  `PodcastPlayer-new`. A cut-off download carries on where it stopped.
- The app then keeps your place, copies its settings and lists to `update-backups` (the last three
  are kept) and closes. `install-update.ps1` waits for that, swaps the folders, brings the tools and
  any files of your own along, and opens the new version.
- If the new version can't be put in place, or doesn't open a window within two minutes, the one from
  before is put back and opened, and Settings says why. What happened is in `update.log`.
- The version it replaced stays beside it as `PodcastPlayer-previous` until the next update.

The build runs the real app on Windows through a good update, a slow one and a broken one
(`desktopApp/update-trial`), with a stand-in for GitHub on the same machine. It also picks a folder and
files there through Windows' own windows (`FileWindows.kt`).

## How the phone and the PC talk

Both use the Dropbox app folder the phone already exports to. Each side writes only its own files:

| File | Written by | What it holds |
|---|---|---|
| `pc/wanted.json` | phone | Episodes it would like transcribed, most urgent first: Up Next, then the newest episodes of shows you usually play |
| `pc/results/<key>.json` | PC | One transcript per episode, with the size of the audio file it came from, and when Ollama read it: ad breaks, chapters and a summary |
| `pc/status.json` | PC | Whether it's running, paused or working, written at least every 5 minutes |

The phone checks every 30 minutes and when the app starts. It uses a transcript for ad marking only
when the PC transcribed a file of exactly the same size as the phone's download, because ads are
often inserted per download. Otherwise the transcript is kept for reading only, with its summary.

When the model read the transcript, its ad breaks replace the phone's rule-based ones for that
episode: sponsor reads and promos for other shows can be skipped automatically (where auto-skip is
on), and the show asking for its own support is only offered as a skip. The model's chapters and
summary show where the phone's own ones go (Player › Chapters, and the episode page).

Files on the PC live in `%LOCALAPPDATA%\PodcastPlayer` (settings, models, logs and the pause file below).

## Pausing from another program

Another program that needs the graphics card (a render, an image generator, a GPU scheduler) can
ask the helper to keep off it, with one file. There's nothing to install, no port and no password.
Both programs must run as the same Windows user.

- **Pause:** write `%LOCALAPPDATA%\PodcastPlayer\gpu-pause.json`.
- **Resume:** delete that file, or let its `until` time pass.
- **Status:** read `%LOCALAPPDATA%\PodcastPlayer\gpu-state.json`.

### Pause file (the other program writes it)

The helper is paused while the file exists. It can be empty; a file that isn't valid JSON still
counts as a pause with the defaults. UTF-8 with or without a byte order mark. Overwrite it to change
a pause; its last-modified time is shown as the start of the pause.

| Field | Type | Default | Meaning |
|---|---|---|---|
| `by` | string | `"another program"` | Who asked, shown in the helper and on the phone (max 40 characters) |
| `reason` | string | none | Shown in the helper (max 200 characters) |
| `until` | ISO 8601 time, or epoch seconds or milliseconds | none | When the pause ends by itself; without it, it lasts until the file is deleted |
| `now` | boolean | `true` | `true` stops the running work at once: the Whisper server is stopped (which also frees its memory) and a running Ollama request is cut off. `false` lets the current 10-minute piece or Ollama request finish, usually a few seconds |
| `unload` | boolean | `true` | `true` frees graphics memory: stops the Whisper server and unloads the Ollama models the helper itself loaded (`keep_alive: 0`; other programs' models are left alone). `false` (with `now: false`) keeps them loaded, idle, for a quick restart |

```json
{ "by": "Render queue", "reason": "Video render", "until": "2026-12-19T18:30:00Z" }
```

What happens:

1. The helper checks for the file every 2 seconds.
2. Running work stops as set by `now`. Nothing is lost: the episode resumes from the last finished
   10-minute piece.
3. While paused, the helper still reads the phone's list and reports its status, but runs nothing
   on the graphics card. The phone sees the pause and transcribes by itself meanwhile.
4. After the file goes, work restarts within about 10 seconds; the model loads again in a few seconds.

The GPU can be counted as free when `gpu-state.json` shows `"paused": true` and `"busy": false`,
or about 3 seconds after writing the file. A pause with no `until` lasts until the file is deleted,
so a program that might crash while holding the GPU should give one, and rewrite the file with a
later `until` to extend it. For bursts of short GPU jobs, one pause covering the burst is better
than many.

### State file (the helper writes it)

Rewritten whenever its GPU use or pause state changes and at least once a minute, through a temp
file and a rename, so it's never read half-written.

```json
{
  "v": 1, "app": "1.0.12", "pid": 12345,
  "busy": true, "busySince": "2026-12-19T04:18:04.120Z", "engine": "whisper", "model": "large-v3-turbo",
  "paused": false, "pausedBy": null, "pausedSince": null, "pausedUntil": null,
  "pauseFileExpired": false, "ts": "2026-12-19T04:18:04.121Z"
}
```

| Field | Meaning |
|---|---|
| `v` | Format version, `1`. Fields may be added; existing ones keep their meaning unless `v` changes |
| `app`, `pid` | Helper version and process id |
| `busy`, `busySince` | `true` while Whisper is working on a piece or an Ollama request is running |
| `engine`, `model` | `"whisper"` or `"ollama"` and the model in use while busy, else `null` |
| `paused`, `pausedBy`, `pausedSince`, `pausedUntil` | The pause in force, from the pause file (ISO UTC; `pausedUntil` null = no end time) |
| `pauseFileExpired` | The file is still there but its `until` has passed: delete it |
| `ts` | When this was written. Older than about 2 minutes means the helper isn't running |

### Example (PowerShell)

```powershell
$dir   = Join-Path $env:LOCALAPPDATA 'PodcastPlayer'
$pause = Join-Path $dir 'gpu-pause.json'
$state = Join-Path $dir 'gpu-state.json'
New-Item -ItemType Directory -Force -Path $dir | Out-Null

$until = (Get-Date).ToUniversalTime().AddHours(2).ToString('o')
@{ by = 'Render queue'; reason = 'Render job'; until = $until } | ConvertTo-Json | Set-Content -Path $pause -Encoding UTF8

$deadline = (Get-Date).AddSeconds(15)
do {
  Start-Sleep -Milliseconds 500
  $s = Get-Content $state -Raw -ErrorAction SilentlyContinue | ConvertFrom-Json
} until (($s.paused -and -not $s.busy) -or (Get-Date) -gt $deadline)

# ... GPU work ...

Remove-Item $pause -ErrorAction SilentlyContinue
```

## Listening on the PC

The helper is also a player. Its window has Up Next, New, Videos, Podcasts, Search, Discover, History,
Stats, Processing and Settings pages, a player
bar and an episode pane with the transcript (follows along, click a line to jump), summary, chapters
and show notes. Episodes the PC hasn't processed show the publisher's transcript when the feed links
one. *Copy all* above the transcript puts it on the clipboard, in paragraphs with the speakers' names
where they're known; *Select part* copies from one clicked line to another. Audio plays through the bundled ffmpeg,
which keeps voices natural at any speed.

- **New** lists recent episodes from the phone's subscriptions (two weeks by default), read from the
  feeds every three hours (or with *Check now*). Filters: search, played, already in Up Next, "my
  usual shows" (heard lately, from the listening history), has a video, one show, age, length, and
  sort order.
- **Podcasts**: every show with its last episodes under it (none, 1, 2, 3 or 5), when the last one came, how often they
  come, how long they are and how much of it you heard lately. Filters: new to hear, started, usual shows, goes to
  Up Next, not listened to lately, nothing new for 3 months, feed that didn't load. Sort by name, newest episode, most
  listened or most new. A right click on a show plays or queues its newest episode.
- **Search** looks through what was said in every transcript there is: the PC's own, the ones it fetched from publishers, and
  the phone's (from its backup in Dropbox, 40 at a time until all are here). `"a few words"` in quotes finds them in that order. A hit
  shows the line with the ones around it, and plays from there. The page also has the starred episodes and the clips.
- **Stars**, one to five, for an episode: in its row, in the player bar or with a right click. Click the third star to give three, and click it
  again to take them off. The phone gets them, and the PC gets the phone's. An episode that was a favourite on the phone from before
  there were five has five.
- **Clips**: *Clip* in the player bar takes what was just said, about half a minute. Drag the ends over the sound's picture or move them a second at a time,
  play it, add a note, save. *Select part* above a transcript makes one too. They're shared with the phone (words and times; the PC cuts no audio).
- **What it's about**: a line or two under each episode in Up Next and New, from its summary or else its show notes. *Lists* in Settings turns it off.
- **Mini player**: a small window that stays in front of other programs, from the player bar or the tray. It's dragged by its empty parts and
  opens where it was; ⤢ goes back to the big window.
- **Media keys**: play/pause, next and previous on the keyboard or a headset work while another program is in front, and Windows shows what's playing.
  For podcasts and books, next and previous skip. There's a switch in Settings.
- **Discover**: search any podcast (Apple's free search), the genres you listen to most, shows your
  most-listened shows recommend in their feeds (`podcast:podroll`) and Apple's charts for those
  genres. A show opens with its episodes (play without subscribing); *Subscribe* adds it on the PC
  at once and the phone subscribes the next time it syncs (`podcastChanges` in `sync/pc.json`).
- **History**: the phone's listening history as a diary (each day, each sitting, the part heard),
  with resume and listen again.
- **Settings**: skip lengths, how many Up Next episodes and videos are kept on the PC, video
  quality, the New page's window, the YouTube account, Dropbox, the Whisper and Ollama models.
- **Window Dock**: when `%LOCALAPPDATA%\WindowDock` exists, the app keeps `feeds\podcastplayer.json` in it up to
  date with two views for its card: *At a glance* (playing, Up Next, new episodes, transcribing, problems) and
  *My listening*. Each has a switch in Settings. The file holds titles and numbers, no links or error texts, and
  is deleted when the app closes. The views are one list in `WindowDock.kt`.
- **Offline copies**: all of Up Next (or fewer, in Settings) is kept on disk in `offline\` (an episode the helper
  has just transcribed keeps that very file, so its ad times match). Copies are deleted once an
  episode leaves Up Next (with a limit set, once it's three places below it). Each copy's sound and voices are
  measured by themselves; the Sound tab can also fetch an episode that isn't in Up Next. An episode that
  was streaming when its copy arrived plays from the copy after the next pause.
- **Stats**: the phone's stats pages (Overview, Rhythm, Shows, Habits and the yearly recaps),
  worked out on the PC from the phone's listening history. With sync on, the phone uploads
  `sync/listening-log.json.gz` (every event plus the episodes they belong to) when it changed, at
  most every 20 minutes; the PC fetches it every half hour or on *Refresh*.
- **Videos** (PC only): many shows also publish video. The PC looks for an episode's video in the
  feed (a video file), in its show notes (a single YouTube link), or on the show's YouTube channel
  (its public uploads feed, matched by title and date). The top three of Up Next and anything added
  to the Videos page are saved ahead into `video\` (YouTube through yt-dlp and Deno, fetched into
  `video-tools\` on first use and updated weekly; H.264 up to 1080p), then transcribed like audio
  into `video-results\`. *Watch* opens the video in its own window (Edge's app mode, served from
  127.0.0.1 with a random token) with a read-along transcript; it plays from the saved file, or
  streams from YouTube when not saved yet. Where you are, play/pause and the end are logged, so the
  phone and the stats keep up. Starting the audio pauses the video, and the other way round. Saved videos are deleted two days after they're no longer wanted, and (by default) as
  soon as they've been watched and transcribed. *Keep* protects a video's file; *Delete video* removes
  the file and it streams from then on. *Free up space* deletes every file not kept. Transcripts are
  never deleted.
- The Videos page shows a grid of 16:9 thumbnails (YouTube's own where there is one) with the length
  and how far you got, or a list; the thumbnail size is adjustable (Small to Extra large).
- The video window: show or hide the transcript (T), drag its edge to resize it, bigger or smaller
  transcript text, compact mode (C: title and controls hidden until the mouse moves), full screen (F),
  picture in picture for saved videos (P), + / − for speed. These and the window's size are remembered.
- **YouTube account** (optional): sign in once in the video window's own Edge profile (kept in
  `video-browser\`, separate from the everyday browser). Videos then play as that account, and every
  six hours (and a few seconds after signing in) the PC reads Watch Later, recent uploads from
  subscriptions and the watch history (the last 300) with yt-dlp, using that profile's cookies. They're read over the browser's local
  debugging port (127.0.0.1) into `youtube-cookies.txt`: from the open window if there is one,
  otherwise from a hidden instance started for a moment. Subscribed channels are also matched to shows by name to find
  their videos. The history hides videos already watched on YouTube from those lists, and New can
  hide episodes whose video was watched there. Videos are saved without the account, unless
  YouTube asks for a sign-in. *Sign out* deletes the profile (close the video window first).
- **Keys**: Space plays and pauses, ← / → skip back / forward (15 s / 30 s unless changed in
  Settings), Shift+← / Shift+→ change speed.
- Closing the window minimises it (or hides it to the tray, if chosen in Settings);
  *Quit* in the tray menu ends the app.
- The foot of the side menu says whether the phone is in step, or how many Up Next changes it doesn't have yet
  (the phone tells which of the PC's lists it has seen: `seenUpNextAt` in `sync/phone.json`). A click on it syncs now.
- The phone says the same at the top of Up Next, with what the PC just changed and when it last heard from the PC. A tap syncs now.

To share one listening life with the phone, turn on **Sync with the PC player** on the phone
(Settings › Export, needs the Dropbox export). Then:

| File | Written by | What it holds |
|---|---|---|
| `sync/phone.json` | phone | Subscriptions, Up Next, and the state of Up Next and recently played episodes |
| `sync/pc.json` | PC | The PC's Up Next, episode states, and its listening events |
| `sync/marks-phone.json`, `sync/marks-pc.json` | each its own | Starred episodes with their number of stars, and clips; the newest change to each wins |
| `sync/listening-log.json.gz` | phone | The whole listening history, for the PC's stats pages |
| `sync/books.json`, `sync/book-covers.zip` | PC | The audiobooks it found (no file names or folders), their series, what the Goodreads file says about them, and small covers |
| `sync/books-pc.json` | PC | Place, status and bookmarks of each book, which ones should be on the phone, and how the phone reaches the PC at home |
| `sync/books-phone.json` | phone | The same from the phone's side, and which books it has |

Each episode state and the Up Next list carry the time they last changed on that device; the newer
one wins. Listening on the PC is copied into the phone's history, so stats include it. The phone
syncs within seconds of a change while the app is on screen, when playback pauses, and every half hour;
what was added, moved or removed on either side since they last met is kept. The PC syncs every minute and a few
seconds after a pause or an Up Next change. Either works alone when the other is off.

### On HomePods

**Play on** in the player bar moves podcasts, audiobooks and music to all your HomePods together, to one of them, or to all of them and this PC,
and back to this PC. When the PC plays along it keeps itself in time with them; if you still hear an echo, the menu moves its sound earlier or later.
Speed, ad skipping and the EQ work as usual. Starting, jumping and changing speed take about two seconds, which is how long AirPlay waits.
Each one's volume can be changed there; they get their own back afterwards. The volume slider in the player bar and the
mini player moves all that play together, once they're connected; this PC's own volume stays as it was. HomePods are only used once you pick them, and the app always
starts with this PC. Whatever was playing on them stops, and HomePods that were grouped may need to be grouped again. Videos stay on this PC.

It needs `homepod-sender.exe`, a separate program, in the app's `tools` folder or in a folder `homepod-sender` next to the app
(or wherever `PODCASTPLAYER_HOMEPOD_SENDER` points). Without it the button isn't there. What it says goes to `homepod-sender.log`.

## Audiobooks

The Audiobooks page finds books in any number of folders (**Book folders**), the same ones as the
Ebooks page. A Libation library in its usual place is found by itself. The files are only read, never changed.

- An `.m4b` is one book. Other files (`.mp3`, `.m4a`, `.flac`, `.ogg`, `.opus`) in one folder, with
  its `CD 1`, `CD 2` folders, are one book in parts, unless their album names differ. Loose files at
  the top of a chosen folder are a book each. Audible's locked files (`.aax`, `.aaxc`) are counted
  but can't be played.
- Title, author, narrator, series, chapters and cover come from the files. A folder on a drive that's
  switched off keeps its books on the page.
- **Series** shows each series with the books you have, the ones you don't, and what's new or
  coming. The lists come from Audible's public catalogue: it gets the books' Audible numbers (or
  title and author), without an account, once a day for new books and once a week for the series.
  It can be switched off under **Book folders**.
- **Paper** ticks a book you have in print, also one that isn't in the library.
- **Author** (in the pane, or *More by …* on a right click) lists everything by a book's author, newest
  first, with the ones you have in it. The catalogue is asked for an author when you open that tab,
  at most once a week.
- **Goodreads** works through files, as it has no way in for apps. *Mark what you've read* takes the
  file it gives under My Books › Import and export › Export Library, shows the matches first, and marks
  only the ticked ones. *Make a file of finished books* writes one to import there, without the
  books that the last export had as read. Goodreads finds them by title and author.
- A right click on a book plays it, marks it, sends it, or finds more by its author. **Pick several**
  does that for many books at once. A book that's marked by hand without having been played gets no
  finishing date, so it doesn't count as finished today.
- The filter, the sort order and the Series view stay as you left them.
- **Stats › Books** has the listening time and finished books of the PC and the phone together, apart
  from the podcasts. Time is counted per book and day on each device.
- **Send to phone** is per book; nothing goes by itself. The phone fetches the file straight from the
  PC, so both have to be on the same network with this app running. The app opens a port (47812 when
  it's free) only once a book is to be sent. Windows may then ask about its firewall: allow private
  networks. Every request is signed with a secret the two share through Dropbox, and only books
  chosen for the phone are given out.
- Place and status go through Dropbox with the rest. For each book the newest place wins; bookmarks
  from both sides are kept.
- Podcasts, audiobooks, music and videos don't play at the same time. While a book is loaded the player bar
  and the keys are the book's; ✕ puts it away.

### An audiobook of an ebook

*Make an audiobook*, in an ebook's pane or under a right click, has a computer voice read it into a file. It's
there for EPUB books in English without copy protection that have no recording yet, and nothing is made without asking.

- You choose the voice (six, each with a sample) and the chapters. Covers, contents, notes, indexes and
  the like start without a tick.
- The voice is [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M) (Apache 2.0), run by
  [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0). They aren't in the installer: 360 MB is fetched from
  sherpa-onnx's releases the first time, checked against known SHA-256 sums, and kept in `models\read-aloud`.
  The book itself is sent nowhere.
- It runs on the processor, not the graphics card, with half of its cores, in a second process without a window
  (`PodcastPlayer.exe --read-aloud <folder>`). Pause or close the app at any time: finished chapters
  are kept in `audiobooks-in-the-making`, and it goes on with the chapter it was in.
- Before it's said, numbers, dates, money, abbreviations and Roman numerals are written out
  (`Spoken.kt` in `shared`), and footnote numbers are left out.
- The finished book, an `.m4b` with chapters and cover, goes in `Audiobooks made by PodcastPlayer` in your user
  folder. That becomes one of the book folders, so it's on the Audiobooks page and can go to the phone like any other.
  Its narrator is the voice's name and "a computer voice".
- Every build reads a few lines aloud on Windows, to see that all of this works there.

## Music

The Music page plays your own files from any number of folders (**Music folders**), on the PC or a network drive:
MP3, M4A, FLAC, OGG, Opus, WAV, WMA, AIFF, APE and WavPack. The files are only read, never changed.

- Songs go by their tags, and by the names of files and folders where tags are missing. The same song in two
  places is shown once. Playlists and plays stay with a song that's moved or whose tags are changed.
- New files show up when the page is opened and every six hours. A folder on a drive that's switched off keeps its songs.
- A music folder inside a book folder is left out of the audiobooks, and a book folder inside a music folder out of the music.
- **Songs**: a click picks a song (Ctrl and Shift for more), two clicks play it and what's under it. A right click has the rest.
- **Playlists**: made by hand, loaded from an `.m3u`, or filling themselves: tick filters on the Songs page, then *Save as a
  playlist*. Two of those are there to begin with: not heard lately, and added in the last year.
- **A Spotify list**: save it as a `.csv` with [Exportify](https://exportify.net), then *New playlist > Import a Spotify list*. Songs are
  matched by title and artist, however the two are written ("- 2011 Remaster", "feat."); a live version, a remix or a cover isn't
  taken for the song. **Don't have** lists the rest: open one in Spotify, copy it or the whole list, say which of your songs it is, or
  leave it out. Songs you add later go to their place in the playlist by themselves. A file of the same name imported again
  updates the playlist. Nothing is asked of Spotify, and the list itself stays on this PC.
- **Genres** come in big groups, such as Rock or Country & folk, with the genres of your files inside. "Pop, Rock" counts as both. The
  filters have the same two layers. The files' own tags aren't changed.
- **BPM** (beats a minute) comes from the file's tag, or from a Spotify list, or is measured in the background from the middle minute of
  the song, about a second for each. It's a column to sort by, and *Speed* is a filter. A measured song can be counted
  at half or twice its speed, and one without a clear beat stays empty.
- **By beat**: *New playlist*, *By beat* makes one that fills itself with songs to stroll (90 to 110 beats a minute), walk (110 to 130) or run
  (150 to 180) to, or between two speeds of your own. It can count half and double speed too (a song at 60 fits a walk at 120), take only starred
  songs, and go from slow to fast, so each song is close to the one before.
- **Remove from my music** in the right click of a song, an album, an artist or a genre, or with several songs picked, takes them off the list, here
  and on the phone: old podcasts among the music, for one. The files stay, and looking through the folders again doesn't bring them back. The link
  *Removed* above the tabs shows them and puts them back, with their stars, plays and places in playlists.
- **Songs you have twice**: the same song from an album and a best-of, or as two files. The link above the tabs lists them, the best sounding
  copy first (lossless, then by bitrate). Hidden copies leave the lists here and on the phone; their plays, stars and places in playlists go to the one
  that stays. The files aren't touched, hidden copies can be shown again, and when the kept file goes, a hidden one takes its place. Live versions,
  remixes and songs of another length aren't taken for copies.
- **Stars**, one to five: in front of a song and in the player bar. Click the one it has to take them off. *Starred* above the songs shows only those,
  and under *Filters* you tick five, four and so on; the *Stars* column sorts by them. The phone has the same under *Stars* above its songs, and
  the starred episodes on the Search page have it too. The first stars make a playlist *Starred* that fills itself.
  Stars go to the phone and come from it. A song with one star from before there were five has five.
- **Sound**, in the player bar, has the EQ for all music on this PC (60 Hz to 15 kHz, up to 12 dB each way; what gets louder is held
  under full scale), and what's between two songs: *No gap*, *Blend* (5 seconds, but not between two tracks of an album that follow
  each other) or *Short pause* (2 seconds).
- **Parts of this song**, also under Sound, turns a song's vocals, drums, bass and the rest up (to 150 %), down or off. It's kept for each
  song, here and on the phone. A song has to be split for that. The PC does so in the background, in a copy of the program of its own that gives way to everything else on the PC: the song that plays first, then ones
  you ask for, starred ones, and ones that you played or put in a playlist. A song takes two or three minutes, and about 3 MB a minute of music. Songs over
  12 minutes are only split when you ask, and it stops when the disk has less than 20 GB free. **Settings › Vocals and drums** has the
  switch, and there you can choose all your music instead; once it's off, what was split can be deleted there. Until a part is moved, the song's own file plays, so nothing changes in how it sounds.
  The splitting is done here with HT-Demucs, a free model; the app fetches it once (165 MB, from
  [Hugging Face](https://huggingface.co/StemSplitio/htdemucs-onnx)) and checks it. Its code has an MIT licence, but its makers don't say
  clearly under which terms the model itself is, so it isn't part of this project's files.
- **Volume** in the player bar and the mini player is that of this app alone, for podcasts, audiobooks and music. Click the speaker for silence; the
  mouse wheel works on it too. Windows' own volume stays as it is.
- When the sound card stands still, for one because a headset left for a moment, the app opens it again after a few seconds. If that doesn't
  help it says so. Both are written in `helper.log`.
- **Lyrics**, in the player bar, shows the words of the song. When their times are known, the line that's sung stands out and a click on
  a line goes there. They're looked for in the background, what's playing first: in the song's tags and an `.lrc` file of the same
  name beside it, then at [LRCLIB](https://lrclib.net), a free database that anyone can add to. It's sent the song's title, artist, album
  and length, about one song a second, and each is asked for once (again after 90 days if nothing with times was found). *Wrong song?*
  picks other lyrics, takes them away or lets you paste them in, and that stays. The switch is in **Settings › Lyrics**: off, only your
  own files are used. Your files aren't changed.
- **For you** has three mixes from your own music, which change every day: songs like the ones with the most stars, ones you liked and haven't
  played for three months, and lesser known ones by artists you like. They go by stars, plays, artist, genre, beat and year, and leave out songs with
  one or two stars and ones that stay out of random mixes. A click on a mix shows its songs. *Play more like this*, in the right click of a song, makes one that
  starts with it.
- **Songs you don't have**, on the same page, are well known songs by artists you like and by artists that the same people play. ▶ plays 30
  seconds straight from Apple (they're streamed, not kept). *I want it* puts a song on a list below, until it's in your music folders; *Not for me* hides it for good.
- **Popularity**, 1 to 100, is a column and a filter. It goes by how many people on [ListenBrainz](https://listenbrainz.org) played the song, on a
  scale where ten times as many people is one step up: 1,000 people are about 41, 41,000 about 79. Songs nobody there has played have no number.
- For both, ListenBrainz wants to know who asks: *Set it up* on the page, or **Settings › Popularity and suggestions**, says how to get the code of a free account. The app looks up one artist after another in
  the background, those you like first, and again after 90 days. The names of your artists go to [MusicBrainz](https://musicbrainz.org) and ListenBrainz, and the
  suggested songs to Apple's search. What you play isn't sent. The switch is there too; without it the mixes from your own music stay.
- **Between podcasts** sets the music that plays when an episode ends: a random mix from all music or some playlists (no song
  comes again until the others had a turn), or one playlist in its order, going on where it stopped; how much; and how often.
  Up Next has the songs under each episode, for the next dozen: *Others* draws again, *Choose* picks them, *None* leaves them out.
  *Play after the current podcast*, on a song, does it once, also when the rest is switched off. Marking an episode played or
  starting another one goes straight on. If no song can be played, the next episode starts at once.
- Music plays at its own speed. Its loudness is measured (or read from ReplayGain tags) and brought to about that of podcasts;
  that can be switched off under **Between podcasts**. The first and last song between two podcasts fade in and out.
- Stats has a **Music** tab, apart from podcasts and books: time by day and month, how much was between podcasts, and the songs,
  artists, albums and genres heard most. A play counts after half a song or four minutes.
- Space plays and pauses, the arrows jump, and Shift with an arrow is the song before or the next one.
- Playlists and settings are in `music.json`, what was read from the files in `music-files.json`, listening by
  day in `music-days.json`, measured speeds in `music-bpm.json`, lyrics in the folder `music-lyrics`, split songs in `music-parts`, popularity and suggestions in `music-popularity.json`, in the app's own folder.

### Auto-pause

**Auto-pause**, in the music's player bar and in Settings, pauses the music when another program plays something, and starts
it again after a minute without any sound. It's off until you switch it on.

- It pauses after about two seconds of sound, so a ping doesn't count, and neither do Windows' own sounds or a program muted in the
  volume mixer. Any sound starts the minute over. The time can be 10 seconds to 5 minutes, and starting again can be switched off.
- While it waits, a line over the player says what paused it, with *Play now* and *Stay paused*. If you press play yourself, what's
  on at that moment plays alongside. Nothing starts by itself after the PC has slept.
- Podcasts and audiobooks can do the same. A video in the app's own window pauses music as before; with this on, the music comes back afterwards.
- Programs that were heard are listed, and each can be let play alongside. A browser is one program with all its sites.
- Windows' volume mixer says how loud each program is, four times a second. What they play isn't listened to or kept.

### Music on the phone

- *Send to the phone* on songs, albums and artists, and *Keep on the phone* on a playlist, choose what goes there. The phone can
  ask for songs and playlists too. **On the phone** lists them. A song that's taken off, or falls out of every kept playlist, leaves the phone.
- The files go straight from the PC to the phone over the home network, as audiobooks do, while the app runs here. Lossless files,
  and kinds the phone can't play (WMA, ALAC, APE), go as AAC copies of 256 kbit/s; the copies are removed once the phone has them.
- A song's vocals, drums, bass and the rest go there only for songs you choose: *On the phone too* under Sound, *Vocals and drums apart on the
  phone* in the menu of a song or playlist, or *Get them* on the phone itself. They take about 14 MB a minute there, beside the song.
- Lyrics go along with the songs, also ones that are found or changed later.
- *For you* is there as well: its mixes only have songs that are on the phone, and the songs you don't have come from the PC. A song's page shows its popularity.
- Playlists, stars, wanted songs, songs that stay out of random mixes, plays and listening time go both ways. Music between podcasts and the EQ are set on each device.
- Through Dropbox go the list of songs (`sync/music.json.gz`: titles, artists, albums, genres, BPM, lengths, popularity, no file names or folders),
  `sync/music-pc.json` and `sync/music-phone.json`.

### Space on the phone

**Phone space**, at the foot of the menu, shows what podcasts, audiobooks and music take on the phone, the shows taking the most and what's
free, as the phone last told it (`sync/storage-phone.json`).

## Library, Ebooks and Read next

**Library** shows every book in any form, one line per book. **Ebooks** is the same page with only
EPUB, PDF and Kindle books. Audio files are played from Audiobooks.

- **Book folders** is one list for audiobooks and ebooks: each folder gives what's in it and in the
  folders inside it, and says how many ebooks and audiobooks that is. A Dropbox folder or a network
  drive works like any other. *Check all now* looks for new files; the app also does that when it
  starts and every six hours. A folder that isn't there for now keeps its books. The files are only read.
- Title, author, series, genres and cover come from the file, or from Calibre's `metadata.opf` and
  `cover.jpg` beside it. A PDF's cover is its first page. It goes by its name: `Author - Title.pdf` or the other way round.
  Copy-protected files are listed, but have to be read on the Kindle or in the shop's own app.
- **Missing details** are looked up in [Open Library](https://openlibrary.org), in the background: author, pages,
  year, genres, series, cover and what the book is about. What it doesn't know, mostly series and descriptions,
  is asked of Audible's public catalogue. Covers come from the picture your saved Kindle page names, from Amazon by the
  book's number, or from those catalogues. Only holes are filled: your file, Goodreads and what
  you type go first. They are sent the book's title, and its author, ISBN or Amazon number if known (from the file's name or
  first pages), nothing else. *Look up cover and details again* is under a right click. When a title without an author could be several books, the page asks which it is.
  A book that isn't found is tried again after 90 days. Turn it off in *Book folders*.
- The filter *Details missing* shows what still lacks an author, page count, year or genre. *Change title, author,
  series, year or pages* in a book's pane puts it right by hand. The files aren't changed.
- **Kindle library or wish list, from a saved Amazon page**: Amazon lets no other app read them. Open the
  page in your browser, scroll to the end, save it as "Webpage, Complete" and choose that file. Kindle
  books go in the library without the samples, wish list books on Read next. Loading a newer page brings
  it up to date. The page is read on the PC and sent nowhere.
- **Bring in books** also takes the file from Goodreads (My Books › Import and export › Export Library) and
  lists of Kindle or paper books: a `.csv` with a `Title` column, and `Author`, `Form`, `Bought` and
  `ISBN` if it has them. *Save the library as a spreadsheet* writes everything to one.
- From Goodreads come status, stars, review, shelves, dates, pages, edition and private notes. What you change
  here goes first, and stays when you load a newer file. Goodreads' file has no starting dates.
- Books with the same title and author are one. When it's likely but not sure, the page asks once.
  No file is ever moved or deleted.
- *Do I already have this?* looks through all books, whatever the filters are. "Not found" isn't a no
  for paper books, which are only known if you put them in.
- A book's pane has its status, when you started and finished it for each time you read it, stars,
  review, copies and files. A right click does the common things, **Pick several** for many books.
- **Read next** keeps a book until you've read it or take it off, also after you buy it. A book you'd read
  before leaves after the next time. *Add a list* loads a `.csv` with a `Title` column, and `Author`, `When` (Next or
  Later), `Note`, `ISBN` and `Link` if it has them; a line with only a link asks which book it is. A pasted link is opened to read which book it is. Amazon often doesn't show its
  pages to apps: then the words in the link are looked up in Audible's public catalogue, which knows series, and the page
  says so. Typed titles are looked up in [Open Library](https://openlibrary.org), which is sent what you type.
- What you type at the top of Read next also finds it on the list. **Filters** at the side work as in the Library, with
  why a book is a good bet on top; *Order* changes how the list is shown, never your own order. A right click (or ⋯)
  moves a book, adds a note, marks it as bought or read, looks for it in a shop, or takes it off; that can be undone.
- Under each book on Read next stands **why it's a good bet**: your stars for its series and author, whether it's
  the next one of a series, or which earlier one you haven't read. *Best bets first*, under Order, sorts by that. Below the list are unread books you may have forgotten that your stars speak for.
- **Series you're waiting for** stand at the top of Read next. Right-click any book of a series and pick *Wait for the
  next book*, or use *Add a series*. About once a day the app asks Audible's public catalogue (no account) for new
  books in each one, and sends it the series' name, its author and titles of yours, nothing else. A Windows
  notification says when a book is announced or out; the first look is silent. A book shows up once its audiobook is
  announced, often months ahead; one that never gets an audiobook isn't found. It stops when the look-up of
  series is turned off. The answers are kept in `series-watch.json`.
- **Where to buy** opens under a book you don't have, and stands in its pane. Two shops are asked: Apple's public search
  gives the price in your country (it gets the title and author, nothing else), and the publisher's own words in the
  description say if it's sold without copy protection. Smashwords, where everything is DRM-free, offers its whole list for
  download; that's fetched once a week (about 150 MB) and looked through on the PC. Kobo and eBooks.com don't answer
  apps, so they are links. No "DRM-free" on a book means nobody said so, not that it's protected. The answers are kept
  in `where-to-buy.json`; it can be switched off under *Book folders*.
- All of this is kept on the PC, in `library-books.json`, `ebook-files.json` and `book-details.json`.

### The books app on the phone

The PC keeps the library; the phone has a copy and sends what you change there. They use the same Dropbox app folder:

| File | Written by | What it holds |
|---|---|---|
| `sync/library-phone.json` | phone | What you changed there and the PC hasn't taken over yet |
| `sync/library.json` | PC | Every book, and Read next in your order |
| `sync/library-pc.json` | PC | Small: whether the library or covers changed, and which of the phone's changes are in it |
| `sync/library-covers/0.zip` to `f.zip` | PC | Small covers, in sixteen parts so a new book doesn't send them all again |

The PC sends nothing until the books app has written its file for the first time. It looks every minute
while PodcastPlayer is open there; until then the phone shows its own changes and keeps them. While
the PC is looking up missing details it sends the library every ten minutes, not at every book.

### Reading, and sending books to the phone

**Read** on an EPUB or a PDF opens it in a window of its own; other files open in the program Windows has for them.
Copy-protected files can't be opened.

| Key | Does |
|---|---|
| → ↓ Page Down Space, or the wheel | Next page |
| ← ↑ Page Up Shift+Space | Page before |
| Ctrl+F | Search in the book |
| Ctrl+D | Bookmark on or off |
| Ctrl + and Ctrl -, or Ctrl + wheel in a PDF | Larger or smaller text; closer to a PDF's page or further away |
| Ctrl+0 | A PDF's page whole again |
| Ctrl+C | Copy the marked text |
| Backspace | Back to where you jumped from |
| F11 | Full screen; Esc ends it |

A click in the middle shows or hides the bars, at the sides it turns the page. Drag over text, or
right click a word, to highlight it, add a note, copy it or look it up. *Look up* sends that word to
[Wiktionary](https://en.wiktionary.org); nothing else about the book leaves your devices but what's below.

- **Send to the phone** on the PC, or **Get it from the PC** in the books app, asks for one book; nothing goes by
  itself. The phone fetches the file straight from the PC on your home network, through the same door as the
  audiobooks (port 47812 or the next free one), with the same signed requests. It's open only once a book is to go
  over; Windows may then ask about its firewall: allow private networks. PodcastPlayer has to be running on
  the PC. The book stays on the phone until you take it off, there or on the PC, and reads without a
  connection; your place and marks stay either way. Books on the phone are marked in the lists, and the filter *Phone* shows only those.
- Place and marks go through Dropbox. For each book the newest place wins, and marks are merged one by
  one, so both devices can add some while apart.

| File | Written by | What it holds |
|---|---|---|
| `sync/reading-pc.json` | PC | Title, author, place, bookmarks, highlights and notes of each book you opened, which books go to the phone, the contents of those that are PDFs, and how it reaches the PC at home |
| `sync/reading-phone.json` | phone | The same from the phone's side, which books it wants and which it has |
