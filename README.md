# PodcastPlayer

A personal podcast player for Android, built as a Kotlin Multiplatform project so other
platforms can reuse the core later.

## What works (Phase 1)

- **Adding podcasts**: search (Apple's free directory, or Podcast Index with your own free key),
  paste or share a feed / Apple Podcasts link, OPML import and export.
- **Feeds**: RSS 2.0 with iTunes, Podlove chapters and Podcasting 2.0 tags (transcript links,
  JSON chapters, people, season and episode). Refreshed every 3 hours in the background.
- **Downloads**: Wi-Fi only / Wi-Fi + cellular / never, per-podcast override, optional
  charging-only, and a per-episode **Get now** that downloads once on any network.
  Keep rule: latest N episodes of each podcast (default 3) plus everything in Up Next.
  Settings shows what podcasts, audiobooks and music each take and the shows taking the most, and so does the PC app.
  Storage cap, minimum free space, delete-after-played, starred episodes protected. A download you delete
  or cancel yourself stays away (the episode streams) until you tap Download or queue it anew.
  **Pause auto-downloads** (for plane or hotel Wi-Fi) from Settings, a Quick Settings tile or
  the download notification, for 1/3/8/24 hours or until turned back on; **Get now** still works.
- **Up Next**: drag to reorder, swipe to remove, play next / play last, auto-add new episodes
  per podcast. The player's playlist mirrors Up Next; finished episodes leave the queue.
- **Podcast page**: All / Unplayed / In progress / Played / Favourites / Downloaded filters,
  newest or oldest first, multi-select (long-press) to queue, mark played or download.
- **Playback** (Media3): 0.5x–3x in 0.05 steps, per-podcast speed, skip silence, configurable
  skip intervals, manual skip-ad button, sleep timer (minutes or end of episode), rewind a
  little after a long pause, pause when headphones disconnect.
- **Volume per device**: the media volume is remembered separately for each Bluetooth device
  (car, earbuds…), wired headphones and the phone speaker, and put back when audio switches to
  that device or playback starts on it. Settings › Volume per device lists them; forget any.
- **Controls everywhere**: media notification, lock screen, Bluetooth / headset (next and
  previous skip within the episode), Android Auto browse (Up Next, new, downloaded), watch
  media controls.
- **Stars**, one to five, for an episode: on its page, or in the player when *Star* is one of its buttons.
  Any number counts as a favourite in filters, rules and downloads. Shared with the PC app, like clips.
- **What it's about**: a line or two under each episode in Up Next and New (Settings › Player & gestures › Lists).
- **Episode details**: show notes with links, chapters, date, length, size, people, status.
- **Listening log**: every play, pause, seek, skip, speed change and queue change is recorded
  from day one for future statistics.
- Large screens and unfolded foldables show Up Next and the player side by side.

## Podcasts tab

One tab with **New**, **Shows** and **Playlists**, picked at the top. Discover, stats, clips and Settings are in its ⋮ menu.

- **New**: recent episodes from every podcast in one list, grouped under Today / Yesterday /
  weekday headings with the publish time on each row. Sort newest first (default), oldest first,
  shortest, longest, or by podcast; show the last 24 hours, 3 days, week, month or everything;
  hide played episodes and ones already added.
- **Swipe actions** (New, podcast pages, smart playlists): by default swipe right to play
  next (top of Up Next) and swipe left to add to the end of Up Next. Swiping an episode that's
  already in Up Next removes it. Either direction can instead add to a playlist (ask each time or a
  default playlist) or do nothing; change them in Settings or the tab's ⋮ menu. Rows show whether an
  episode is already in Up Next or a playlist. Long-press to pick several and queue, add, mark or
  download them.
- The + button adds a podcast.

## Music

- **A page of its own in the PC app, and a tab on the phone**: your music from any folders on the PC or a network drive, as playlists,
  songs, albums, artists and genres, the small genres inside big ones. The table sorts by any column; genre, speed (BPM),
  years, how often and when a song was played, and when it was added are filters.
- **Playlists** you make yourself, ones that fill themselves by filters, and ones from `.m3u` files or a Spotify list (`.csv`), which
  also shows the songs you don't have.
- **Playlists by beat** for a stroll, a walk or a run, and **songs you have twice**: keep the best copy and hide the others, in the PC app.
- **Stars**, one to five, for the songs you like, on the PC and the phone. Those given on one show on the other, and the starred songs are a playlist by themselves.
- **An EQ for music**, on each device: ready-made sounds or your own with seven sliders. Podcasts keep their own sound settings.
- **Vocals, drums, bass and the rest** of a song, each up, down or off. The PC app splits songs in the background; on the phone it works for
  the songs you choose.
- **Lyrics** that move along with the song, on the PC and the phone; a line takes you to its place. They come from your files, or from
  [LRCLIB](https://lrclib.net), a free database. That can be switched off.
- **For you**, on the PC and the phone: mixes from your own music by your stars, what you play, genre and beat, and songs you don't have, with 30 seconds to
  hear and a list of the ones you want. *Play more like this* starts a mix from any song.
- **How popular a song is**, 0 to 100, as a column, a filter and on the song's page. This and the new songs come from
  [ListenBrainz](https://listenbrainz.org), an open database, and need a free account there.
- **No gaps between songs**. On the PC they can also blend into each other, or have a short pause.
- **Music between podcasts**: when an episode ends, a few songs play and then the next episode starts. A random
  mix of what you choose or a playlist in its order, one to five songs or some minutes, after every episode or now and then.
  Up Next shows what comes, and it can be changed for one episode. Off until you switch it on.
- **Auto-pause** in the PC app: music pauses when another program plays something, such as a video in the browser, and starts again
  after a minute of silence. Off until you switch it on.
- **On the phone**: choose songs, albums or playlists on the PC, or ask for them from the phone, and they come over your home
  Wi-Fi. A playlist can be kept on the phone and stays in step. Nothing goes there by itself. Android Auto, the lock screen and
  the widgets play it too, and the setting for music between podcasts is separate from the PC's.
- Songs play at about the loudness of podcasts, and have their own tab in the stats. See [docs/PC-HELPER.md](docs/PC-HELPER.md#music).

## Audiobooks

- **A tab of their own** (Settings moved to the gear at the top): every audiobook the PC app has
  found, with All / Playing / Not started / Finished / On phone, search, and sorting by title,
  author, series, length or date added. Books never mix with podcasts or Up Next, and have their own tab in the stats.
- **You choose what's on the phone**: send a book from the PC, or tap **Get it from the PC**. It
  comes straight over your home Wi-Fi and carries on where it was cut off. Finished books are
  removed from the phone if you like; the PC keeps its copy.
- **Book player**: a slider for the chapter, the whole book under it, chapter list, previous and
  next chapter, a speed for each book, bookmarks, and a sleep timer that can stop at the end of the
  chapter. Your place is the same on the phone and the PC.
- **Series**: which books of each series you have and have finished, which you don't, and which are
  new or coming, from Audible's public catalogue (looked up by the PC app). A Goodreads export marks
  what you've read, and **Paper** ticks the books you have in print.
- Works in Android Auto, on the lock screen, watch and widgets, where the Clip button saves a
  bookmark. See [docs/PC-HELPER.md](docs/PC-HELPER.md#audiobooks) for the PC's side.

## Books of every kind (PC app)

- **Library**: every book you have as an ebook, on a Kindle, as an audiobook or on paper, one line
  each, and the ones on your Goodreads list that no copy is known of. *Do I already have this?*
  answers as you type a title, author, series or ISBN.
- **Filters** with counts (status, form, series, length, stars, genre, shelf, author, year read,
  folder), two sort orders, groups, a table, covers or big covers with details, and views you save by name.
- **Read next**: one list in your order for books you have and books to buy. Add one by typing or by
  pasting a link, or load a whole list from a `.csv`. It stays when you buy it and leaves when you've read it.
  Filters (to buy, form, length, series, genre, author, why it's a good bet), ten orders, and a right click for the rest.
- **Series you're waiting for**: mark a series, and the app looks for its new books by itself. It says when one is
  announced and when it's out, and one click puts it on Read next. The books app shows them too.
- **Where to buy**: each book you don't have shows what it costs and if it's sold DRM-free, with links to the shops:
  DRM-free ones first, Amazon last. Filter the list by DRM-free, or put the cheapest first.
- **Missing details** (author, pages, year, genres, series, cover, what it's about) are looked up in Open
  Library. It asks when it isn't sure which book it is, and you can change anything by hand.
- **Kindle**: Amazon has no way in for other apps, so you save your Kindle library or wish list as a web page and the app reads that.
- **Ebooks** has a page of its own, from the same folders as the audiobooks: EPUB, PDF and Kindle
  files. EPUBs and PDFs open in the app's own reader, the others in the program Windows has for them. See
  [docs/PC-HELPER.md](docs/PC-HELPER.md#library-ebooks-and-read-next).
- **Make an audiobook** of an EPUB you have no recording of: a free computer voice on your own PC reads the book
  you pick into a file with chapters, which goes on the Audiobooks page. See [how it works](docs/PC-HELPER.md#an-audiobook-of-an-ebook).

## Reading (PC app and books app)

One reader, the same on the PC and the phone (`readerUi`, with the parts that need no screen in `shared`).

- One page or two side by side (your choice on a wide or unfolded screen), or scrolling. Letter, size,
  spacing, margins, justified lines, and white, cream, sepia or dark paper.
- Contents, search in the whole book, bookmarks, highlights in four colours, notes, footnotes in
  place, words looked up in Wiktionary, pictures full size, and a way back after every jump.
- Pages and time left in the chapter and the book, from how fast you read. The slider below the page can be turned off.
- On the phone: pinch for the size of the text, slide along the left edge for brightness, tap the top corner
  for a bookmark, volume keys, a choice of what a tap at each side does, a magnifier while you pick words, and
  picking on into the next page. A swipe from the very edge turns the page and doesn't close the book.
- **Your place, bookmarks, highlights and notes are the same on both.** If you read on elsewhere, it
  asks before it goes there. A book you start is set to Reading, and at the end you give it stars.
- **Books get to the phone** from the PC over your home Wi-Fi: *Send to the phone* on the PC, or *Get it from the PC* on the phone.
- **PDFs** keep the pages they were printed with: pinch, tap twice or Ctrl + wheel to see them closer up, with the
  white edges cut off if you like. Everything else works as in other books, on Android 15 and newer; a scan has no words to search or mark.
- EPUB and PDF, without copy protection.

## The books app (Android, on its own)

A second, separate app, **Books**, has the same library on the phone, and works without a connection.

- **Check a book** before you buy it: type a title, or scan the barcode on the back. It says *You have
  it* and in which form, or *Not found* and what the book is, with what else you have by its author.
- **Share a book to it** from a shop, Reddit or a web page: a sheet says if you have it and puts it on Read next, with a note.
- **Read next** is the PC's list: add, hold and drag to reorder, say you've bought, started or read a book.
- **Library** with the filters, sorting and groups of the PC app, and a page for each book with its
  status, readings, stars, review and the rest of its series.
- It connects through the PodcastPlayer app on the same phone (Dropbox, under Backup & export), or by itself.

Both apps are made by the same build: `books-release-apk` is this one. Fonts in the reader: Literata and Atkinson
Hyperlegible, both under the SIL Open Font License (texts in `readerUi/assets/fonts`).

## Guests and episode details

- **Find a guest**: search a person's name to find episodes with them in every podcast, not only
  subscribed ones. Your own podcasts are searched by guest tags (`podcast:person`), titles, show
  notes and transcripts; other podcasts through Apple's episode search (no key needed) and, with a
  Podcast Index key in Settings, its person search. Results are grouped by how sure the match is:
  listed as a guest, named in the title, named in the show notes, or mentioned in a transcript.
- Play, queue or download any result without subscribing; its show is kept out of the Podcasts
  list, refreshes and the OPML export until you subscribe from the result or the podcast page.
- Open it from an episode page (tap a guest, or a name the title credits, "with Jane Doe") or from
  **+ > Find a guest**.
- Episode pages: timestamps in the show notes ("12:34 Topic") and chapters play from that moment
  even when the episode isn't playing yet; links to the episode's and the show's web pages.
- Podcast pages show the show's description with its links and its website.

## Widgets, audio effects and notifications

- **Home-screen widgets** (also on a foldable's cover screen): *Player* (4×2) with skip back,
  play/pause, skip forward and **Clip**, which turns into **Skip ad** during an ad; *Player and
  Up Next* (4×4) with the next episodes underneath, tap one to play it. With nothing loaded,
  both offer the top of Up Next.
- **Clip from anywhere**: the media notification, lock screen, Android Auto and watch controls
  have a Clip button that saves the last 30 seconds.
- **Audio effects** (player › equaliser icon): volume boost (low or high, with a soft limiter so
  it never clips), voice clarity (cuts rumble, lifts speech) and mono.
- **New-episode notifications**, per podcast (podcast settings › Notify me), with Play next,
  Add to end and Download buttons. Five or more at once are summed up in one notification.
- **Podcasts tab**: filter box, sort by latest episode, A to Z or most unplayed, folders
  (set one in a podcast's settings) and a warning on shows whose feed failed or has no
  episodes. Tapping an already-subscribed result on the Add screen opens that show.

## Player pages, buttons and on-device chapters

- **Swipe the player sideways** for four pages: Player, Transcript (follow-along, tap a line to play), Chapters and Notes (show notes with tappable timestamps). The Text button and the line under the title jump to the Transcript page.
- **Player buttons**: the row under the big controls is a shelf you choose and order, up to six of Speed, Sleep timer, Audio effects, Next episode, Star, Mark played (and move on), Episode details, Add to playlist and Share. Change it with the slider icon at the end of the shelf, or in Settings > Player buttons.
- **On-device chapters and summary**: for an episode with a timed transcript, the Chapters page can make chapters and a three-point summary with the phone's built-in Gemini Nano model (ML Kit GenAI Summarization through Android AICore). Free and private; nothing leaves the phone. Android only allows this while the app is on screen, so it runs while the app is open (a minute or two). Phones without AICore support just don't offer it. Results are stored in the `episode_insights` table (Room v7) and also show on the episode page.

## What works (Phase 2: rules and playlists)

- **Auto-add rules**: when feeds refresh, new episodes that match a rule go to the top or end of
  Up Next or a playlist. Conditions: which podcasts, length, release age, words in the title or
  notes, words to exclude, downloaded, favourites, trailers and bonus episodes. Rules are ordered;
  when two send an episode to the same place, the higher one wins. The editor shows what the rule
  would have caught in the last 30 days.
- **Expiry**: a rule (or a podcast's auto-add setting) can remove episodes that haven't been
  started a set number of days after release, e.g. news after 3 days. Started and playing
  episodes never expire. Up Next shows which rule added an episode and when it expires.
- **Playlists**: manual playlists (drag to reorder, swipe to remove, add from a podcast page or
  episode, optionally downloaded within the storage cap) and smart playlists (a saved filter with
  a sort order and size, re-evaluated live). Both are in Android Auto.
- **Intro and outro trim** per podcast: playback starts past the intro and moves on at the outro.
- Finished episodes leave playlists as well as Up Next. Expiry, trims and playlist changes are
  logged for future statistics.

## What works (Phase 3: transcripts, clips and ads)

- **Publisher transcripts**: Podcasting 2.0 transcript links (JSON, WebVTT, SRT, HTML, plain
  text) are fetched when an episode downloads, or on request, and merged into readable lines.
- **On-device transcription**: free and private, using [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
  (MIT) built into the app. Pick and download a model in Settings (Tiny, Base, Small, or a
  multilingual Base). Downloaded episodes are transcribed in the background, Up Next first,
  only while charging by default; "Transcribe" on an episode does it right away. A transcript you
  delete isn't made again until you ask for it.
- **Who's talking**: the player's Sound page tells speakers apart with a small speaker recognition
  model, [WeSpeaker CAM++](https://github.com/wenet-e2e/wespeaker) (VoxCeleb, CC BY 4.0), run on the
  device with ONNX Runtime. The model (29 MB) downloads once, by itself on Wi-Fi only.
  Whatever is in the player and the top of Up Next is measured by itself once downloaded, on the phone and the PC.
- **Names for the voices**: from people saying their own name, the episode title, the feed's person tags,
  or the PC's language model. A show's hosts are remembered by voice, so later episodes know them
  without being told. Tap a name to correct it. With "Sync with the PC player" on, saved voices are shared
  with your own PC through your own Dropbox.
- **Transcript by person**: each turn has a name and colour, one person's words can be shown alone, and
  ads fold to one line.
- **Follow-along transcript**: the current line is highlighted and kept in view, tap a line to
  play from there, find within the episode, and the current line shows under the player title.
- **Search across every transcript** (SQLite full-text index): words, prefixes or "a phrase";
  tap a hit to play from that moment or open the transcript there.
- **Clips**: in the player, tap Clip at the start and again at the end, or save the last 30
  seconds; in a transcript, long-press a line and tap more lines to choose the words. Each clip
  keeps its time range and transcript text, plus the audio cut from the downloaded file without
  re-encoding (MP3 frames, or AAC / Opus / Vorbis remuxed). Share a clip's audio and text, add a
  note, and export everything as a zip (`clips.md`, `clips.json` and the audio files). Clips made in the PC app
  come along too, and yours go there.
- **Ads**: ad breaks are found in on-device transcripts (sponsor phrases such as "brought to you
  by" or "promo code", grown over the surrounding lines and ended by "back to the show") and in
  chapters titled as ads. They show on the progress bar, "Skip ad" lights up and jumps to the
  end of the break, and the notification, lock screen and car get a Skip ad button. Per podcast,
  ads can be skipped automatically, with an undo. Ads are inserted per download, so detection
  runs on each downloaded file, and podcasts with automatic skipping are always transcribed on
  the phone rather than from the publisher's transcript.

## What works (Phase 4: statistics and export)

- **Listening stats** (Podcasts › ⋮ menu, or Settings › Your data): last 7 days, 30 days, this year
  or all time. Time listened and audio covered, time saved by speed, average speed, a bar per day
  (or week), streaks, top podcasts, when you listen (hour and weekday), how you listen (speaker,
  Bluetooth, car… and at what speed), listening by device (each car, pair of earbuds or speaker
  by its name, with time, episodes, days and average speed), and what you chose: finished, dropped part-way (with how far
  you got), and passed over without starting. "Stood out" ranks episodes by favourites, clips,
  rewinds and transcript use. Time is counted from the audio actually covered, so a killed app or a
  forgotten pause doesn't inflate it.
- **Yearly recap**: the year's hours, top podcasts and episodes, biggest day, busiest month,
  favourite day and time, usual speed, longest streak.
- **CSV export** from the stats screen: sessions, episodes, days, podcasts and the raw event log.
- **Nightly export** (Settings › Nightly export) to a folder chosen with the system picker or to
  Dropbox, around 3 AM, battery permitting, only sending files that changed:
  - `episodes/`: a readable page per episode listened to, starred or clipped, with what you did,
    show notes, chapters, clips and notes, and the transcript; plus an index.
  - `stats/`: a summary, a recap per year, and the CSVs.
  - `data/`: the event log, subscriptions (OPML), and `library.json` with played, position and
    favourite per episode (by feed URL and guid), so the history can move to another app or device.
  - `backups/`: one file a day for a week, with everything needed to go on with on another phone.
- **Restore from a backup** (Settings › Backup & export, or Add podcasts on a new phone): podcasts
  with their folders and settings, Up Next, playlists and rules, places, played marks, stars and
  clips, stats, and the app's settings, each if you want it. It adds what's missing and removes
  nothing. Dropbox and the Podcast Index key aren't in a backup.
- **Dropbox** uses your own Dropbox app, so no keys are built into PodcastPlayer: create an app at
  dropbox.com/developers/apps with "App folder" access and the `files.content.write` and
  `files.content.read` permissions, paste its app key in Settings, tap Connect, approve, and paste
  the code Dropbox shows. Files appear under Apps › (the app's name).
- Unsubscribing keeps the names of episodes with history, so stats still show them.

## Project layout

| Module | Contents |
| --- | --- |
| `shared` | Platform-independent Kotlin: XML, RSS and OPML parsing, Up Next operations, download and storage rules, auto-add rules, smart playlists, expiry and trim, transcript parsing and search queries, ad detection, MP3 frame cutting, clip export, playback event model, listening statistics, recaps, CSV and export pages. Unit-tested on the JVM. |
| `androidApp` | Compose UI, Media3 playback service, Room database, WorkManager downloads and transcription, whisper.cpp JNI bridge (`src/main/cpp`, arm64 only). |
| `phoneUpdate` | Source both phone apps build in: finding, checking and installing a newer version. |

## Building

Requires JDK 17+ and the Android SDK, with the NDK and CMake for the on-device transcription
library (Gradle installs them if missing; CMake fetches whisper.cpp at a pinned commit).

```sh
./gradlew :shared:jvmTest                 # core tests
./gradlew :androidApp:assembleDebug        # debug APK
```

Every push builds APKs in GitHub Actions (see the **Build** workflow's artifacts), which can
be installed with `adb install` or by opening the file on the phone. Once a release key is set
up as repository secrets, `podcastplayer-release-apk` is signed with it and each build installs
over the previous one. See [docs/SIGNING.md](docs/SIGNING.md).

A merge to `main` that changes a phone app also publishes its signed APK on the releases page
(`phone-v0.1.<build>`). Both phone apps look there a few times a day while they're open and offer
"Update now" when there's a newer one (`phoneUpdate/`, shared by both). The first time, Android asks
whether the app may install apps. Installing an APK by hand keeps working: it's the same file with
the same key.
