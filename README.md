# Chorus

A deliberately tiny, fully local music player for Android. It plays audio already on
the phone. Nothing else.

**Release APK: ~1.7 MB** (R8 full mode, English-only locales, resource shrinking). No
Compose, no Material, no DI framework, no analytics, no crash reporting, no ads,
**no INTERNET permission** — the app cannot phone home even if it wanted to.

## Build / install

You need a JDK (17 or newer) and the Android SDK. Point the build at your SDK with
`local.properties` (`sdk.dir=/path/to/Android/sdk`) or the `ANDROID_HOME` environment
variable, then:

```bash
./gradlew :app:assembleDebug      # a debug build, signed with the standard debug key
./gradlew :app:assembleRelease    # a release build (see "Signing" below)

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.bee.chorus/.MainActivity
```

Debug builds are ~7.5 MB (unminified, full Kotlin stdlib) — always check the *release*
APK when you care about size.

### Signing

Release builds are signed with a real key, never the shared debug one. The keystore and
its credentials stay out of the repository: put a `keystore.properties` in the repository
root with

```properties
storeFile=/absolute/path/to/chorus-release.keystore
storePassword=…
keyAlias=chorus
keyPassword=…
```

and the release build will use it. Without that file a release build fails with a clear
message rather than falling back to the debug key; debug builds are unaffected and always
use the standard debug keystore.

## Why the stack is this thin

- **No Compose** — the Compose runtime costs APK size and RAM we do not need for six
  screens of lists and a player.
- **No Material Components** — the heaviest dependency pulled in. Everything is built
  from framework widgets plus shapes/gradients created in code, so the "designed" look
  (rounded art, styled seek bar, blurred backdrop, elevated artwork) costs **zero
  image assets**.
- **Plain SQLite** (`SQLiteOpenHelper`) for playlists — no Room, so no annotation
  processor and no build-time codegen.
- **Media3** is the only substantial dependency, and only for playback/MediaSession.

## Features

Background playback with a media notification and lock-screen/Bluetooth controls,
tracks + albums browse, live search, playlists (local SQLite), queue with shuffle and
repeat (off / all / one), full-screen player with seek, mini player with a progress
hairline.

Playlists are fully editable: long-press a track or album row to add it to an existing
or new playlist, and long-press a saved playlist to rename, export, or delete it.

**M3U import and export** — the playlist long-press gets an **Export** action that
writes a standard `.m3u8` (UTF-8, `#EXTM3U` header, `#EXTINF` duration + title lines)
to a location you pick with the system file picker. **Import playlist** (Lists tab)
reads `.m3u`/`.m3u8` the same way — comments, directives, relative and absolute paths —
matches entries against the library by file path, skips what is not on the phone, and
reports matched/unmatched counts in one toast. Importing a file you have imported
before updates that playlist rather than duplicating it.

**Folder browse** — the Folders tab walks music by the folder it lives in: a
tappable breadcrumb rooted at the common parent of every track, subfolders with track
counts, and the folder's own tracks underneath as ordinary track rows. The tree is
derived from the in-memory library on each visit; nothing is cached to disk.

**Favourites** — star any track row or the current track in the full player. The set
lives in SQLite (`playlists.db`), shows up everywhere at once, and gets a "Favourites"
browse entry above "+ New playlist"; long-press inside it to un-star.

**Play counts** — every track change increments a `play_stats` row (counted once per
real transition, never on resume or seek), and the track list can be sorted by
**Most played**, **Recently played** or **Recently added** (newest files first) alongside
A–Z.

**Sleep timer** — in the full player, in the mode row beside shuffle, repeat and the
favourite star: 15/30/45/60 minutes or "end of track". Pauses playback when it fires, shows
the time remaining while armed, cancels cleanly. In the last ten seconds it glides the
volume down to nothing before pausing. In-memory only: it does not survive the
process being killed.

**Crossfade** — the blend between tracks, off or 2–10 seconds (Setup tab). Equal-power
cos/sin ramp: the outgoing track fades down exactly as the incoming one fades up, so the
loudness stays flat across the seam (a linear ramp dips −3 dB mid-fade). Armed from the
player's clock at the fade point, so the ramp always finishes even if the ticker wakes
up late.

**Android Auto** — the phone appears in the car's media apps: browse Albums, Artists and
Playlists, pick a track, and it plays through the car. Handled by the same
`PlaybackService` (a MediaLibraryService) serving the notification — no extra process,
no extra permission, and the browse tree reads the same MediaStore the app browses.

**Most played and Recently added** — the Lists tab has two smart lists above the saved
playlists, built from the existing play counts and the library's date-added: your
top tracks by plays, and the newest files first. Long-press a row to add it to a
playlist like anywhere else.

**Share to Chorus** — any app that can share an audio file can hand it straight to
Chorus: the share sheet offers it for audio (and the `application/octet-stream` that
download managers mislabel their audio as), the file is copied into
`Music/Chorus Shared/` and classified immediately, and one dialog asks **Play now**
(inserted after the current track, so the queue survives), **Add to queue** (which
never starts playback on its own), or **Close**. Works from a cold process. Chorus
still never fetches anything itself — no INTERNET permission — it only ever copies a
file another app on the phone already has. Video shares are not offered: this is an
audio player.

**Artists** — the Albums tab's sort bar opens with an **Artists** door into a two-level
browse: every artist with their album count (art from their first record), and one
artist's albums underneath behind a tappable breadcrumb. Back steps out one level at a
time, exactly like the Folders tree.

**Genres and languages** — the Albums tab also has a **Genres** door beside Artists:
every MediaStore genre with its track count, then that genre's tracks behind a
breadcrumb. And the whole interface is translated into German, French, Spanish,
Brazilian Portuguese, Italian, Russian, Polish and Dutch.

**Backup and restore** — the Setup tab's **Back up and restore** action writes settings,
playlists and favourites to one JSON file through the system file picker, and reads one
back: playlists merge by name (same name replaces the tracks), settings apply on the
next restart.

**Keep and rearrange** — the queue's header gets **Save**, which turns the current queue
into a real playlist (name it, it appears in the Lists tab; the queue itself keeps
playing). A long-press on a playlist row now offers **Move up / Move down / Remove**
instead of deleting outright, so playlists can be reordered by hand — the move swaps
database positions, so a track added twice moves exactly the copy you pressed. And
**Favourites** gains its own **Export** button, writing a standard `.m3u8` through the
system file picker just like a saved playlist.

**Queue editing** — long-press a queue row to move it up/down or remove it, or use
**Clear all** in the queue's header to empty the whole thing behind one confirmation;
edits go through the shared MediaController so the lock screen sees the same queue.

**Lyrics** — the lyrics control in the full player's time row swaps the artwork square
for a read-only lyric sheet. Sources, in order: an ID3v2 USLT/SYLT tag inside the file,
then a `.lrc` sidecar beside it (same basename), then a plain `.txt` sidecar. Timestamped
lyrics highlight and auto-scroll with playback on the player's existing 500 ms tick; those
without timestamps are one scrollable block. Parsed by hand — no dependency — and no
lyrics simply says so in one line.

**ReplayGain** — loudness tags (FLAC, Ogg, MP3, MP4; hand-written parsers) level the
volume across the library. The mode is a setting: off, track gain or album gain, and the
change applies to the track that is already playing.

**Home-screen widget** — a resizable mini player (title, artist, prev / play-pause /
next) with the album art thumbnail, driven through the same single MediaController as
the app and updated from the service's player listener. Zero image assets, no polling.

Empty screens say so in one friendly line (search, queue, playlists).

**Track info** — long-press the title in the full-screen player for the file's facts:
artist, album, disc and track, length, bitrate, codec, size, both timestamps, and the
path. **Edit tags** right there fixes the metadata of an MP3 — title, artist, album,
year — prefilled from the file's own ID3 frames. The write is strictly in-place: a new
value must fit the existing frame, or it is refused rather than shifting bytes around;
the system's own file-consent dialog gates every write, and only MP3 (ID3v2.3/2.4) is
offered. "Show in folder" jumps the Folders tab to the directory holding that file.

**Back goes back** — the system back gesture steps *out* instead of closing the app:
up a directory in the Folders tab, out of a playlist detail back to the Lists tab, out of
any tab to the track list, and out of the full-screen player to the library — even when
the player was opened straight from the media notification on a cold start. The app only
closes from the track list, the normal way.

**Setup tab** — the settings that are actually settings: ReplayGain mode, an equaliser
(off, one of the phone's own presets, or a slider per band), crossfade (off or 2–10
seconds), skip distance (5/10/15s),
resume where you left off, start shuffled, play on connect, restore the queue after a
reboot, rescan the music library, cycle mode, and the version and licences. Light/dark
is *not* among them: the app follows the phone.

**Cycle mode** (Setup tab only) — for use on
a bike. Switches to a high-contrast theme (pure black/white, whichever way round the
phone's UI mode has it) and enlarges every touch target to 72dp for gloved hands.
Persisted in SharedPreferences.

## Theming

**Light/dark is the system UI mode.** There is no in-app toggle and no setting — the app
follows the phone. `Theme.Chorus` is `Theme.AppCompat.DayNight.NoActionBar`, so switching
the phone between light and dark recreates the activities and every screen re-themes.
Cycle mode is the one manual override, and it is deliberate: it is high-contrast plus
big touch targets for sunlight and gloves, not a light/dark preference — so it still
follows the phone's UI mode, with an inverted high-contrast twin in the night set. It is
toggled only from the Setup tab — there is deliberately no appearance control in the
full-screen player, so nothing in the player can pull the app off the system's light/dark.

Colours are **design tokens**, not literals:

- `res/values/attrs.xml` declares the token names as theme attributes.
- `res/values/colors.xml` holds all four palettes (`chorus_light_*`, `chorus_dark_*`,
  `chorus_cycle_*` for the light side, `chorus_cycle_dark_*` for the night side).
- `res/values/themes.xml` maps `Theme.Chorus.Base` → the light palette and
  `Theme.Chorus.Cycle` → the light palette plus the cycle overrides.
  `res/values-night/themes.xml` redefines both against the dark palette and its cycle
  twin.

Layouts reference `?attr/chorusXxx`; Kotlin resolves them through `ui/Theming.kt`. **Do
not reference a themed colour as `@color/…` from a layout**: a `@color` resolves by
resource *configuration*, not by theme, so it hands back whichever palette the device's UI
mode selects and silently disagrees with the cycle theme. That is why the palettes have
distinct names and there is no `values-night/colors.xml`.

Two things that look wrong but are not:

- **System-bar icon colour is set in code**, not in the theme. At `targetSdk 35+` the
  platform forces edge-to-edge and ignores `android:statusBarColor` /
  `android:windowLightStatusBar` outright. `Theming.applySystemBars` measures the themed
  background's luminance and sets the icons through the insets controller;
  `CycleMode.applyTheme` calls it for both activities.
- **The full-screen player is no longer pinned dark.** It follows the same DayNight
  theme as the rest of the app. In the light themes (cycle included) the artwork square sits
  on its own near-black card (`chorusPlayerArtCard`) and the legibility scrim ramps to
  near-white instead of near-black, so a pale sleeve still reads on a pale page. In the
  dark themes the card token is transparent and the player looks exactly as it did before.
- **Cycle mode does not pin the app to light.** It only overrides contrast (pure black on
  pure white) and, in code, target size; the phone's UI mode still decides which twin of
  `Theme.Chorus.Cycle` applies. That is why ticking it on a phone in dark mode keeps the
  app dark.

## Layout

```
data/      Track/Album models, LibraryReader (MediaStore), M3u (playlist text), PlaylistStore
           (SQLite: playlists, favourites, play_stats, playlist_origin, queue), Favourites
           (app-wide liked set), Settings
lyrics/    Lyrics model, LRC/plain-text parser, ID3v2 USLT/SYLT reader, LyricsLoader
playback/  PlaybackService (MediaSessionService + play counting + queue restore),
           PlayerHolder (single shared controller), SleepTimer, ReplayGain + tag parsers
ui/        Art loader, adapters, PlayerPanel, MiniPlayer, LyricsPanel, Search/Queue/
           Playlist/Folder panels, CycleMode, Dialogs (one theme for every menu),
           Theming (design-token + system-bar resolution)
widget/    ChorusWidget (home-screen mini player over the same PlayerHolder)
MainActivity, PlayerActivity
```

`PlayerHolder` owns the only `MediaController`. Every screen is a view over it, so the
mini player and the full player can never drift apart.

## Things worth knowing (hard-won)

- **`ContentResolver.loadThumbnail()` does not work for album art.**
  MediaProvider routes `loadThumbnail` to `ensureThumbnail()`, which only dispatches on
  URI codes 2/101/117/201/701/801 — `audio/albumart/#` is `0x78` (120), so it falls
  through to `throw new FileNotFoundException()`. `Art.kt` instead uses
  `openTypedAssetFileDescriptor` with **no** size hint (so MediaProvider takes the
  `openFileCommon()` path, which does handle `0x78`) and decodes via `ImageDecoder` with
  a computed `setTargetSampleSize`. Do not "simplify" this back to `loadThumbnail`.
- **Album art is bounded on purpose.** `Art` uses one shared 2-thread pool and a
  size-based `LruCache` (heap/8), subsamples to the requested size, and negative-caches
  the few albums with no art so they aren't re-hit on every bind. Never add full-size
  bitmaps to a list.
- **`targetSdk 36` forces edge-to-edge on Android 15+.** Both activities install an
  `OnApplyWindowInsetsListener`; without it the tab strip renders under the status bar.
  Neither activity declares `android:configChanges`, so a `uiMode` change recreates them
  and the DayNight theme re-resolves — keep it that way.
- **`MediaStore.Audio.Media.YEAR` is frequently 0.** Subtitles omit it when `<= 0` and
  never emit dangling `•` separators.
- The player runs a ~500ms tick **only while playing and attached** (Media3 has no
  position callback), self-cancelling otherwise. That is what moves the seek bar, and the
  lyrics sheet rides the same tick — it has no timer of its own.
- **Lyric sidecars are best-effort by platform.** The `.lrc`/`.txt` path comes from
  MediaStore's DATA column, and plain-file reads of non-media files are only granted below
  API 29; on newer releases the read is refused and the embedded tag (if any) wins. An
  embedded USLT/SYLT tag always works.
- **The widget holds no controller of its own.** Its buttons are broadcasts that go
  through `PlayerHolder`, so there is still exactly one MediaController; updates are
  pushed from `PlaybackService`'s `onEvents`, never polled.

## Not done

- No "similar songs", no online anything — by design.
- Gapless playback is left at ExoPlayer's default (encoded gapless); crossfade is the
  deliberate blend mechanism on top of it.

## Licence

Chorus is free software: **GNU General Public License, version 3 only** (GPL-3.0-only).
The full text is in [`LICENSE`](LICENSE), and it ships inside the app as well (Setup tab ->
*Version and licences* -> *Licence*), which is what the GPL asks of a distributed binary.

Copyright (C) 2026 Bradley McLennan.

## Third-party components

Chorus bundles no third-party code beyond these dependencies, all of which are under the
Apache License 2.0:

| Component | What for |
|---|---|
| `androidx.core:core-ktx` | AndroidX helpers |
| `androidx.appcompat:appcompat` | AppCompat widgets and the DayNight theme |
| `androidx.recyclerview:recyclerview` | The list rows |
| `androidx.media3:media3-exoplayer` | Playback |
| `androidx.media3:media3-session` | MediaSession, the notification, lock-screen controls |
| Kotlin standard library, Gradle, AGP | Build-time only, not shipped in the APK |

The Apache-2.0 notices for these live in their own artefacts; the app's own licence
covers Chorus itself.

## Icons

Every icon in the app - play, pause, skip, shuffle, repeat, the star, the clock, the
lyric sheet - is a hand-drawn vector in `res/drawable/ic_*.xml`. No icon font, no image
assets, no third-party icon set.
