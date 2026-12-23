# Chorus

A tiny, fully local music player for Android. It plays the audio already on your
phone — nothing else. No ads, no accounts, no tracking, **no INTERNET permission**:
the app cannot phone home even if it wanted to. The whole thing is about 1.7 MB.

## Download

Grab the latest APK from
[Releases](https://github.com/damaged-pixl/chorus/releases), install it, done.
Chorus is free software: **GPL-3.0-only** — see [`LICENSE`](LICENSE).

## Screenshots

| Tracks | Albums |
|---|---|
| ![Tracks](screenshots/tracks.png) | ![Albums](screenshots/albums.png) |
| **Player** | **Bottom-sheet menu** |
| ![Player](screenshots/player.png) | ![Sheet](screenshots/sheet.png) |

## How it works

- **Your library, already there.** Chorus reads the music library your phone keeps,
  so anything you copy over (USB, downloads, another app) shows up on its own.
  You can also share an audio file straight to Chorus from any app.
- **Open it and play.** Tabs for tracks, albums, artists, genres, folders, playlists,
  search and a queue. Light and dark follow your phone automatically — there is no
  setting because there is nothing to set.
- **The extras, when you want them:** playlists (editable, import/export as `.m3u8`),
  favourites, play counts, lyrics (embedded tags or `.lrc` sidecars), an equaliser,
  ReplayGain loudness levelling, crossfade, a sleep timer, a home-screen mini-player
  widget and Android Auto.
- **It travels light.** Everything — playlists, favourites, the queue — stays on the
  phone in plain SQLite; you can back it all up to one JSON file and restore it.

## Languages

The interface is translated into German, French, Spanish, Brazilian Portuguese,
Italian, Russian, Polish and Dutch.

## Building or contributing

Build instructions, stack rationale and developer notes are in
[BUILDING.md](BUILDING.md).
