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
  Storage cap, minimum free space, delete-after-played, favourites protected.
- **Up Next**: drag to reorder, swipe to remove, play next / play last, auto-add new episodes
  per podcast. The player's playlist mirrors Up Next; finished episodes leave the queue.
- **Podcast page**: All / Unplayed / In progress / Played / Favourites / Downloaded filters,
  newest or oldest first, multi-select (long-press) to queue, mark played or download.
- **Playback** (Media3): 0.5x–3x in 0.05 steps, per-podcast speed, skip silence, configurable
  skip intervals, manual skip-ad button, sleep timer (minutes or end of episode), rewind a
  little after a long pause, pause when headphones disconnect.
- **Controls everywhere**: media notification, lock screen, Bluetooth / headset (next and
  previous skip within the episode), Android Auto browse (Up Next, new, downloaded), watch
  media controls.
- **Episode details**: show notes with links, chapters, date, length, size, people, status.
- **Listening log**: every play, pause, seek, skip, speed change and queue change is recorded
  from day one for future statistics.
- Large screens and unfolded foldables show Up Next and the player side by side.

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

## Project layout

| Module | Contents |
| --- | --- |
| `shared` | Platform-independent Kotlin: XML, RSS and OPML parsing, Up Next operations, download and storage rules, auto-add rules, smart playlists, expiry and trim, playback event model. Unit-tested on the JVM. |
| `androidApp` | Compose UI, Media3 playback service, Room database, WorkManager downloads. |

## Building

Requires JDK 17+ and the Android SDK.

```sh
./gradlew :shared:jvmTest                 # core tests
./gradlew :androidApp:assembleDebug        # debug APK
```

Every push builds APKs in GitHub Actions (see the **Build** workflow's artifacts), which can
be installed with `adb install` or by opening the file on the phone. Once a release key is set
up as repository secrets, `podcastplayer-release-apk` is signed with it and each build installs
over the previous one. See [docs/SIGNING.md](docs/SIGNING.md).
