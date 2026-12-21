# IzzyOnDroid inclusion request (ready to paste at codeberg.org/IzzyOnDroid/repodata/issues)

Title: Inclusion request: Chorus (com.bee.chorus)

The app complies with the App Inclusion Policy:
- FOSS: GPLv3, LICENSE committed; the licence text even ships inside the APK
- Source: https://github.com/damaged-pixl/chorus (public, releases tagged v1.0/v1.1)
- Signed release APK attached to each GitHub release (developer-signed)
- No trackers, no ads, no analytics — the app has no INTERNET permission at all
- Fully local: plays audio already on the device (MediaStore), Media3 1.11.1
  (Apache-2.0) is the only substantial dependency
- Fastlane metadata in-repo: fastlane/metadata/android/en-US (title, descriptions,
  changelogs 1.txt/2.txt)
- versionCode 2 / versionName 1.1 (ascending), tags match releases

Description: Chorus is a tiny, fully local music player (~1.7 MB APK): crossfade,
ReplayGain, equaliser, synced lyrics, playlists/M3U, sleep timer, widget, queue
persistence, tag editing — no network access by design.

Latest APK: https://github.com/damaged-pixl/chorus/releases/tag/v1.1

---

# Official F-Droid (gitlab.com/fdroid/fdroiddata)

1. Fork gitlab.com/fdroid/fdroiddata (needs your GitLab login)
2. Copy ~/dev/chorus/fdroid/com.bee.chorus.yml to metadata/com.bee.chorus.yml in your fork
3. MR to fdroiddata; their CI builds com.bee.chorus from the v1.1 tag

Note: official F-Droid builds and signs with THEIR key — installing that build over
your current install needs an uninstall (app data lost). IzzyOnDroid ships
developer-signed APKs, so it installs straight over with data intact.
Also: the buildserver may not have AGP 9.4.1 / compileSdk 37 yet; the MR may have
to wait for their toolchain or pin an older one.
