# Tooling and path update report

**Date:** 2026-12-19
**Branch:** `chore/tooling-update` (7 commits ahead of `main`; local only, not pushed or merged)
**Status:** complete. The debug build and unit test run pass. Phone, Chromecast, drag-to-reorder and release build are still untested.

No app bugs were fixed. One app source file changed, to follow a renamed Compose class.

## 1. PC tools

| Tool | Before | Now |
|---|---|---|
| Android Studio | Panda 4 (2025.3.4) | Rabbit 3 Patch 1 (2026.2.3.7) |
| Java bundled with Studio | 21.0.10 | 25.0.4.1 |
| Git | 2.53.0 | 2.56.1.windows.2 |
| GitHub CLI | 2.89.0 | 2.108.0 |
| Node.js 24 | 24.14.0 | 24.22.3 |
| Python 3.14 (`<Python folder>`) | 3.14.3 | 3.14.11 |
| Android platform-tools (adb) | 37.0.0 | 37.0.3 |
| Android emulator | 36.5.11 | 37.3.10 |
| SDK command-line tools | not installed | 24.0 |
| SDK platform 37.1 | not installed | installed (the project builds against this) |
| SDK platform 37.0 and sources | not installed | installed by Studio's SDK update; not needed by the project |

Not updated: a second Python 3.14.3 (installed by Python's own manager) and Python 3.12.10. The app uses neither. Claude Code is 2.1.353; no check was made for a newer version.

## 2. Paths

| Item | Before | Now |
|---|---|---|
| Android Studio folder | `<old Android Studio folder>` | `<Android Studio folder>` |
| `org.gradle.java.home` in `gradle.properties` | `<old Android Studio folder>/jbr` | `<Android Studio folder>/jbr` |
| Windows `JAVA_HOME` (user) | `<old Android Studio folder>\jbr` | `<Android Studio folder>\jbr` |
| Windows `JAVA_HOME` (machine) | `<Android Studio folder>\jbr` | unchanged; this folder now exists |
| Claude Code's saved build command | old `H:` path | new `C:` path |
| Old `<old Android Studio folder>` folder | 3.1 GB | deleted |

- The Android SDK stays in `<Android SDK folder>`.
- The build itself runs on Java 21, pinned in `gradle/gradle-daemon-jvm.properties`. Gradle uses its own Temurin 21.0.7 copy in `<Gradle JDK folder>`. Studio's Java 25 only launches Gradle.
- `.claude/settings.local.json` still has old permission entries naming the `H:` path. They don't affect the build.

Build command from bash:

```bash
JAVA_HOME="<Android Studio folder>/jbr" ./gradlew assembleDebug
```

## 3. Build tools

| Item | Before | Now |
|---|---|---|
| Gradle | 9.4.1 | 9.9.4 |
| Android Gradle Plugin | 9.2.1 | 9.5.3 |
| Kotlin | 2.2.10 | 2.5.0 |
| KSP | 2.3.2 | 2.3.16 |
| Hilt | 2.59.2 | 2.61 |
| compileSdk | 36 | 37.1 |
| targetSdk | 36 | 36 (unchanged) |

## 4. Libraries

| Library | Before | Now |
|---|---|---|
| Compose BOM | 2024.09.00 | 2026.12.00 |
| Core KTX | 1.16.0 | 1.20.0 |
| AppCompat | 1.7.0 | 1.8.0 |
| Activity Compose | 1.10.1 | 1.13.1 |
| Lifecycle | 2.9.0 | 2.11.1 |
| Navigation | 2.9.0 | 2.10.2 |
| AndroidX Hilt (navigation, work, compiler) | 1.2.0 | 1.4.0 |
| Room | 2.7.0 | 2.8.5 |
| DataStore | 1.1.2 | 1.2.1 (held, see section 5) |
| WorkManager | 2.10.0 | 2.12.0 |
| DocumentFile | 1.0.1 | 1.1.0 |
| Media3, including Cast | 1.5.0 | 1.11.1 |
| Google Cast framework | 21.5.0 | 23.0.0 |
| MediaRouter | 1.7.0 | 1.9.1 |
| OkHttp | 4.12.0 | 5.5.1 |
| Coil | 3.4.0 | 3.7.0 |
| Coroutines | 1.9.0 | 1.11.0 |
| Gson | 2.11.0 | 2.15.0 |
| Reorderable | 2.4.0 | 3.1.0 |
| Retrofit | 2.11.0 | removed (unused) |
| AndroidX JUnit | 1.2.1 | 1.3.0 |
| Espresso | 3.6.1 | 3.7.0 |
| MockK | 1.13.12 | 1.14.13 |
| JUnit | 4.13.2 | 4.13.2 (already current) |

## 5. Workarounds to remember

1. **Keep DataStore at 1.2.1.** With 1.3.0 the app froze at startup in 4 of 20 cold starts; with 1.2.1 it was 0 of 20. The likely cause was `PlaybackService.onCreate`, which blocked while it read settings. That code is gone since 2026-12-20, but 1.3.0 has not been tried again: repeat the cold-start test before upgrading.
2. **Forced `kotlin-metadata-jvm` 2.5.0** in `app/build.gradle.kts`. Hilt 2.61 can't read Kotlin 2.5 classes without it. Remove it once Hilt supports Kotlin 2.5.
3. **Kotlin plugin declared but not applied** in the root `build.gradle.kts`. This sets the compiler version for the Android plugin's built-in Kotlin.
4. **Compose BOM added to the instrumented tests** so lint can resolve their dependencies.

App source change: `SmartPlaylistDetailScreen.kt` uses `ExposedDropdownMenuAnchorType` in place of the old `MenuAnchorType`.

## 6. Checks

| Check | Result |
|---|---|
| Debug build, after each stage and with the new Studio's Java | Pass |
| Build after deleting the old Studio folder | Pass |
| Unit tests | Pass, but there is only one placeholder test |
| Instrumented test build | Compiles; the tests were not run |
| Lint | **Fails: 44 errors**, as before the update (43 existing, 1 new) |
| Update over existing data (emulator) | Pass: 4 feeds and 2,680 episodes kept, database intact |
| Playback, pause, notification, queue display, feed refresh, playlist editor, download (emulator) | Pass, no app crashes |
| Project in the new Android Studio | Opened by the owner; no tracked files changed, and the build passed afterwards |

- The new lint error is `NonObservableLocale` at `MyEpisodesScreen.kt:205`. There are also 28 lint warnings.
- "No response to onStartJob" errors from the feed refresh job appeared under heavy emulator load on both the old and updated app, so they are not attributed to the update.
- The emulator checks were done before the Java path commit (`1600ea9`), which changes no app code.

**Not tested:** Chromecast, the drag-to-reorder gesture, a real phone, a release build.

**Expected change:** with the new Media3, the playback notification may stay for about 10 minutes after pausing.

## 7. Commits

| Commit | Change |
|---|---|
| `c6144c0` | Compose BOM for instrumented tests |
| `1032e50` | Gradle and Android Gradle Plugin |
| `3441526` | Kotlin, KSP, Hilt, compileSdk |
| `9a9e3ca` | Compose, AndroidX, Coil, test libraries; Retrofit removed |
| `5dc9176` | Media3, Cast, MediaRouter, Reorderable, OkHttp |
| `a6c4ba9` | DataStore held at 1.2.1 |
| `1600ea9` | Java path in `gradle.properties` |

## 8. Still open

- Test on a real phone, including Chromecast and drag-to-reorder, then merge into `main`.
- `CLAUDE.md` is out of date (for example, it says target SDK 34). It was left alone as instructed.
- `okhttp-logging` is included in the build (`app/build.gradle.kts:112`), but no app code uses it. It can be removed.
- App bugs are listed in `AUDIT.md` on the `docs/code-audit` branch. Fixes wait for the owner's approval.
