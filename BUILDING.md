# Building Chorus

Developer notes: how to build, how the stack stays thin, and the layout of the code.
User-facing documentation lives in [README](README.md).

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

## Code layout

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

## Theming internals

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
- **The full-screen player is not pinned dark.** It follows the same DayNight
  theme as the rest of the app. In the light themes (cycle included) the artwork square sits
  on its own near-black card (`chorusPlayerArtCard`) and the legibility scrim ramps to
  near-white instead of near-black, so a pale sleeve still reads on a pale page. In the
  dark themes the card token is transparent and the player looks exactly as it did before.
- **Cycle mode does not pin the app to light.** It only overrides contrast (pure black on
  pure white) and, in code, target size; the phone's UI mode still decides which twin of
  `Theme.Chorus.Cycle` applies. That is why ticking it on a phone in dark mode keeps the
  app dark.

## Hard-won internals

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

## Deliberately not done

- No "similar songs", no online anything — by design.
- Gapless playback is left at ExoPlayer's default (encoded gapless); crossfade is the
  deliberate blend mechanism on top of it.

## Dependencies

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

Every icon in the app — play, pause, skip, shuffle, repeat, the star, the clock, the
lyric sheet — is a hand-drawn vector in `res/drawable/ic_*.xml`. No icon font, no image
assets, no third-party icon set.
