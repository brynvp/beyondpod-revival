# Code audit: restart in Claude Code

Audit date: 2026-12-19. Audited commit: `84df730` on `main`, level with `origin/main`.
No source file was changed.

**How far to trust this.** Findings come from reading the source, `CLAUDE.md` and the relevant spec
sections. Nothing was run on a device or emulator. Each P1 and P2 is marked:

- **Read**: the fault follows directly from the code.
- **Likely**: it also depends on Android or library behaviour that should be confirmed on a device.

Paths are relative to `app/src/main/java/com/wittrplayer/app/` unless they start with `app/` or `gradle/`. At the audited commit the app was
BeyondPod Revival and the folder was `mobi/beyondpod/revival/`; since 2026-12-23 it is WittrPlayer. File names below are the current ones, line
numbers those of the audited commit. `RevivalBackupManager` and the `BP.` log tags are named as they were then; both are gone.

## 1. Summary

- The debug build passes. Lint and the instrumented tests cannot run (P2-24).
- The most serious problems are data loss. A single tap on one setting can delete downloads across all feeds (P1-1).
- Queue playback does not work: "Play All" starts nothing, and tapping a queue row replaces the queue (P2-1, P2-2).
- Automatic feed updates are never scheduled on a fresh install (P2-4).
- Room migrations are sound: replaying 1→5 from every starting version gives the exported v5 schema.
- `LegacyBackupImporter` is unreachable. Recommendation: remove it (section 8).

Suggested fix order: P1-1 to P1-5, then P2-1 to P2-5, then P1-6 to P1-12, then the rest.

## 2. Repository state and recent changes

`git status`: no tracked file modified; about 45 untracked files (`COMMIT_PROMPT_*`, `FIX_PROMPT_*`, UAT notes, logs).

The last commit tagged `[phase-8]` is `1549ddf` (2026-05-03). The last tagged `[post-build]` is `17ea3b2` (2026-05-08).
Changes after that (48 commits):

| Period | Commits | What changed |
|---|---|---|
| 2026-05-10 to 05-14 | `8ac634c` to `f0d0772` | Date parsing, refresh routed through the worker, retention and stuck-download fixes |
| 2026-05-14 to 05-17 | up to `1f5d1dd` | v1.0.10 to v1.0.35: download windows, queue cursor, volume boost, player navigation, subscribe/category dialog |
| 2026-05-18 | `379c9a4` | Default playlists seeded at launch; My Episodes reads `isInMyEpisodes` |
| 2026-05-18 | `2d8206d` | Downloaded episodes added to My Episodes automatically, with a backfill on every launch |
| 2026-05-18 | `5434c4e` | Feed/Category ID field in the playlist block editor |
| 2026-12-15 | `84df730` | AGP 9.2.0 to 9.2.1 |

**Antigravity's share cannot be established from git.** Every commit has the same author, and 51 of 77 carry a
`Claude Sonnet 4.6` co-author line, including 29 of the last 30. The exception is `84df730`, which has no co-author line.
The only Antigravity references in the tracked files I searched are a JDK path problem (`gradle.properties:10`, `QA_REVIEW.md:224`).

## 3. CLAUDE.md compared with the repo

Not edited, as requested.

| CLAUDE.md | Actual |
|---|---|
| History ends at v1.0.34 | Missing `1f5d1dd`, `379c9a4`, `2d8206d`, `5434c4e`, `84df730` |
| (no version stated for latest work) | App version is still `1.0.35-beta` (35), although the three later commit bodies say v1.0.36 to v1.0.38 |
| No v1.0.25 or v1.0.26 entry | Untracked commit prompts exist for both |
| Target SDK 34 | `targetSdk` and `compileSdk` are 36 |
| Rule 7: no FK on `categoryId` | There is one, with CASCADE, since migration 3→4. CLAUDE.md's own migration list says so |
| v1.0.13: a *newer* episode fills a deleted slot | The query brings in the next *older* one |
| v1.0.6: resets DOWNLOADING/QUEUED ghosts | Only DOWNLOADING is reset (v1.0.9 narrowed it) |
| "core loop working end-to-end" | See P2-1, P2-2 and P2-4 |
| Lists `connectedAndroidTest` and `lint` | Neither can run (P2-24) |

## 4. Build result

| Command | Result |
|---|---|
| `assembleDebug --warning-mode all` | **Successful**, 35 s, 42 tasks (8 run, 34 up to date). No warnings printed |
| `:app:compileDebugKotlin --rerun` | Successful, 14 warnings (the incremental build hid them) |
| `testDebugUnitTest` | Passes, but the only test is the template `ExampleUnitTest` |
| `lintDebug` | **Fails**, no report produced (P2-24) |

The last three were not requested; I ran them to see the warnings and checks that the incremental build does not show.

Compiler warnings:

- 7 × annotation target will change (`@ApplicationContext` on constructor properties): `LegacyBackupImporter.kt:42`,
  `RevivalBackupManager.kt:39`, `DownloadRepositoryImpl.kt:36`, `FeedRepositoryImpl.kt:65`,
  `PlaybackNotificationManager.kt:17`, `PlaybackViewModel.kt:46`, `AddFolderFeedViewModel.kt:30`
- 2 × missing coroutines opt-in: `PlaybackViewModel.kt:123`, `QueueViewModel.kt:55`
- 1 × `@OptIn` has no effect: `PlaybackService.kt:113`
- 4 × deprecated API: `EpisodeNotesScreen.kt:81`, `FeedListWidgetProvider.kt:28`, `:40`, `:52`

## 5. P1: crash or data loss

### Data loss

**P1-1. One tap on a setting deletes downloads in every feed.** *Read.*
`ListPref` moves to the next value on each tap (`ui/screens/settings/SettingsScreen.kt:458`), and both retention setters run
cleanup immediately (`SettingsViewModel.kt:185-198`).
- "Delete episodes older than" defaults to Never, and the next value is **7 days**.
- "Keep at most" cycles 0, 1, 3, 5, 10, 20, 50. Going from 5 to 3 passes through **1**, which trims every feed to one episode.

Protected and currently playing episodes survive. Fix: use a picker, and confirm before deleting.

**P1-2. Manually downloaded older episodes are deleted as soon as they finish.** *Read.*
Completion calls `autoDownloadNewEpisodes` (`service/DownloadCompleteReceiver.kt:105`), which deletes any download outside the
newest `keepCount` (`data/repository/DownloadRepositoryImpl.kt:562-569`, `:668-675`). This affects the default strategy (keep 5).
Archived downloads are deleted the same way. It conflicts with spec §0.4 "User always wins"; §7.7 limits this cleanup to *played* episodes.

**P1-3. Global cleanup ignores the feed's strategy.** *Read.*
`runGlobalRetentionCleanup` (`DownloadRepositoryImpl.kt:715-756`) trims MANUAL feeds even when `allowCleanupForManual` is false,
and DOWNLOAD_IN_ORDER feeds, which spec §7.7 exempts. The age cleanup at `:536-548` also ignores strategy.
Virtual-folder episodes are marked DELETED and never restored, because `scanFolderFeed` skips known GUIDs
(`FeedRepositoryImpl.kt:420`). The user's own files in that folder are not deleted.

**P1-4. A refresh can undo the category just chosen, and other feed settings.** *Read.*
`refreshFeedLocked` reads the feed, fetches over the network, then writes the whole old copy back
(`FeedRepositoryImpl.kt:234-263`). The subscribe flow starts that refresh while the category dialog is open
(`AddFeedViewModel.kt:108-110`, `PodcastSearchViewModel.kt:105-107`), so `primaryCategoryId` can be overwritten with null.
Fix: update only the RSS columns.

**P1-5. Play history is lost for episodes older than 180 days.** *Read.*
`pruneOldEpisodeRows` (`data/local/dao/EpisodeDao.kt:348-357`, called at `FeedRepositoryImpl.kt:277`) deletes played rows without
checking whether they are still in the RSS. The next refresh re-inserts them as NEW. In-order feeds would then download them again.

**P1-6. Some settings download the whole back catalogue.** *Read. Uses data and storage rather than losing data.*
With unlimited keep (`DownloadRepositoryImpl.kt:590-595`, `:698-703`) or DOWNLOAD_IN_ORDER (`:598-608`), each completed download
frees a slot and the receiver queues another, until the feed is exhausted or free space falls below 50 MB.
On a feed's own settings, one tap on "Keep at most" moves from the global default to "No limit" and starts this immediately.

### Crashes

**P1-7. Downloading an episode with a non-HTTP URL crashes the app.** *Likely.* **Confirmed and fixed 2026-12-19.**
`DownloadManager.Request(...)` throws for anything but http/https, and it is built outside the `try`
(`DownloadRepositoryImpl.kt:367`; the `try` starts at `:381`). Callers launch it unguarded
(`FeedDetailViewModel.kt:209-218`, `MyEpisodesViewModel.kt:81-83`). Virtual-folder episodes (`content://`) reach it once
P1-3 or P2-10 has changed their state.

**P1-8. Feeds with about 1,000 or more episodes fail on Android 8 to 11.** *Likely.* **Confirmed and fixed 2026-12-19.**
Those versions allow 999 SQL variables per statement.
- Mark all played (`FeedDetailViewModel.kt:151-156`) and unsubscribe (`FeedRepositoryImpl.kt:158`): crash, as the exception is not caught.
- `archiveRemovedEpisodes` (`EpisodeDao.kt:339`): the refresh is reported as failed, so the feed never auto-downloads.

Spec §13 targets 5,000+ episodes per feed.

**P1-9. The player widget can crash the app on large artwork.** *Likely.* **Confirmed and fixed 2026-12-19.**
`widget/PlayerWidgetProvider.kt:80-86`, `:130-136` sends the full-size bitmap to the widget from an unguarded coroutine.
Android rejects widget bitmaps above a screen-size-based limit, and 3000×3000 artwork exceeds it on typical phones.

**P1-10. Volume boost setup can crash playback.** *Likely, on some devices.* **Fixed 2026-12-19 as a precaution, not confirmed.**
`LoudnessEnhancer(...)` can throw when the audio effect is unavailable. It is created on every play, even with boost off
(`service/PlaybackService.kt:647-654`), in a scope with no exception handler (`:83`).

**P1-11. Background entry points do not catch exceptions.** *Read.* **Fixed 2026-12-19.**
`DownloadCompleteReceiver.kt:54-60` and `BootReceiver.kt:38-60` use `try/finally` with no `catch`; `WittrPlayerApp.kt:46-51` has neither.
Any database or DataStore error there ends the process.

**P1-12. The download receiver can exceed the broadcast time limit.** *Likely.* **Confirmed and fixed 2026-12-19.**
`DownloadCompleteReceiver.kt:53-60` holds the broadcast open while `resolveRedirects` makes up to two requests with 15 s connect and
30 s read timeouts (`DownloadRepositoryImpl.kt:78-112`, `di/NetworkModule.kt:37-38`). Slow servers risk an ANR or a killed process.

### Found later

**P1-13. The playback service restarts itself in a loop.** **Fixed 2026-12-23**, found the same day while testing on the emulator (API 37), in the app
since 2026-12-20 (`a14a533`). After a pause, and after the last episode of the queue, the service was started about 100 times a second. The app used about
20% of a processor core and `system_server` more than one whole core, for up to 10 minutes, also on the home screen. That cost battery.
- Media3 keeps the service in the foreground for 10 minutes after playback stops. Every notification update in that time makes it send the
  service a start intent of its own (`MediaNotificationManager.startForeground`).
- `PlaybackService.onStartCommand` did not recognise that intent, so `ignoreStart` handled it as a command from another app. That ended in
  `triggerNotificationUpdate`, which made Media3 send the next one.
- The service now signs the starts that Media3 makes, by overriding `startForegroundService`. `PlaybackServiceStartsTest` covers a pause, the
  end of the queue and a command from another app.

## 6. P2: rule violation or broken feature

### Playback and queue

**P2-1. "Play All" and "Shuffle" do not start playback.** *Read.* **Fixed 2026-12-19.** `ui/screens/myepisodes/MyEpisodesScreen.kt:86-97` builds the queue
and then starts the service with no action. The service has no branch for that (`PlaybackService.kt:261-307`).

**P2-2. Playing from a queue or playlist replaces the queue (rules 1 and 2).** *Read.* **Fixed 2026-12-19.** Queue rows, playlist rows and My Episodes rows all send
`ACTION_PLAY_EPISODE`, which rebuilds the queue from that episode's whole feed (`PlaybackService.kt:280-293`, `:555-581`).
A SmartPlay or My Episodes queue is therefore lost on first tap. The "Play next: older" setting (`:831`) also has almost no effect,
because a newest-last feed queue always exists.

**P2-3. Finished episodes do not replay.** *Read.* **Fixed 2026-12-19.** The end position is saved and never reset, so playing again seeks to the end and
moves to the next episode (`PlaybackService.kt:438`, `:756-764`, `:780`).

**P2-6. Speed and intro/outro settings do nothing.** *Read.* **Fixed 2026-12-20.** Global and per-feed speed, per-playlist overrides, and skip intro/outro are
stored but never read by `PlaybackService`. The player's speed button works for the current session only.
The order is now playlist, feed, global. The speed button stores the new speed where the current one is set.

**P2-7. Chromecast is mostly unreachable.** *Read.* **Fixed 2026-12-20, not tested on a Cast device.** The player has no Cast button (`PlayerScreen.kt`, note near line 117).
If a session starts with nothing playing, `switchToCast` returns before setting `isCasting` (`PlaybackService.kt:455-457`),
so later episodes play on the phone.

**P2-8. The mini-player can stay hidden after a swipe.** *Likely.* **Confirmed and fixed 2026-12-20.** `ui/components/MiniPlayer.kt:68-82` resets only when
`hasActiveEpisode` changes, but `stop()` keeps the media item, so it stays true. Opening the full player recovers it.

**P2-9. Dragging in the queue probably stops after one step.** *Likely.* **Fixed 2026-12-19.** Each move writes a new snapshot
(`QueueScreen.kt:145-148`), and the list is keyed on the snapshot ID (`:138`), so it is rebuilt mid-drag.

### Updates and downloads

**P2-4. Automatic updates never start on a fresh install.** *Read.* **Fixed 2026-12-19.** Periodic work is scheduled only after a reboot (`BootReceiver.kt:52`)
or when an update setting is changed (`SettingsViewModel.kt:243`). After a reboot it is re-created without a network
constraint, so "Update on Wi-Fi only" stops being honoured.

**P2-5. New installs download over mobile data while Settings shows Wi-Fi only.** *Read.* **Fixed 2026-12-19.** The unset default is `true` in
`SettingsViewModel.kt:105` but `false` in `DownloadRepositoryImpl.kt:128`, `:315` and `PlaybackService.kt:424`.

**P2-10. Virtual-folder feeds are handled as ordinary downloads.** *Read.* **Fixed 2026-12-20.** `reconcileStalledDownloads` tests `content://` paths with
`File.exists()`, which is false, and resets every episode (`DownloadRepositoryImpl.kt:239-254`). It runs when a lower keep limit is
saved. The Wi-Fi-only check also blocks local files on mobile data (`PlaybackService.kt:417-430`).
Every function that downloads, deletes or reconciles now leaves folder feeds alone, including "Delete after played" and unsubscribing, which
could also delete the user's files. A folder scan repairs episodes the old code had reset. The Wi-Fi check for local files was fixed on 2026-12-19.

**P2-11. Confirming a mobile download does nothing.** *Read.* **Fixed 2026-12-19.** For a single episode, `FeedDetailViewModel.kt:137-138` calls
`enqueueDownload(id)`, which always passes `mobileAllowed = false` (`DownloadRepositoryImpl.kt:294`), so it is skipped again.

**P2-12. Completed downloads can be thrown away.** *Read.* **Fixed 2026-12-20.** If the receiver missed a completion, `reconcileStalledDownloads` treats success as
stalled and removes the download, including its file (`DownloadRepositoryImpl.kt:204-205`, `:228-231`).
Switching a feed to MANUAL and unsubscribing removed finished files in the same way. `FinishedDownloads` now records them at app start and
before anything that cancels, cleans up or deletes.

**P2-13. The same episode can be queued twice.** *Read.* **Fixed 2026-12-20.** State changes to DOWNLOADING only after the redirect lookup
(`DownloadRepositoryImpl.kt:303`, `:365`, `:389`), and manual downloads do not take the feed lock.
One conditional UPDATE now claims the episode before the lookup, and the address given to DownloadManager carries the episode ID, so a
download that the system already has is linked again.

**P2-14. The refresh after subscribing fails on Android 8 to 11.** *Likely.* **Confirmed and fixed 2026-12-20.** It is expedited (`AddFeedViewModel.kt:149`,
`PodcastSearchViewModel.kt:146`), which needs `getForegroundInfo()` below Android 12. `FeedUpdateWorker` does not implement it.
On an Android 11 emulator the worker failed with "Not implemented" and downloaded nothing. With the notification added, the refresh succeeds
and the newest episode downloads. Android 8 to 10 were not tested.

**P2-15. Failed refreshes are not retried.** *Read.* **Retries fixed 2026-12-20.** A failed fetch is logged and the worker still reports success
(`service/FeedUpdateWorker.kt:112-129`). Steps 5 (max age), 8 and 9 of spec §9 are not implemented.
A feed that fails for a passing reason is now tried again after 10, 20 and 40 minutes, on its own. A dead feed is left to the scheduled
updates (spec §9). Step 5 was done with P1-2. Step 8 now has a switch per feed (P2-17), and step 9 was done
with P2-25.

**P2-16. Previewing a feed subscribes to it.** *Read.* **Confirmed and fixed 2026-12-20.** `AddFeedViewModel.kt:96-102` calls `subscribeToFeed`, which saves the feed
(`FeedRepositoryImpl.kt:107`). Leaving the preview keeps the subscription.
`previewFeed` now stores nothing, and "Subscribe" stores the feed and its episodes in one transaction. Feeds left behind by earlier previews
look like any other subscription, so they have to be removed by hand.

### My Episodes and SmartPlay

**P2-17. My Episodes does not follow spec §7.5 (rule 2).** *Read.* **Fixed 2026-12-20.**
- No screen can add, remove, reorder or clear episodes; those use cases have no callers.
- Order comes from `addedToMyEpisodes`, not from the cross-reference table the spec names. `reorderMyEpisodes` contains an empty loop
  (`EpisodeRepositoryImpl.kt:99-103`).
- Episodes stay listed after their download is deleted, so the list only grows.
- The launch backfill (`WittrPlayerApp.kt:50`) would re-add removed episodes once removal exists.

Episodes can be added from their menu, removed by swiping or from the menu, dragged into another order, and cleared after a question.
The order comes from the cross-reference table. New automatic downloads join at the end, unless the feed's setting is off. Finished episodes
leave the list, and so do automatically added ones whose download is deleted. The launch backfill is gone. Migration 8→9 removed the episodes
that should have left earlier.

**P2-18. Five playlists are marked as My Episodes.** *Read.* **Fixed 2026-12-20.** All seeded playlists have `isDefault = true`
(`PlaylistRepositoryImpl.kt:92-141`), so four ordinary ones cannot be deleted. `getMyEpisodesPlaylist` picks one with no ordering.
Migration 7→8 keeps the flag on the real My Episodes only. The other four can be edited and deleted, and My Episodes cannot be deleted.

**P2-19. Some playlist options do not work.** *Read.* **Fixed 2026-12-20.**
- Category rules never match (`PlaylistRepositoryImpl.kt:260`).
- Feed or Category blocks with no ID use all feeds (`:177-179`), and the editor asks users to type a numeric ID.
- "Max items" is ignored in Standard mode; feed-title sorting sorts by ID (`:316-317`).
- The episode list does not update after saving (`SmartPlaylistDetailViewModel.kt:75-106`).
- `autoPlay` and `continueOnComplete` are never used.

All of these work now. The rules are in `PlaylistEvaluator`, with unit tests. The editor lets the user pick feeds and categories by name and
offers only operators that fit the field. Four options had no meaning and are no longer shown: the manual sort order, the sort order in
Standard mode, the play state "skipped", and the rules, size, sort order and auto-play of My Episodes. The "Play" button of a playlist only
filled the queue; it now starts playback.

**P2-20. Download date, last played and play count are never recorded for RSS episodes.** *Read.* **Fixed 2026-12-20.** No query sets them, so "Downloaded" sorting and
"Recently played" do not work as intended.
The download date was fixed with the download work. Last played and play count are recorded when an episode reaches 90% or its end, and playlists
have rules and sort orders for both.

### Platform, data and tooling

**P2-21. Blocking reads on the main thread (spec §13).** *Read.* **Fixed 2026-12-20.** `PlaybackService.kt:212-217` makes two `runBlocking` DataStore reads in
`onCreate`. `widget/FeedListWidgetFactory.kt:35`, `:100` reads the database in `onCreate`. `BackupRestoreScreen.kt` reads
and writes picked files on the main thread. Folder scanning, file deletion and DownloadManager calls started from ViewModels run there too.
All of these now run in the background. Debug builds have StrictMode on. Before the fix it reported disk reads and writes whenever a download
started. Afterwards it reported nothing on the main screens, nor while downloading, playing and deleting an episode or exporting feeds.
Adding a folder feed was changed in the same way, but not tried with StrictMode.

**P2-22. Long lists are loaded whole.** *Read.* SmartPlay evaluation loads every episode on each change
(`PlaylistRepositoryImpl.kt:69`). Paging 3, mandatory in spec §13, is not a dependency.
**Fixed 2026-12-23** for the lists of a podcast and of a smart playlist. They hold a short summary of every episode and load the full rows 50 at a
time. Measured with 2,700 episodes and 5 KB of show notes each, debug builds, before and after:

| | Android 8, before | after | Android 17, before | after |
|---|---|---|---|---|
| Open the podcast, median of 5 | 403 ms | 293 ms | 476 ms | 353 ms |
| Java heap with the podcast open | 18 MB | 10 MB | 29 MB | 15 MB |
| Processor time in 12 s of playing with it open | 1640 ms | 440 ms | 1680 ms | 500 ms |

Scrolling was equally smooth before and after. My Episodes and the queue are still loaded whole: the user makes and rearranges those lists.

**P2-23. Full backup is not available to users.** *Read.* **Fixed 2026-12-20**, with four automatic backups (see spec §7.9). Only OPML and settings can be exported. `RevivalBackupManager` has no callers, and
its restore must be fixed before it is connected (`data/backup/RevivalBackupManager.kt:104-178`):
- episode states are skipped on a clean restore, because no episodes exist yet;
- category links use old IDs, and failures are swallowed;
- the queue is never restored, and playlist feed IDs are not updated;
- restoring twice creates duplicates, and nothing is in a transaction.

`RevivalBackupManager` is gone. Settings > Backup & Restore now makes and restores full backups, with undo for seven days, and can make them
automatically. Android's own backup is on as well, for the database and the settings. Tested on a copy of the owner's library, with play states,
My Episodes and a playlist added: 4 podcasts and 2,682 episodes were exported, wiped and restored through the app. Every table was identical,
except for the numbers and progress of unfinished downloads, which are reset on purpose. Android's backup gave the same result on Android 11 and 17.
On Android 17 that test also found a crash of `DownloadCompleteReceiver` during the restore, after which Android gave up on it. It is fixed.

**P2-24. Lint and instrumented tests cannot run.** *Confirmed by running lint.* `app/build.gradle.kts:138` adds `ui-test-junit4` without the Compose BOM on
`androidTestImplementation`, so it has no version. `lintDebug` fails on it, and `connectedAndroidTest` needs the same dependency.
**Both run since the tooling upgrade.** Lint still fails, with 40 errors on 2026-12-20. Most are missing opt-in annotations. One may be a
crash: `MediaMetadataRetriever.use` in `FeedRepositoryImpl` needs Android 10, so adding a folder feed on Android 8 or 9 may fail.
**Both fixed 2026-12-20.** On Android 8 the error was caught, so nothing crashed, but the files lost their title, artist and length. The missing
annotations are there too. The last 9 errors were fixed on 2026-12-23, and `./gradlew lint` passes. Three of them were real: the rows of the
episode list widget used a plain `View`, which Android does not allow in a widget.

**P2-25. All 20 notification switches do nothing.** *Read.* **Fixed 2026-12-20.** They are saved but never read, and the app posts no download or new-episode
notifications. "Pause on notification", "Turn Wi-Fi on during update" and scrobbling are also unused.
Four switches work now: new episodes, download complete, download failed, and feed update failed. The other 16 are gone: playback controls,
episode finished, queue empty, sleep timer, rewind reminder, added automatically, cleanup, update check, new subscription, general errors, Wi-Fi
required, storage low, scrobble error, gpodder sync, charge download and playlist rebuild. Also gone are "Pause on incoming notification", "Turn
Wi-Fi on during update", both scrobbling settings, and the priority, authentication and Google proxy of a feed.

**P2-26. Episode merges can overwrite concurrent changes.** *Read.* **Closed 2026-12-20, covered by P1-4.** `upsertEpisode` reads, merges and writes a whole row without a
transaction (`EpisodeRepositoryImpl.kt:229-261`), so a position save or download completion in between can be lost.
That merge is gone. A refresh now updates only the columns in `EpisodeRssUpdate`, which has no play, download or other user state, so there is
nothing to overwrite. `upsertEpisode` still writes a whole row, but only a folder scan calls it, and only for files that are not stored yet.
`FeedRefreshTest` covers this (`refresh_keepsPlayAndDownloadStateOfKnownEpisodes`).

**P2-27. Widget buttons may fail in the background.** *Likely.* **Confirmed and fixed 2026-12-20.** `PlayerWidgetProvider.kt:61-69` calls `startService`, which Android
restricts when the app is in the background.
With the process gone, Android 17 refused the start with `BackgroundServiceStartNotAllowedException`.

### The 8 architecture rules

| Rule | Status |
|---|---|
| 1. Frozen queue | **Broken in effect** by P2-2. No queue fields on `EpisodeEntity`; mutations go through the DAO |
| 2. My Episodes is special | Was violated by P2-17 and P2-18. Met since 2026-12-20 |
| 3. Two SmartPlay modes | Met, with sequential blocks as the default. The defects in P2-19 are fixed |
| 4. `isProtected` veto | Met in all cleanup queries. See P3-5 for one unused path |
| 5. Multi-key identity | **Partial**: the file-hash key and title normalisation are missing. Title plus duration can merge distinct same-named episodes |
| 6. LoudnessEnhancer only | Met. See P1-10 |
| 7. Category delete keeps feeds | Behaviour met. The FK contradicts the rule's wording |
| 8. Cleanup before download | Order met. Step 5 is missing |

## 7. P3: stubs, dead code and polish

**P3-1. Stubs and placeholders** **Fixed 2026-12-20.** Sync is out of v1 and its stubs are gone. Share and the feed title in the widget work.
The Download Queue was an empty screen that nothing opened, so it went too. Since 2026-12-23 there is a real one, Downloads, with progress and cancel.
- `data/repository/SyncRepositoryImpl.kt:19-43`: all of sync. `service/SyncWorker.kt` is never scheduled.
- `service/DownloadWorker.kt`: comment-only tombstone.
- `ui/navigation/WittrPlayerNavGraph.kt:103-104`, `:142`: Download Queue placeholder; nothing navigates to it.
- `FeedDetailViewModel.kt:246-248`, `EpisodeListItem.kt:403`: the Share menu item is visible but does nothing.
- **Fixed 2026-12-20.** `PlaybackService.kt:385`, `:853`: TODOs for error messages. Playback failures were silent.
- `PlaybackService.kt:724`: the widget feed title is always empty.
- `FeedUpdateWorker.kt:116-118`, `:131-132`: unimplemented steps.

**P3-2. Dead code** **Fixed 2026-12-20.** Everything below is gone, with the repository and DAO functions that only these used. Migration 11→12 drops
the tables. `trimOldDownloads` was already removed with P1-5. Searching episodes is still missing. Unused columns of `feeds`, `episodes`,
`categories` and `smart_playlists` remain, because dropping them means rebuilding the tables.
- 18 use cases with no callers: AutoDownloadNewEpisodes, BatchDeleteDownloads, CancelDownload, DeleteDownload, AddToMyEpisodes,
  BatchMarkPlayed, BuildQueueSnapshot, ClearMyEpisodes, DeleteEpisodeFile, MarkPlayed, MarkUnplayed, RemoveFromMyEpisodes,
  SavePlayPosition, SearchEpisodes, ToggleProtected, ToggleStar, RefreshFeed, BuildMyEpisodesQueue.
  Some are missing features: there is no way to cancel a download or search episodes.
- `EpisodeDao.trimOldDownloads` (`:192`): hard-deletes rows without removing files. Remove it before someone uses it.
- Tables with no DAO: `download_queue`, `sync_state`, `episode_history`, `change_history`, `scheduled_tasks`.
- Settings keys never used: `PRIMARY_SMARTPLAYLIST_ID`, plus backup-only `DOWNLOAD_STORAGE_PATH`, `EPISODE_SORT_ORDER`, `SCROBBLE_USERNAME`.
- Retrofit and OkHttp logging are dependencies but not used in the code.

**P3-3. Logging.** **Fixed 2026-12-20.** Download logs print full media URLs, which can contain private feed tokens. `FeedParser.kt:88` logs every date parsed.
`DIAG` and `BP.Subscribe` diagnostics are still in place.
All logging goes through `AppLog`, which keeps only the host of an address. Release builds log warnings and errors only. The app cannot
control what Android logs itself, such as an uncaught crash or DownloadManager's own messages.

**P3-4. Permissions and exported components** **Fixed 2026-12-20.** Eight permissions are gone; `CLAUDE.md` has the reason for each one left.
The playback service refuses controllers that Android does not trust, and commands that this app did not send. The widgets are not exported.
- `POST_NOTIFICATIONS` is requested at runtime (`MainActivity.kt:68-82`), and the `mediaPlayback` service type and permission are declared. No gap found.
- `READ_MEDIA_AUDIO`, `BLUETOOTH_CONNECT` and the external storage permissions are declared, never requested, and appear unnecessary.
- `PlaybackService` is exported, so other apps can send it playback actions.

**P3-5. Latent: folder cleanup would delete kept files.** **Fixed 2026-12-20.** `scrubOrphanedPodcastFolders` (`DownloadRepositoryImpl.kt:421-452`) removes files kept
on unsubscribe, protected ones included, and folders of hidden feeds. No screen offers either case today.
Unsubscribing while keeping the downloads now marks the folder, and cleanup skips marked folders and those of hidden feeds. Folders kept
before this fix have no mark.

**P3-6. Smaller issues** **Fixed 2026-12-23.**
- MediaController: the future was not released if the ViewModel is cleared before connecting. Position polling did not start when
  connecting to a session that is already playing (`PlaybackViewModel.kt:140-176`, `:344-349`); that part was fixed 2026-12-20.
- **Fixed 2026-12-19 with P1-11.** `FeedUpdateWorker.kt:77`, `:89` swallow coroutine cancellation.
- Swiping an item from the queue removed it only after the snackbar closed (`QueueScreen.kt:165-175`); leaving the screen first could cancel it.
- `FeedParser.kt:267` also accepted `media:title`, which could replace the episode title. It now counts only when there is no other title.
- **Fixed 2026-12-20.** Headphone and skip-silence settings apply only after the service restarts.
- The widget opened a second Room instance (`WittrPlayerDatabase.kt:141`), which did not see change notifications from the first.
- Several comments still described finished phases as future work.

**P3-7. Tests.** **Mostly done:** 216 unit tests (212 in the foss build, which has no Cast) and 145 device tests on 2026-12-23, all run by CI as well. Screens and Cast have none. Only the two template tests existed. Best first targets: retention windows, episode dedup and migrations.

## 8. LegacyBackupImporter

**Recommendation: remove it.** No screen or ViewModel refers to it (`data/backup/LegacyBackupImporter.kt`, 301 lines), so it is already
disabled in practice. Keeping it means maintaining code that cannot be tested from the app and has known faults:
- one track from an unknown feed stops the import of all remaining tracks (`:164`);
- temporary files are left behind if the import fails (`:219`).

Remove with it: `EpisodeDao.getEpisodeByLocalPath` (no other caller), the message at `RevivalBackupManager.kt:111`, the import notes in
`SmartPlaylistEntity.kt:13-15`, and spec §7.9 "Legacy BeyondPod 4.x Import", which still calls it required.
Keep `RevivalBackupManager`: it is the Revival format and a separate decision (P2-23). Git history keeps the importer if it is needed again.

## 9. Room

| Item | Finding |
|---|---|
| Version | 5, with `exportSchema = true` |
| Exported schemas | 1 to 5, all tracked in `app/schemas/` |
| Migrations | 1→2, 2→3, 3→4, 4→5, all explicit. No destructive fallback |
| Check | I replayed the migration SQL in SQLite from versions 1, 2, 3 and 4. Columns, foreign keys and index names matched v5 each time. This checks structure, not data or Room's own validation |
| v4 and v5 | Identical schema hash: the exported v4 file already contains the virtual-folder columns. The guarded `ALTER TABLE` covers this |
| Spec §13 indices | All present |
| Missing indices (**added 2026-12-20**, version 14) | `episodes.downloadId`, `(feedId, url)`, `isInMyEpisodes`; `feeds.url` |
| Uniqueness (**fixed 2026-12-20**, version 14) | Feeds are unique by `urlKey`, the normalised address, and episodes by `(feedId, guid)`. The migration merges duplicates first. Before: no unique index on `feeds.url` or `(feedId, guid)`. Duplicates are prevented only in code; existing data must be de-duplicated before adding one |
| Tests | No migration tests, although `room-testing` is a dependency |

## 10. Versions

`compileSdk` 36, `targetSdk` 36, `minSdk` 26, Java 11, minification off. Gradle 9.4.1.

| Dependency | Version | Dependency | Version |
|---|---|---|---|
| AGP | 9.2.1 | Media3 (incl. Cast) | 1.5.0 |
| Kotlin | 2.2.10 | Cast framework | 21.5.0 |
| KSP | 2.3.2 | MediaRouter | 1.7.0 |
| core-ktx | 1.16.0 | OkHttp | 4.12.0 |
| appcompat | 1.7.0 | Retrofit | 2.11.0 |
| Compose BOM | 2024.09.00 | Coil | 3.4.0 |
| activity-compose | 1.10.1 | WorkManager | 2.10.0 |
| Lifecycle | 2.9.0 | Coroutines | 1.9.0 |
| Navigation | 2.9.0 | Gson | 2.11.0 |
| Hilt | 2.59.2 | Reorderable | 2.4.0 |
| androidx.hilt | 1.2.0 | documentfile | 1.0.1 |
| Room | 2.7.0 | JUnit | 4.13.2 |
| DataStore | 1.1.2 | MockK | 1.13.12 |

The Compose BOM is noticeably older than the rest of the toolchain. I did not check for newer releases.

## 11. Not covered

- No device or emulator testing, so every "Likely" item needs confirming.
- No lint results, because lint cannot run.
- Spec sections read: §0.4, §2 (decisions), §5.1 (identity and category links), §7.3 to §7.7 in part, backup (§7.9), §7.13, §9, §10 (permissions) and §13.
  Features in other sections, such as Android Auto and onboarding, were not compared.
- Screen layouts were read selectively. ViewModels, repositories, DAOs, services and workers were the priority.
