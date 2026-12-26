# WittrPlayer — Claude Code Context

> Read this file fully before writing any code.

## What This Project Is

WittrPlayer: a free, open-source (GPL-3.0-or-later) Android podcast manager. Faithful recreation of BeyondPod 4.x,
the most capable Android podcast app before it was abandoned. Until 2026-12-23 this app was called BeyondPod Revival
(`mobi.beyondpod.revival`). The full specification is in `WITTRPLAYER_SPEC.md` — read only the sections relevant to your
current phase (listed below).

**Repo**: `https://github.com/wittrplayer/wittrplayer` (public, remote `origin`, branch `main`)
**App ID**: `com.wittrplayer.app` (version 0.9.0-beta; the version code is set by the build, see session 29) | **Min SDK**: 26 | **Target SDK**: 36 | **Compile SDK**: 37.1
**Language**: Kotlin | **UI**: Jetpack Compose | **Architecture**: Clean Architecture + MVVM

---

## Current Build Phase

**PHASE: Restart — development moved from Google Antigravity to Claude Code (2026-12-19)**

Phase 8 and the post-build fixes are complete (app version 1.0.35-beta). In the restart phase so far:
read-only code audit, toolchain and library upgrade, `LegacyBackupImporter` removed.
The cleanup and download fixes P1-1, P1-2, P1-3, P1-6 and P2-5, and the refresh, history, scheduling, streaming and
age-limit fixes (P1-4, P1-5, P2-4) are done (2026-12-19). So are the crash and large-feed fixes P1-7 to P1-12, and
the queue and playback control fixes (P2-1, P2-2, P2-3, P2-9, headset buttons, resuming on mobile data), and the
context queue: the list an episode is tapped in becomes the queue. The download, refresh and preview fixes P2-10, P2-12 to
P2-16 and P3-5 followed on 2026-12-20, and P2-26 is closed. So did My Episodes and the playlists (P2-17 to P2-20), the
file size of downloads, and the play order of a feed. Then playback speed and intro/outro skipping (P2-6), Cast (P2-7), the
mini-player and the widget buttons (P2-8, P2-27), visible failure reasons, manual downloads in My Episodes, and older episodes.
The last round of 2026-12-20 covered settings and notifications (P2-25), logging (P3-3), permissions and playback access (P3-4), dead code
(P3-2), sharing and the widget title (P3-1), and work on the main thread (P2-21).
After that: tags of folder feed files on Android 8 and 9, uniqueness in the database, and full backup with restore (P2-23).
Then the automatic backup was replaced by four fixed files in Download, with one from before every update of the database.
On 2026-12-23 (session 12) the app became WittrPlayer, `com.wittrplayer.app`, with versioning restarted at 0.9.0-beta. The same session added
the placeholder icon, the About screen, Kermode & Mayo's Take as a starter podcast, the offer of access to hidden backups, and "Tinkety tonk".
Session 13 (2026-12-23) added episode actions everywhere, the Downloads screen, a better sleep timer, folder rescans, the cleanup of old audio
files, a backup before every update with storage access on Android 8 and 9, the notice for video, and the P3-6 fixes.
Session 14 (2026-12-23) added subscribing from links, the welcome on the first start and the licences screen, changed the licence from MIT to
GPL-3.0-or-later, made lint pass, paged the long episode lists and tried release builds.
Session 15 (2026-12-23) split the app into the builds "play" (with Cast) and "foss" (without Google), added the permission for Google's libraries to the
licence, switched R8 on for release builds, and added the CI workflow and CodeQL for the workflows themselves.
Session 16 (2026-12-23) followed the owner's first hands-on testing: one download state per row, dead servers, Up next in the player instead of the
Queue screen, at most 15 episodes from a feed, Downloads with what is on the phone, matching global and feed settings, and one title bar per screen.
Session 17 (2026-12-23) followed the second round of testing: downloads that cannot hold each other up, the server named in a failure, feeds that
load whatever the server does, podcasts that moved, the import summary, the real reason with Retry, and "Find this podcast".
Session 18 (2026-12-23) improved the texts about blocked servers and removed HTML from descriptions. Session 19 (2026-12-24) gave dead, empty and moved
podcasts one clear status, made the result of an import last, and made links in show notes tappable.
Session 20 (2026-12-24) kept protected episodes in the app when a podcast is removed, added stopping the updates of a podcast, and made an
interrupted welcome come back at the same step.
Session 21 (2026-12-24) read the podcast lists of other apps, and gave categories and podcasts an order of the user's own.
Session 22 (2026-12-24) made importing the same or an overlapping podcast list again safe.
Session 23 (2026-12-24) read audiobooks in subfolders, added "Sort by" to the screen of a podcast, and showed the latest episode of possible matches.
Session 24 (2026-12-24) removed every swipe from the rows, added "Undo" to removing from a list, tested the two download limits together, and added
"The next in the list" to "After an episode, play".
Session 25 (2026-12-24) was step 1 of 4 of the redesign, the frame: two panels in place of the drawer and the Up next sheet, one title bar for all
screens, two sizes of mini player and the teal theme. The Git tag `before-redesign` is the state before it.
Session 26 (2026-12-24) followed testing on the owner's phone: "Add as a folder" for audiobooks, pictures for folders, and the menu of a podcast or folder with
"Select". It changed logic. Session 27 (2026-12-24) replaced Android's DownloadManager with the app's own downloads, because Android 17 downloads one file at a time for the whole phone. It
also made the first retry of a podcast come after two minutes. The Git tag `before-own-downloads` is the state before it.
Session 28 (2026-12-24) was a sweep of the whole code after the own downloads, asked for by the owner: six reviews, then fixes with tests, in feeds,
downloads, playback, the database and backups, the screens and the widgets. What needs the owner's decision is in `SWEEP.md`.
Session 29 (2026-12-25) carried out the owner's decisions on `SWEEP.md`: cleanup and retries of downloads, automatic downloads outside the job for the user,
the player after failed streams, feeds that share one GUID or redirect elsewhere, asking servers whether a feed changed, daily folder scans, merging
categories, Undo and "Discard changes?", a version code that rises, and what the app says about backups and Google. It changed logic.
Session 30 (2026-12-25) rewrote the history of the repository without the owner's address and PC paths, then began steps 2 to 4 of the redesign.
Step 2, panels and lists: episodes as cards, "Add to Up next", names shortened in the middle, and Downloads by podcast with two clean-up actions.
Step 3, player and Episode details: the full player is a sheet that follows the finger, and the notes have links, lists and times that can be tapped.
Step 4, settings and the rest: every screen, the welcome and the widgets in the card look, "Stop playing when I close the app", "Select" inside a folder,
and the pictures of folders in the list widget. The redesign is finished with this.
The Git tags `before-redesign-2`, `-3` and `-4` are the states before each step.
Session 31 (2026-12-25) followed the owner's test of the redesign on their phone, which has large text: back to the panel that a screen was opened
from, no shrinking at Back, the bottom of the panels and every label at large text, the wording of the settings, a colour for the app, links without
http, and the last screens in the card look. It changed logic only where the owner's list said so.
Session 32 (2026-12-26) began the last work before version 1, in four parts with the tags `before-v1-part-1` to `-4`. Part 1, the cards of My
Episodes: the podcast on a line of its own, no notes and no tick, the date beside the length, "Reorder" in place of a handle on every card, and
"Artwork in My Episodes". Part 2, the wording: "podcast" for "feed" in everything the user reads, and plainer names for the settings.
Part 3, small additions: selecting several episodes, a filter for the list of a podcast, "Support this show", closed categories that are remembered, and
unplayed counts in the left panel.
Part 4, Android Auto: the library of the app for cars, in both builds.
Session 33 (2026-12-26) was a mop-up after the owner's test on Android 17: the wording of "Tinkety tonk" and a recording for it, one text about
data, the emulators written down, a test that depended on timing, the Desktop Head Unit, and notifications that stay on the phone.
Session 34 (2026-12-26) followed the owner's test on their phone: the podcast on a card of My Episodes in regular weight, the floating look of
the mini player as a choice, and closing the player with a swipe to the left, with "Undo". The Git tag `before-floating-player` is the state before it.
Next: the owner's second look on their phone, testers with real cars (`docs/TESTING_ANDROID_AUTO.md`), the Cast test on real devices, then the gaps
in `PARITY.md`. Fix bugs only with the owner's approval.

Update this line at the start of each session to reflect where you are:
- Phase 0: Scaffold only (project exists, no feature code)
- Phase 1: Data layer complete
- Phase 2: Repositories + Use Cases complete
- Phase 3: Core Services complete (PlaybackService, DownloadWorker, FeedUpdateWorker)
- Phase 4: Navigation shell + My Episodes UI
- Phase 5: Feed management UI
- Phase 6: SmartPlay + Queue UI
- Phase 7: Import/Export + Settings
- Phase 8: Widgets + Polish ✓ COMPLETE
- Post-build: Real-device QA fixes ✓ COMPLETE
- **Restart: audit, tooling upgrade, cleanup, then bug fixes ← CURRENT**

The fixes of the early beta (v1.0.3 to v1.0.35) are in `docs/FIX_HISTORY.md`. They describe code that has since been replaced, and none of them is a rule
for the code as it is now.

**Toolchain** (source of truth: `gradle/libs.versions.toml` and `gradle/wrapper/gradle-wrapper.properties`):

| Gradle | AGP | Kotlin | KSP | Hilt |
|---|---|---|---|---|
| 9.9.4 | 9.5.3 | 2.5.0 | 2.3.16 | 2.61 |

See `TOOLING_REPORT.md` for the full list of versions, paths and workarounds.

**Room DB version**: 25
- Migration 1→2: compound indices (feedId+pubDate, feedId+playState, feedId+downloadState, queue snapshot position)
- Migration 2→3: standalone indices (downloadState, downloadedAt, isStarred, lastPlayed)
- Migration 3→4: feed_category_cross_ref recreated with categoryId FK + ON DELETE CASCADE
- Migration 4→5: virtual folder feed columns (isVirtualFeed, virtualFeedFolderPath) — PRAGMA-guarded ALTER TABLE
- Migration 5→6: `episodes.isManualDownload` — existing downloads in MANUAL feeds are marked manual, all others automatic
- Migration 6→7: `episodes.replayPending` — a played episode that the user downloaded again and has not replayed yet
- Migration 7→8: only the real My Episodes keeps `isDefault = 1`
- Migration 8→9: `feeds.autoAddToMyEpisodes` and `manual_playlist_episodes.isAutoAdded`; My Episodes keeps only unplayed downloads
- Migration 9→10: `feeds.newerEpisodeNext` — the play order of a feed, null for the global setting. Since session 24 it holds 0, 1 or 2 (`NextEpisode.stored`)
- Migration 10→11: `episodes.downloadError` — why the last download failed
- Migration 11→12: drops five tables that were never used: `download_queue`, `sync_state`, `episode_history`, `change_history`,
  `scheduled_tasks`
- Migration 12→13: `episodes.link` — the web page of an episode, for sharing. The next refresh of a feed fills it in
- Migration 13→14: `feeds.urlKey`, the normalised address, which is unique. Episodes are unique by (feedId, guid). `DuplicateMerger` merges
  existing duplicates first. New indices: `feeds.url`, `episodes.downloadId`, `episodes.isInMyEpisodes` and `(feedId, url)`
- Migration 14→15: `episodes.playbackError` — why an episode could not be played
- Migration 15→16: `feeds.autoDeletePlayed`. `autoAddToMyEpisodes`, `skipIntroSeconds`, `skipOutroSeconds` and `maxTrackAgeDays` become optional, null for
  the global setting. The old defaults become null. `BackupArchive.followGlobalSettings` does the same for backups from before version 16
- Migration 16→17: `feeds.problem`, `failingSince` and `problemCheckedAt` (what is wrong with a podcast itself), `episodes.descriptionLinks`, and the table
  `import_items` (the podcasts of the last import, not in backups)
- Migration 17→18: numbers in `categories.sortOrder` and `feeds.sortOrder`, in the order in which the lists showed them (`ListOrder`). No new columns
- Migration 18→19: `former_addresses`, the addresses that podcasts have moved away from for good
- Migration 19→20: `feeds.folderRoot` and `includesSubfolders`, `episodes.filePath` (filled in from the addresses of the files by `FolderFileNames`), and the table
  `removed_books`. This table and `former_addresses` are in the full backup since then, as optional parts (`BackupArchive.LATER_TABLES`)
- Migration 20→21: `feeds.inFolder`, `pathInFolder`, `lastPlayedAt` and `lastPlayedEpisodeId`, all empty. Backups have them without further work
- Migration 21→22: `episodes.downloadMobileAllowed`, `downloadAttempts` and `downloadRetryAt`. `downloadId` stays, only for `SystemDownloads`
- Migration 22→23: `episodes.downloadRetries`, how often feed updates tried a failed download of the user again
- Migration 23→24: `feeds.etag`, `lastModified` and `lastFullFetchAt`, all empty, so the first update fetches every feed in full
- Migration 24→25: `feeds.episodeFilter`, `fundingUrl` and `fundingText`, all empty. It clears `etag` and `lastModified`, so the next update fetches every
  feed in full once more and finds the links for support

Add every new migration to `WittrPlayerDatabase.ALL_MIGRATIONS`, which the app and the tests share. The exported schemas are in
`app/schemas/com.wittrplayer.app.data.local.WittrPlayerDatabase/`; the folder name must follow the class, or `MigrationTest` cannot find them.

**Downloads** use the app's own connections (`DownloadRunner`), not Android's `DownloadManager`: on Android 17 that downloads one file at a time for the whole
phone, so one hanging server stopped all downloads. `DownloadJobs` has Android run the app while there is something to download. See §7.7.

**Network settings**: "Download on Wi-Fi only" (default on) and "Stream on Wi-Fi only" (default off) are separate.
Both mean unmetered. Read them through `Preferences.downloadOnWifiOnly` and `Preferences.streamOnWifiOnly`, never from
the key. For a feed, `FeedSettings` decides. A feed's `downloadOnlyOnWifi` applies to downloads only. Anything the user starts that a setting blocks must
ask or show a message with a way to Settings (`MobileDataPrompts`), never fail silently.

**Permissions**: the manifest asks only for these. `PlaybackAccessTest` fails when another one appears, so add its reason here too.

| Permission | Why |
|---|---|
| `INTERNET` | Fetch feeds and artwork, and stream episodes |
| `ACCESS_NETWORK_STATE` | Tell metered connections from unmetered ones, for the Wi-Fi settings. WorkManager needs it as well |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keep playing in the background |
| `WAKE_LOCK` | Keep the phone awake while it plays with the screen off, and during feed updates |
| `RECEIVE_BOOT_COMPLETED` | WorkManager restores the scheduled feed updates after a restart |
| `POST_NOTIFICATIONS` | The app's notifications on Android 13 and later. The user is asked |
| `RUN_USER_INITIATED_JOBS` | Android 14 and later: downloads that the user starts go on in the background without a time limit. Not asked |
| `WRITE_EXTERNAL_STORAGE`, up to API 28 | Android 8 and 9 only: keep the automatic backups in Download, where they survive an uninstall. The user is asked |

Media button and notification access needs no permission. Folder feeds use the system's folder picker, downloads go to the app's own folder.

**Hidden in v1**: sync (gpodder.net, Nextcloud), scrobbling, feed authentication, feed priority, the Google proxy, "Pause on incoming
notification", and the notification switches that had nothing behind them. The code is gone. Columns of `FeedEntity` that only they used are
still there. Never show a setting before the code that applies it exists.

**Reference docs**: `FEED_DOWNLOAD_AUDIT.md` (download gap analysis), `FIX_BACKLOG.md` (resolution status) and
`red_team_qa.md` (Gemini red team findings) predate the restart. The current audit is `AUDIT.md`.

**Archive**: the earlier Antigravity prompts, UAT scripts and fix attempts are kept outside the repo, on the owner's PC.

---

**Backup**: `data/backup` holds full backup and restore, see spec §7.9. The file name, extension and name of the app in it come from
`BackupFile`: `WittrPlayer` and `.wpbak`. Never write the app's name anywhere else in new code. Restore goes by the content of a file, so the
`.bpbak` backups of BeyondPod Revival builds restore too (`BackupTest`). The checks for `BeyondPodVersion` and `beyondpod.db.autobak` in
`BackupArchive` are about the original BeyondPod: keep them.

Automatic backup is on by default and keeps four files (`BackupSlot`): daily, weekly, monthly and before an update.
- Replace a backup only through `SafeBackupFiles`, which always leaves a complete one. `SafeBackupFilesTest` lets every step fail, so extend it
  with any change there.
- `BackupStorage` picks the place: the folder of the user, else `Download/<App>/Backups`, else (Android 8 and 9 without storage access) the app's
  own folder. `DownloadAccessOffer` asks for that access once; Backup & Restore has a "Use Download" button for later.
  `BackupManager.moveToDownload` then moves the files, but never over those of an earlier installation.
- The backup before an update does not depend on the automatic backup switch. When it fails, `UPDATE_BACKUP_PROBLEM` keeps the reason and
  `UpdateBackupNotice` shows it at the next start.
- Open the database only through `WittrPlayerDatabase.build`. It makes `UpdateBackup` run before the first migration. Raise `WittrPlayerDatabase.VERSION`
  for a new schema, and never skip a migration: backups from before an update are restored with them.
- An empty library never replaces a backup with podcasts. Backups that this installation did not make stay for one more period.
- After a reinstall Android hides the files of the earlier installation in Download. `HiddenBackups.checkOnFirstStart` looks once, at app start
  and before backups are scheduled: when `BackupStorage.hasHiddenBackups` finds the folder there but none of its files visible, it sets
  `BACKUP_ACCESS_OFFER`, and `BackupAccessOffer` asks to open the folder with the folder picker. `BackupScheduler` schedules nothing while the
  offer waits, or the first backups would land next to the hidden ones as "(1)" copies (seen on the emulator). The answer goes through
  `HiddenBackups.answer`: a picked folder becomes the user's folder (`BackupManager.useFolder`), then backups are scheduled. Android 11 and later
  only. Tried on the emulator (API 37) after a reinstall: the folder picker opens at the folder, and afterwards no copies are written.

Android's own backup (Auto Backup) includes only the database and the settings.
`backup_rules.xml` and `data_extraction_rules.xml` say so for different Android versions, so change both. It stops working when the two are
larger than 25 MB together.

---

## Known P1 Bugs

None open. All P1 findings of the audit are fixed, and so are the P2 findings listed below.

**What the user sees** (spec §0.1). Feed: every episode the podcast has. Downloads: what is on the phone and what is coming next. My Episodes: what the user
is going to listen to, in order. Up next: what the player plays after the current episode, in the right panel.

Added on 2026-12-26 (session 34, the floating mini player and closing the player), with the behaviour to keep. Spec §7.6 has the whole of it:

- **Two looks of the mini player** (`FLOATING_MINI_PLAYER`, read with `isMiniPlayerFloating`, off by default, in backups). Off is the bar, in the
  bottom bar of `AppShell`, with room of its own. On is a card that `AppShell` draws over the screens, with `FLOATING_GAP` around it, above the
  buttons of Android. `MiniPlayerBar` draws both, solid and in the same colours: never make the card see-through.
- **A screen goes on behind the floating card**, so whatever scrolls on a screen ends with `clearOfPlayer()`: on the `contentPadding` of a
  list, or after `verticalScroll` of a column. A button at the bottom of a screen gets it too, and a screen that does not scroll ends above
  the card with it. It reads `LocalPlayerSpace`, which is zero for the bar and without a player. A new screen needs it;
  `FloatingPlayerTest` walks through the screens and fails on anything that can be tapped and stays behind the card. Panels and dialogs need nothing.
- **Messages stand above the player** in both looks: `AppShell` pads them by the height that the mini player reports, which for the card
  includes its gaps. The card about a finished import stands above the floating card, and the screen then ends above both.
- **Closing the player** is `PlaybackViewModel.closePlayer`, for the swipe to the left on the mini player (`closesPlayerBySwipe`), its "Close
  player" action for a screen reader and "Stop playback" in the full player. It sends `ACTION_STOP_PLAYBACK`, which was there before, and shows
  "Player closed" with Undo. Undo sends `PlaybackService.reopenIntent`: the episode plays again when it played, with the checks of any play
  button, and is loaded paused when it was paused, without asking about mobile data and without fetching a stream (`isReopening`). The offer
  goes as soon as anything is loaded again. Whoever else stops the player (closing the app, removing a podcast, a restore) shows no Undo.
- **What a drag on the mini player is for** is decided once, in `playerGesture`: left closes, right is left to the panels, up and down to
  `dragsPlayer`. It uses the rule of `panelSwipes`, so change the two together. `closesPlayer` decides at the end of a swipe. `PlayerSwipeTest`
  has the rules and `ClosePlayerTest` every drag in the real app; extend them with any change. `closesPlayerBySwipe` must stay after
  `dragsPlayer` in the chain, or a slanting drag opens the full player and closes it at once.
- **While casting**, closing is what "Stop playback" was there: the episode stops on the device, which stays connected.
- **The podcast on a card of My Episodes** is of regular weight (`PODCAST_STYLE`), in capitals and in the colour of the app.
- **The title on a card of My Episodes** is of regular weight too (`titleStyle`), the owner's correction on the same day. Every other list
  keeps its semi-bold title. `MiddleText` hands out its layout (`getTextLayoutResult`), so that a device test can read the weight.

Added on 2026-12-26 (session 33, the mop-up), with the behaviour to keep:

- **The recorded "Tinkety tonk"**: `RecordedSignOff` plays the sound file `tinkety_tonk` in `app/src/main/res/raw/` (wav, mp3, ogg or m4a) when the
  app was built with one, and otherwise, or when it cannot be played, lets `SpokenSignOff` say it. The file is found by name at run time
  (`getIdentifier`), so the build has no reference to it: never switch resource shrinking on without keeping it (`tools:keep`). Both play as
  media and ask for no audio focus. `SignOffPolicy` still decides when. The repository has no such file; the owner adds it.
- **The words of "Tinkety tonk"** are in `TinketyTonk` (title, the line below a choice, `note`). The stored names are the old ones.
- **What the app says about data** is `BuildNotes.DATA`, word for word the text in the README (`BuildNotesTest` compares them). It says what
  is so today, and promises "always" only for the F-Droid build. Nowhere else may it be stated as an absolute, in a document or in the app.
- **Every notification of the app starts with `phoneNotification`**, which marks it for this phone only: a car may only show what is meant
  for the driver. `PhoneNotificationsTest` fails on a notification built in another way. The player's notification is Media3's.
- **A test that reads what "Stop playback" stored** waits for `PlaybackStateHolder.savingPosition` first. The service says "stopped" at once
  and stores the position behind that; `StopWhenClosedDeviceTest` read the database in between, and failed on a busy machine.
- **The emulators** of the device tests are described in `docs/TEST_EMULATORS.md`, without paths. Keep it true when one changes.

Added on 2026-12-26 (session 32, part 4: Android Auto), with the behaviour to keep. Spec §7.12 has the whole of it:

- **`PlaybackService` is a `MediaLibraryService`.** Its session callback is `CarSession`. `CarAccess.isCar` says who is a car: a package of
  `CAR_PACKAGES` that Android trusts. Only a car gets the library, `COMMAND_SET_MEDIA_ITEM` and the two skip commands. Everything else gets what
  `PlaybackAccess` gave before, so `PlaybackAccessTest` holds unchanged, and `CarAccessTest` has the rules for cars. Never trust a package name alone.
- **Nothing a car sends reaches the player.** `SessionPlayer.handleSetMediaItems` gives it to `PlaybackService.playFromCar`, which asks
  `CarLibrary` what the entry or the spoken words mean and then calls `loadAndPlay`, as a tap in the app does. The "play" that Media3 sends
  after it is dropped (`isLoadingForCar`), or it would load the last episode instead.
- **`CarLibrary`** builds the tabs and lists from the same sources and in the same order as the screens (`podcastGroups`, `DownloadGroups`,
  `FeedSort`, `EpisodeFilter`, `FeedEpisodeList`, `BookFolder`), and works out what an entry plays when it is tapped (`play`), with the queue
  that the phone would build (`FeedPlayOrder`). Four tabs at most; 100 entries of a list at most. A new list in the app that should be in the
  car is added there, with a case in `CarTest`.
- **Voice** (`CarLibrary.find`, `CarSearch`): only the library, a podcast before an episode, and a clear sentence when nothing matches. `CarSearchTest`
  has what is found and what is not; add each new case there.
- **While a car is connected nothing asks on the phone.** `reportBlocked` goes to `moveOnInCar`: the car is told why, and the next unfinished
  episode that can play without asking plays. `tellCar` sends a message to the car and to the app. Without a car, `reportBlocked` asks as before.
- **The skip buttons** (`CarAccess.buttons`) are custom commands, set for a car when it connects and for the notification of the player only
  while a car is connected (`carsChanged`): a car reads its buttons from that notification.
- **"Play ..." without a car**: the activity answers `MEDIA_PLAY_FROM_SEARCH` (lint demands the filter of a media app for cars) and hands the words
  to the service (`playFromSearchIntent`), which searches as for a car and says in the app when nothing matches.
- **No code of Google** came with this: the meta-data in the manifest is only a name. The foss build has it too.
- **`CarTest`** connects as a car through `CarAccess.testCarPackages` and makes the emulator's Wi-Fi metered for the blocked stream, through the
  shell of the test. It replaces the queue on the device.

Added on 2026-12-26 (session 32, part 3: small additions), with the behaviour to keep:

- **Selecting several episodes** (§7.2): `EpisodeSelection` belongs to the `EpisodeActions` of a screen (`rememberEpisodeActions(canSelect = true)`), and
  `EpisodeCard` reads it: a long press or "Select" in the menu starts it, a tap then ticks, and the card has no buttons. The screen shows
  `EpisodeSelectionBar` in place of its title bar. A new list of episodes needs both. Not in Up next, and not while My Episodes has handles.
- **Bulk actions** go through `EpisodeActionsViewModel.runBulk`, which does for each episode what the menu does for one: `BulkAction.appliesTo` leaves out
  the ones an action does nothing for, deleting asks first with the number (`BulkDelete`), a protected episode is never among them and the
  repository refuses it once more, and what leaves a list gets one "Undo". Never delete a file from a selection in another way. `SelectEpisodesTest` does
  each in the real app.
- **The filter of a podcast** (`EpisodeFilter`, `feeds.episodeFilter`, null for "Show all", in backups): applied in `FeedDetailViewModel` before the list is
  split, so the list on screen is the list that plays. The screen always says that a filter is on (`FilterNotice`), with "Show all". A refresh never writes
  the column, and `DuplicateMerger` keeps it as one of the user's own settings. Never rename a value: it is stored by name.
- **"Support this show"**: `Funding.of` decides what may be shown, only http and https, and `FeedEntity.funding` is the only way to it. The columns are in
  `FeedRssUpdate`, so they follow the feed, also when the link goes. `FundingTest` has the addresses that must never become a button; add each new
  case there.
- **Closed categories** are remembered in `CLOSED_CATEGORIES` while `REMEMBER_CLOSED_CATEGORIES` is on (the default), "-1" for Uncategorized, and only
  until the app is closed while it is off (`FeedListViewModel`). The set is about this phone: in `THIS_DEVICE_ONLY`, never in a backup. Switching the
  setting off forgets it.
- **Unplayed counts** (`SHOW_UNPLAYED_COUNTS`, off by default): `EpisodeDao.getUnplayedOnPhoneCounts`, per entry of the list (`unplayedPerEntry`), shown by
  `unplayedLabel`. The query runs only while the setting is on.
- **A move from the menu at the top of My Episodes** keeps the list at the top (`staysAtTop`): the list otherwise keeps its place by its first card, which
  put the moved card above the screen.

Added on 2026-12-26 (session 32, part 2: the wording), with the behaviour to keep:

- **The user reads "podcast", never "feed"**, and "podcast address" where the web address is meant, never "URL" or "RSS". Folders stay "folder". This
  holds for screens, menus, dialogs, messages, notifications, widgets and the welcome. Names in the code, keys and stored values keep the old words.
  `SettingTextsTest` checks the texts of the settings, the notifications and the statuses, and that what is stored did not change.
- **The names of the settings** are in `SharedSetting` and on the settings screen: "What to download" (The newest episodes, From the oldest in order,
  Don't download I stream, Only what I ask for), "How many new episodes to download", "Downloads to keep per podcast", "After an episode, play" (The
  next newer one, The next older one, The next in the list), "Skip the start of every episode", "Skip the end of every episode", "Play the next
  episode automatically", "Check for new episodes automatically" with "How often", and "Same as in Settings (…)" for a podcast that follows them.
  Notes from earlier sessions in this file name some of them by their old labels.
- **The bottom of the left panel** says "Add podcast" and "Manage podcasts" (`ADD_PODCAST`, `MANAGE_PODCASTS`).

Added on 2026-12-26 (session 32, part 1: the cards of My Episodes), with the behaviour to keep:

- **The card of My Episodes** is `EpisodeCard` with `CardStyle.MY_EPISODES` (§12): the podcast in capitals on its own line, no notes, the date after the
  length. Other lists keep `CardStyle.LIST`. Its download state is `DownloadIndicator(onlyExceptions = true)`: nothing for an episode that is on the
  phone, and words for the rest (`exceptionText`), a download with its percentage. Still at most one per card (`DownloadIndicatorTest`).
- **How far a download is** comes from `EpisodeActions.percent`, which reads a state. Read it only where it is shown, or every card follows every
  step of a download.
- **No handle on a card of My Episodes.** The menu of a card has "Move to top", "Move up" and "Move down"; "Reorder" in the menu of the screen
  shows a handle on every card, in place of "Add to Up next" and the menu, until "Done" or Back. Up next keeps its handles. `MyEpisodesCardsTest`
  drags a real card in the real app.
- **"Artwork in My Episodes"** (`MY_EPISODES_ARTWORK`, `ListArtwork`, Podcast by default, in backups) decides which picture My Episodes and Up next
  show first. `CardPlayer.listArtwork` and `QueueItem.picture` apply it; the other picture is used where the chosen one is missing.

Added on 2026-12-25 (session 31, after the owner's test on a phone with large text), with the behaviour to keep:

- **Back from a screen that a panel opened** leads to that panel, open (`PanelReturn`, which `AppShell` asks at every change of screen). A second Back
  closes the panel. Open a screen from a panel with `openFromPanel`, and do not close the panel yourself: `PanelReturn` has to see it open.
- **No animation of the navigation library for Back.** `WittrPlayerNavGraph` gives the fades for `predictivePopEnterTransition` and
  `predictivePopExitTransition` too. Without them the library makes the screen smaller at every Back (`BackGestureTest`). Android's own animation for
  leaving the app stays.
- **No word breaks in the middle**, at any text size up to 200% on a phone of 320dp. `LargeTextTest` walks through the screens and fails on one that
  does (`brokenWords`); add each new screen there, and look at 200% yourself, because it cannot see `MiddleText`, dialogs or the welcome. The means:
  `softWrap = false` for the label of a button that stands beside something, `TextBesideButton` for a button beside a text, a value below its name
  instead of beside it, `breakable()` for technical names, and `FlowRow` for buttons side by side.
- **The bottom of a panel** is `FooterGrid` or `FooterButton`: `footerColumns` decides the columns from what the labels need at the text size of the
  phone. A label there stays on one line. Only the row of the left panel lets a label go on between two words (`wraps`), and stands its buttons
  below each other when a whole word no longer fits: on a phone of 320dp it would otherwise be three rows at normal text size.
- **CI's emulator is 320dp wide.** A screen test that passes on a wider emulator can fail there, so run the screen tests at that size before a push.
- **Text in a bar** (`BarText`: the title of `AppBar`, the texts of the mini player) grows only up to 130%, because it stands between buttons. Everything
  else follows the phone.
- **A switch on the settings screen has an explanation below its title**, never "On" or "Off" (`SwitchPref` takes none without one). The two settings
  about My Episodes are under "What goes into My Episodes"; their keys and stored values are the old ones (`SettingTextsTest`).
- **The colour of the app** (`AppColour`, `COLOUR`, in backups): `Brand` is the only place that says what the colours of a choice are. It makes them
  from the colours drawn in `Theme.kt` and `Color.kt`, each as light as it was, so the contrast is that of the default. Never write a colour of the
  brand anywhere else, and take colours from `MaterialTheme.colorScheme` or `LocalFrameColors`. `ThemeContrastTest` checks every choice and every
  accent colour a phone can have; add each new pair of colours there. "My phone's colours" takes only the hue and strength of the phone's accent colour.
- **Widgets and notifications** get their colours from `ShownColours`, which `MainActivity` keeps in step with the choice. Use `ShownColours.current`
  on the main thread and `read` elsewhere. The background of a widget is the picture `widget_background`, coloured with `setColorFilter`.
- **Addresses without http or https** are links when `LinkedText.isWebAddress` says so. `LinkedTextTest` has what is one and what is not; add each new
  case there, and never loosen it without one: a file name or the end of a sentence must not become a link.
- **A tapped time survives the question about mobile data**: `BlockedStream.startAtMs`, which `streamAnywayIntent` passes on.
- **The title bar of the player** gives up the room for the status bar as far as the player is down (`PlayerSheet` consumes that part of the insets).

Added on 2026-12-25 (session 30, step 4 of the redesign: settings and the rest), with the behaviour to keep:

- **The look of a screen**: content stands on cards on the background. Use `SectionCard`, or a `Surface` with `CARD_SHAPE` and `CARD_GAP`, for anything new. The
  corners of menus, fields and dialogs come from the shapes in `Theme.kt`. Whatever stands on no `Surface` must set `LocalContentColor` itself: the full player once
  had black text in the dark theme. Look at every new screen in both themes.
- **"Stop playing when I close the app"** (`STOP_WHEN_CLOSED`, off by default): `PlaybackService.onTaskRemoved` stops like "Stop playback" when
  `StopWhenClosed.stops` says so, never while casting. The service keeps the setting in a field, because Android does not wait there. Up next is not touched.
  `StopWhenClosedDeviceTest` closes the real app.
- **"Select" in a folder** (`rememberFolderSelection`): for the books of the level on screen, in `FolderScreen` and on the screen of a folder entry. Removing goes
  through `FeedFixViewModel.askToRemove(list)`, one question, like everywhere. `FolderSelectTest` and `RemoveSeveralTest` cover it.
- **The picture in a widget** is the episode's, or else the one of its podcast or folder (`WidgetPicture`). A cover of a folder is a file of the app, which
  `WidgetArtwork` reads. Nothing of a folder can be cast, so Cast has no picture to show for one.
- **The widgets** have the colour of the mini player, solid. Do not make their background or their text see-through again.
- **The welcome** draws the title bar itself and sets the status bar icons (`SystemBarIcons`), because `AppShell` is not there yet.

Added on 2026-12-25 (session 30, step 3 of the redesign: player and Episode details), with the behaviour to keep:

- **The full player is no screen of the navigation.** `PlayerSheet` draws it over the screen, and `PlayerSheetState` says how far it is up. `AppShell` opens it
  (`Screen.FullPlayer` is only a request for that, there is no route). Never navigate to the player: the fade between two screens once showed a see-through
  copy of it over the list.
- **Its gestures**: `dragsPlayer` on the mini player and `PlayerSheet` itself move it, up and down only. A scrolling player scrolls first (nested scroll). Sideways
  swipes stay with the panels, and the slider keeps its own. `PlayerSheetTest` covers each; extend it with any change.
- **Closing** goes through `PlayerSheetState.close`: Back, the arrow, "Stop playback", and when nothing is loaded any more. The panels' Back comes first.
- **Position on the player screen** is read only in `Progress` (SWEEP.md). Do not collect `currentPosition` at the top of `PlayerScreen` again.
- **The skip buttons** show `skipBackSeconds` and `skipForwardSeconds`, the user's amounts.
- **Timecodes** (`Timecodes.find`): only inside the episode's length, never a time of day or a part of another number. `TimecodesTest` has the forms; add each new
  one there. A tap goes through `PlaybackService.playFromIntent`, which starts there whatever was played before, also inside the intro. The episode that makes room
  keeps its position, as with every start (`PlayFromTimecodeTest`).
- **Lists in notes** get a mark for each item in `HtmlText` (Android reads them as bare lines). Notes stored before get it at the next update of their podcast.
- **Addresses without http or https**: see session 31.
- **Episode details** has its buttons in the card at the top. Its notes are in a `SelectionContainer`; links and times in it still answer to a tap.

Added on 2026-12-25 (session 30, step 2 of the redesign: panels and lists), with the behaviour to keep:

- **One card for every episode list**: `EpisodeCard` (`EpisodeListItem` and `WhatToPlayRow` are thin names for it). A tap on its upper part opens Episode
  details; the play button plays from the list and stays there. Add what a card needs from the player to `CardPlayer`, which `AppShell` provides and cards read
  through functions, so that only the card of the episode in the player follows the player.
- **The download state on a card is one icon** (`DownloadIndicator`), with its meaning as content description. Still exactly one per card.
- **"Add to Up next"** goes through `UpNextViewModel.toggle` and `QueueSnapshotDao.addAtEnd`: at the end, once, with Undo. It never moves the cursor of a queue
  that plays. `AddToUpNextTest` covers it.
- **Long names**: `MiddleText` wherever a name or title has a limit of lines. Tests find its text like any other.
- **Settings in the panels**: a cog at the bottom of the left one (a word when the text is too large for one row), a word among the buttons of the
  right one. No cog at the top.
- **Downloads** (§7.7): `DownloadGroups` decides the groups, their order and what the two clean-up actions take; `DownloadsViewModel.delete` deletes through
  `deleteDownload`, which refuses a protected episode. `DownloadGroupsTest` and `DownloadCleanUpTest` cover it; extend them with any change. What downloads now is a
  flow of its own (`active`), so progress does not work out the rest of the screen again.
- **Buttons are 48dp** at least, also in menus of rows.

Added on 2026-12-25 (session 29, the owner's decisions on the sweep), with the behaviour to keep:

- **The keep window** (`EpisodeDao.getKeepWindow`) counts downloads whose episode has left the feed, so a podcast with a short feed keeps as many as "Keep at
  most" says. The window for automatic downloads (`getNewestEpisodesForWindow`) stays as it was: only what is in the feed.
- **An automatic download that still waits** is given up when it is no longer among the episodes to have (`AutoDownloadPolicy.wantedIds`,
  `releaseUnwanted`). One that runs finishes. One of the user is never given up.
- **Up next**: an episode that waits there is not removed by automatic cleanup or "delete after playing" while it is there (`getWaitingEpisodeIds`). This is not
  `isProtected`, and the limit may be exceeded for that time.
- **A failed download of the user** is tried again at ten feed updates (`downloadRetries`, `retryFailedDownload`), then only when the user asks.
- **The work for the user** (`DownloadRunner.run(onlyForUser = true)`: the user-initiated job and `DownloadService`) downloads only what the user asked for.
  Automatic downloads need an ordinary job. `DownloadLineTest.theWorkForTheUser_downloadsNothingElse` guards it.
- **A network that Android could not check**: every download gets one try there, and a job does not wait for Android's check while one has not had it
  (`DownloadJobs.needsUnprovenNetwork`). After that it waits again, or the app would start every half minute without internet. Android 8.0 and 8.1
  cannot be told which network a job may use, so there a job still waits for a checked network.
- **Streams that fail in a row** (`FailureStreak`): on Wi-Fi the player stops at the second and goes back to the first, loaded but not fetched. Only for failures
  of the connection, not for a blocked server or a missing file. Anything that plays, and anything the user asks for, starts the count again.
- **Rewind and fast-forward of other devices** skip by the app's amounts: `SessionPlayer` seeks itself, because passing the command on uses the player's own.
- **A headset play button does nothing while the player is not running** (the owner's choice): there is no media button receiver in the manifest. Do not add one.
- **Asking whether a feed changed** (`FeedFetchPolicy.markToSend`): with the mark of the stored version, except for a refresh of that one podcast by the user,
  once a day, after any trouble and for a feed that never loaded. `replaceFeedUrl` clears the mark. The mark is stored in the transaction of the episodes.
- **A permanent redirect** is followed only to the same podcast (`FeedFetcher.isSamePodcast` against what is stored). Otherwise nothing is stored, the address
  stays, and the podcast gets `FeedProblem.MOVED`, with "Find this podcast". A podcast that never loaded has nothing to compare, so it follows.
- **A folder** is looked through once a day by the updates, when the user opens it and on "Rescan folder". For a folder, `lastUpdated` is the last scan.
- **A playlist rule or block for a removed podcast stays**, so the playlist never becomes wider. It matches nothing, and the editor says that the podcast was removed.
- **Two categories never have the same name.** `renameCategory` throws `CategoryExistsException`, the screen asks "Merge with the existing category?", and
  `mergeCategories` moves podcasts and playlists. No podcast is removed.
- **"Mark All Played"** goes through `markAllPlayed`, which returns what changed for Undo. Undo keeps what happened to an episode since.
- **A link from outside** (`AddFeedViewModel.openLink`) is shown with the name of its server and fetched only after "Fetch Preview".
- **The version code** counts the seconds from 2026-01-01 to the last change of the code: the time of the commit, or now while there are uncommitted changes
  (`buildSeconds` in `app/build.gradle.kts`). The time in About is the same moment. Never put the moment of the build itself in the app: F-Droid builds must be
  reproducible. Android refuses an older build over a newer one (tried on Android 17).
- **No path of the owner's PC and no user name in the repository**, in code, documents or commit messages. The paths that the work needs are in Claude's memory.
- **What the builds say about themselves** is in `BuildNotes`: backups hold the keys of private feeds, and Google's Cast library logs on its own. The foss build has
  its own `backup_rules.xml` and `data_extraction_rules.xml`, which send nothing to Android's cloud backup. Change those with the ones in `main`.
- **A private feed over http** shows `PrivateFeed.UNPROTECTED_WARNING` in the preview, before "Subscribe".
- **The starter podcast** comes after the welcome (`StarterFeed.addAfterWelcome`). Until then the app contacts no server by itself.

Added on 2026-12-24 (session 28, the sweep), with the behaviour to keep:

- **A feed** is read up to 64 MB and for five minutes (`FeedFetcher`), and what cannot be XML is refused after its first bytes. The app decides the encoding
  itself (`XmlBytes`), because Android's parser knows few and refuses white space before the declaration. Only http and https enclosures become episodes.
  `FeedParserDetailsTest` and `XmlBytesTest` have the forms of dates, durations and encodings; add each new one there.
- **A feed update writes only what changed** (`EpisodeRepositoryImpl.upsertFromRss` compares with `getRssColumns`). Never write every row of a feed again.
- **`FeedUpdateWorker`** retries only when nothing was fetched yet, or for an import. Never for a refresh by the user (P2-15).
- **Giving way** in the line of downloads: only automatic downloads that get no place count as waiting, and a download that starts again is counted from zero
  (`StalledDownloads.forget`). `DownloadLineTest.withPlacesFree_aDownloadThatGetsNoDataYet_keepsItsPlace` guards it.
- **State changes of a download** that depend on what was read before go through `EpisodeDao.changeDownloadState` or `markRunningDownloadFailed`, which do
  nothing when the user has claimed or cancelled the episode meanwhile.
- **Streams** go through OkHttp (`OkHttpDataSource` in `PlaybackService`), like downloads: redirects between http and https, and the user agent. A timeout then
  arrives as "connection failed" with a `SocketTimeoutException` below it; `onPlayerError` looks for that.
- **`StartOverPolicy`** decides whether a played episode starts again. A play button with nothing loaded continues one that was paused in its last tenth.
- **Positions** are stored in `saveScope`, which outlives the service. The episode that makes room is stored where it is, in `load`.
- **`wantsToPlay`**, not `isPlaying`, decides play/pause and the sleep timer: a stream that loads, or waits for a phone call, is asked to play.
- **Lists with more than one part** give each part its own keys (`pagedEpisodes(section)`): an episode can be in two parts for a moment, and equal keys end the app.
- **`navigateOnce`** for taps that open a screen. Not for navigation that follows work in the background.
- **The settings of a feed** are stored by `updateFeedProperties` on the row as it is now. A new setting on that screen must be added to its list of columns.
- **Widget artwork**: `WidgetArtwork` keeps what it fetched. Set a picture that arrives later with `partiallyUpdateAppWidget` only.
- **Limits for files from outside**: `readAtMost` and `copyAtMost` for a backup or a settings file, and numbers in settings that no setting can have are left out.
- **Extensions of downloads** come from the name of the file in the address (`PodcastFolders.extensionOf`). `earlierExtensionOf` is only for files of earlier versions.

Added on 2026-12-24 (session 27), with the behaviour to keep:

- **The line of downloads** is the database: a claimed episode (`DOWNLOADING`) waits or downloads, and a claim is never released for its age. `DownloadRunner` alone
  knows what runs now. It runs only while someone calls `run`. Five automatic downloads at a time, those of the user at once. Automatic ones run only
  for a caller that is there for them, see session 29.
- **Waiting is no failure.** `StalledDownloads` measures only downloads that run: 15 seconds without data gives way when an automatic one waits, two minutes
  fails, and so does the third turn. A phone without internet, a job that Android ends, or a killed app only pauses a download.
  `DownloadLineTest` has more hanging downloads than there are places, and `DownloadRecoveryTest` the networks. Extend them with any change here.
- **Broken connections**: four more attempts (30 seconds to 4 minutes, `downloadRetryAt`), counted again after new data. Then it fails, and the next feed update tries again.
- **Partial files** (`PartFile`, in `files/unfinished`): `FileDownloader` adds the rest only when the server confirms the same file, because of advertisements that
  differ per download. `FileDownloaderTest` covers each way in which a server can answer. Never loosen this: a joined file sounds broken in the middle.
- **`DOWNLOADED`** is set only by `FinishedDownloads.record`, after the complete file moved to its place, and only for an episode that is still `DOWNLOADING`.
- **After changing the line**, call `DownloadRunner.wake` and `DownloadKeeper.update`. When episodes leave it, first change the database, then call `forget`.
- **`DownloadJobs`**: on Android 14 and later a user-initiated job for downloads of the user, on Android 8 to 13 `DownloadService`. Both can only start while the app
  is on the screen, so a background job is always planned as well. Never plan a job that runs: that stops it.
- **One notification** (`DownloadNotification`). The downloads never depend on it.
- **`SystemDownloads`** takes over what an earlier version gave to `DownloadManager`, once. It is the only code that may use `DownloadManager`. Android can
  create the file of a removed download again (seen on CI, Android 11), so it looks again until none comes back, and never deletes the file of an episode.

Added on 2026-12-24 (session 26), with the behaviour to keep:

- **Folder entry** ("Add as a folder", `FolderChoice.AS_FOLDER`): a feed for the folder with `pathInFolder = ""` (`isBookFolder`), and a feed for each book with
  `inFolder` and its place. `BookFolder` makes the levels from those places. Never read a place from an address: the IDs of cloud folders say nothing.
- **Lists** of podcasts leave out feeds with `inFolder`, except when the entry is gone (`FeedListViewModel`). Everything else, such as playlists, sees all feeds.
- **Moving books** in happens only after the user agreed (`BooksInListException` otherwise) and writes nothing but where they are. `FolderViewTest` compares
  everything else before and after; extend it with any change here.
- **Scanning a folder entry** (`scanFolder`) covers all its books, so the feed update skips those and `addNewBooks` skips the entry. A book whose folder is gone gets
  the problem text and nothing else changes. Only folders that were seen and have no audio count as emptied.
- **Removing a folder entry** removes its books too, in one transaction. `countProtected` includes them. No removal ever touches a file of the user.
- **Continue**: `recordStarted` keeps the part that was started last, for folders only. `PlayFeed` decides what "Play" does, `BookFolder.lastPlayed` which book.
- **Pictures**: `BookCovers` keeps small copies in `files/covers` and puts their address in `feeds.imageUrl`. An empty copy means that there is none. Show the picture
  of a feed through `FeedCover`, which has the icons.
- **The menu of a podcast or folder** is `FeedMenuRow` with `rememberFeedMenu`, by long press and by its button. Add new items there, never in one list only.
- **Removing several** goes through `FeedFixViewModel.remove(RemoveSeveral)`: one question, and an episode protected after it is asked about again.
- **Folder paths** appear only on the settings screen of the folder itself. Never in logs, reports or anything shared.

Added on 2026-12-24 (session 25, the frame of the redesign), with the behaviour to keep. The redesign changes looks only, never what the app does:

- **The frame** is in `ui/frame`, and `AppShell` puts it around every screen: `PanelFrame` with the panels, the mini player, and one place for messages.
  The app opens on My Episodes, and Back leads there from everything that was opened from a panel, with that panel open (session 31).
- **Title bar**: every screen uses `AppBar`, with its actions in `MoreMenu`. The button of the left panel is only on My Episodes, other screens have Back.
  Cast and Up next are on all of them. `ScreenTitlesTest` checks each screen.
- **Left panel** (`PodcastsPanel`): the categories in the user's order, no counts. Collapsed categories stay so only while the app is open (the owner's
  choice), in `FeedListViewModel`, shared with Manage podcasts. "Add podcast", "Manage podcasts" and Settings at the bottom.
- **Right panel** (`UpNextPanel`): Up next with the rules it had, then Downloads, Playlists, Settings, Help and About. Help is a stub, see Known Gaps.
- **Swipes on a screen** move the panels, never a row. A swipe to the left that starts on the mini player closes the player instead (session 34). `panelSwipes` takes a gesture only when no child wants it, so scrolling, sliders and
  drag handles come first. It leaves touches in the system's gesture areas to Android. `PanelsTest`, `UpNextListTest` and `SwipeTest` cover this.
- **Mini player**: `MINI_PLAYER_SIZE`, Large by default, in backups. As a bar it has room of its own at the bottom of `AppShell`. Only the floating look
  of session 34 stands over a screen, and then every screen keeps room for it.
- **Theme**: colours come from `MaterialTheme.colorScheme` or `LocalFrameColors`. Never make text see-through: use `onSurfaceVariant`. `ThemeContrastTest`
  checks WCAG AA; add each new pair of colours there. The status bar icons are always light, because the bar behind them is dark.

Added on 2026-12-24 (session 24), with the behaviour to keep:

- **No swipes on rows**: a sideways swipe never removes, deletes, marks, plays or stops anything, on any list. The owner lost
  episodes from My Episodes while opening the menu. Since session 34 one swipe acts, by the owner's choice: to the left on the mini player, which closes the player, with Undo. A swipe over a row only moves a panel, see session 25. `SwipeTest` and `UpNextListTest` swipe over every list; add each new list there.
- **Undo**: whatever takes an item out of a list calls `UndoMessages.show`, and `UndoMessage` shows it in `AppShell`, also over an open panel. Undo puts the
  item back where it was (`restoreToMyEpisodes`, `QueueSnapshotDao.restore`), keeps what changed meanwhile and leaves another queue alone.
- **Deleting a file asks first**, in `rememberEpisodeActions`, so on every screen. Unsubscribing and clearing a list ask as before.
- **What only a swipe could do** is in a menu: "Remove from Up next" in its rows, also for an episode whose podcast was removed, and "Stop playback" in the
  full player. Add an action that only one place has as `ExtraMenuItem`.
- **Both limits**: a download has to be within "Downloads to keep per podcast" and "Delete episodes older than". `DownloadLimitsTest` covers them together, with real downloads.
  Cleanup looks again whether an episode is protected just before it deletes the file.
- **After an episode, play**: `NextEpisode` has Newer (the default), Older and The next in the list, which follows "Sort by" down the list. 15 episodes at most,
  and `DOWNLOAD_IN_ORDER` stays Newer. The global choice is `NEXT_EPISODE`; `AUTOPLAY_NEWER_NEXT` holds a choice from before and counts until
  the user chooses again. Keep both keys, and the numbers of `NextEpisode.stored`: databases and backups have them.

Added on 2026-12-24 (session 23), with the behaviour to keep:

- **Folders with subfolders**: `AudioBooks` decides what is a book, `FolderFeeds` looks, adds and rescans. One entry per folder that holds audio, or everything as one.
  "CD1", "Disc 2" and "Part 1" are parts of the book above. `look` stores nothing, and `add` stores everything in one transaction after the tags are read, so
  cancelling leaves nothing behind. Never write to, move or delete anything in a folder of the user.
- **A file is in the list once.** It stays with the entry that has it, compared by `FolderReader.documentKey`, because the same file has another address when it is
  reached through another folder. Adding a folder again uses the earlier choice and keeps positions. To change the choice the user removes the entry first.
- **New books** (`addNewBooks`) come in with every feed update and with "Rescan folder". A book that the user removed (`removed_books`) stays away until they add the
  folder again.
- **A folder that is gone or not accessible** gives `FolderUnavailableException`. The entry shows its text and nothing of it changes.
- **Sort by**: `FeedSort` decides the order, `FeedEntity.episodeSortOrder` keeps the user's choice, null for the default: File name for a folder, Newest first
  otherwise. File names and titles sort in natural order (`NaturalOrder`). Sorting changes neither My Episodes, Up next nor what is playing.
- **What plays next**: a folder plays down the list as shown, to the end, without the limit of 15. A podcast follows "After an episode, play", which goes by date
  unless it is set to The next in the list.
- **Possible matches**: `FindPodcastDialog` shows artwork, publisher and latest episode. The user picks and confirms; never pick one for them.
- **The old address of a replaced podcast** is remembered in `former_addresses`, also when the user changes the address of a podcast with a problem by hand.

Added on 2026-12-24 (session 22), with the behaviour to keep:

- **Importing again**: nothing about a podcast that is in the list already changes, and nothing of it is downloaded. The one exception: without any category it
  gets the one of the file (`ImportOutcome.PLACED`). `ImportTwiceTest` compares every column of the library before and after; extend it with any change here.
- **The same podcast** means the same `FeedUrl.key`, an address that the publisher moved it away from (`former_addresses`), or an address that turns out to
  redirect to it. In that last case `FeedRepositoryImpl.dropImported` removes the imported row before it has episodes; `mergeTwo` would change the settings of
  the podcast that was there. Never compare titles: a public and a private feed can share one.
- **Categories** with the same name are one, whatever the capitals (`Opml.nameKey`). An import only adds the categories that it puts a podcast in, and the empty
  groups of a file that has something new, so a renamed category does not come back.
- **The summary** is always about the last import, also when it had nothing new.
- **One import at a time**: `OpmlImporter` is a singleton and refuses a second one until every podcast of the first has loaded or failed. A podcast whose updates
  were stopped before it loaded does not count as loading.

Added on 2026-12-24 (session 21), with the behaviour to keep:

- **Order**: `sortOrder` is the place of a category and of a podcast, everywhere they are listed. New ones go to the end: add them only through
  `CategoryRepository.createCategory`, `CategoryDao.addAtEnd` or `FeedDao.upsertFeed`. "Uncategorized" is no category and always comes last. Podcasts have one row of
  numbers for all categories. Only the picker in the playlist editor sorts podcasts by name, because it shows them without categories.
- **Reordering**: `CategoryManagementScreen`, opened from the menu of Manage podcasts, by dragging or with "Move up" and "Move down". "Sort A to Z" sorts once; there is no
  sort setting. Never write a whole category row to change its name.
- **Podcast lists**: `Opml` reads and writes them, `OpmlSource` says what a file is instead. `FeedRepositoryImpl.storeList` stores everything before anything is
  fetched, so the order never depends on the network. When two podcasts turn out to be one, `DuplicateMerger.mergeTwo` keeps the earlier place and its category.
- **Two groups**: the first is the main category, the second the secondary one. Our export marks the secondary place with `wittrplayer:secondary`.
- The lists of other apps are in `app/src/test/resources/opml`, for unit and device tests. Add a file there for every new layout. Only example.com addresses.

Added on 2026-12-24 (session 20), with the behaviour to keep:

- **Removing a podcast with protected episodes**: `FeedRepository.deleteFeed` throws `ProtectedEpisodesException` unless `includingProtected` is true. Pass true only
  after the user read in `RemoveDialog` how many protected episodes go. That deletes their files too, so nothing stays that the app cannot play.
- **Stopped updates**: `FeedEntity.autoUpdate = false` (`isUpdateStopped`). Stop them through `StopFeedUpdatesUseCase`. No scheduled update, refresh of the whole list,
  retry, automatic download or automatic cleanup touches such a podcast. A refresh of that one podcast by the user still works. Two podcasts that
  become one stay stopped only when both were. Every automatic deletion must check `FeedEntity.keepsAllDownloads`.
- **Welcome**: `ONBOARDING_STEP` keeps the step (`OnboardingStep`), `ONBOARDING_DONE` that it is over. `BackupManager.forgetFolderOfOtherPhone` runs on every first
  start, so it must only forget `SettingsBackup.FORGOTTEN_ON_ANOTHER_PHONE`: it once removed `ONBOARDING_DONE` too, which ended an interrupted welcome.
- **An interrupted import**: WorkManager goes on with it. `OpmlImporter.continueImport`, at app start, covers the moment before that work was stored. It uses `KEEP`.

Added on 2026-12-24 (session 19), with the behaviour to keep:

- **One status per podcast**: `FeedHealth` decides, `FeedProblem` has the texts (closed, not found, access refused, no episodes). Claim only what is
  certain: an answer that can pass, a blocked server or a phone without working internet never leads to a status. 410 counts at once. Not found and
  refused count at once for a podcast that never loaded or that the user refreshes itself; for one that worked, after seven days of such answers
  (`failingSince`). A pull on the whole list is not "by hand". A refresh that works clears everything. Show the trouble with a podcast only through
  `FeedHealth.describe` and `FeedHealth.label`.
- **Weekly checks**: a scheduled update skips a closed, not found or refused podcast until a week after `problemCheckedAt` (`FeedHealth.isDue`).
- **Nothing happens by itself**: the app never unsubscribes, deletes or replaces an address because of a status. `CleanupPolicy` and "delete after playing"
  leave a podcast with a status alone, since its files cannot be downloaded again. Only the publisher's own permanent move changes an address.
- **The result of an import** is `import_items` plus the state of the podcasts now, so `ImportStatus` survives a closed app and follows "Try again". Every podcast
  in the file counts exactly once (`ImportProgress.counts` adds up to `total`; extend `ImportProgressTest` with any change). `ImportNotice` holds whether
  the user saw or closed it. `ImportFinishedCard` in `AppShell` tells about it once, and Backup & Restore opens it again.
- **Actions**: `FeedFixButtons`, `FeedFixDialogs` and `FeedFixViewModel` serve the summary and the screen of a podcast. There is one dialog to unsubscribe.
- **Links in texts**: `LinkedText.safeAddress` lets only http, https and mailto through, when a feed is read, when a stored link is read and when it is
  opened. `linkIntent` goes to a browser or mail app, never to this app. Show notes are stored as plain text with `descriptionLinks` next to it, never as
  HTML. Only `TextWithLinks` shows links; lists and previews stay plain.

Added on 2026-12-23 (session 17), with the behaviour to keep:

- **Failed downloads recover**: at the next feed update, every download that failed for a reason that can pass (`FailureReasons.isTemporary`) is
  tried again. One that the user asked for is tried at ten updates, then left to the user (session 29). The same reason twice gives no second message.
- **Blocked servers**: `FileDownloader` notices it for a download, `LinkCheck` after a stream that did not connect. `LastHost` knows which server of the chain
  failed and what the phone's DNS said (`Lookup`), and `FailureReasons` words it: blocked (0.0.0.0, `::`, loopback), not found, or no internet. Without
  working internet never mention an ad blocker. Join every reason to its introduction with `FailureReasons.sentence`, and show it with
  `FailureMessage` or `showFailure`, which add "Copy address". Only the name of the server may be shown, copied or logged, never a URL. Never go
  around the user's DNS or a tracking server. A blocked podcast is not gone, so "Find this podcast" is not offered for it.
- **Descriptions** go through `HtmlText.plain` wherever they are shown. It leaves plain text alone.
- **Fetching feeds** goes through `FeedFetcher`: short attempts first, because some servers accept several connections and answer one. The user
  agent names the Android version; one host refuses it without.
- **Podcasts that moved**: only permanent redirects and `itunes:new-feed-url` change an address, the latter only when it is the same podcast. When
  another feed has the address, `DuplicateMerger.mergeTwo` makes them one. A private feed (`PrivateFeed`) never moves to a public address.
- **Import**: `ImportSummary` shows the progress and the summary (see session 19). Every feed of an import must end with a result.
- **Failed feeds**: `lastUpdateError` is the reason of the last attempt, `lastUpdateFailed` means that no retry follows. `FeedStatus` decides what the screen of
  a podcast says; "No episodes yet" is only for a feed that was read.
- **Find this podcast**: `FeedRetryPolicy.canSearchForIt` decides. Never for a private feed, and never without the user's confirmation.

Added on 2026-12-23 (session 16), with the behaviour to keep:

- **Up next** (`UpNextPanel` since session 25) replaced the Queue screen. The frozen queue snapshot stays, as an internal mechanism. The current episode has a fixed place, and only what follows can be moved (`reorderAfterCurrent`), removed or cleared.
  Do not show the user the word "queue".
- **From a feed** (not a folder, see session 23), `FeedPlayOrder.queueFrom` queues the tapped episode and what follows in the play order of the feed, 15 in total (`MAX_QUEUE`). `playAll` takes the
  15 newest unfinished ones, the oldest for a feed that downloads in order, or the first ones in the list for The next in the list.
- **One download state**: `ShownDownload` decides what a row shows and only `DownloadIndicator` draws it. Never add a second one to a row;
  `DownloadIndicatorTest` fails then.
- **Dead servers**: a download that gets no new byte for two minutes is stopped, see `StalledDownloads` under session 27. A
  temporary failure of a download is tried again at the next feed update, not after another download. `playbackError` keeps why an episode
  could not be played, until it plays or is downloaded.
- **Downloads** shows "Needs attention", "Downloading now" and "On this phone", see session 30.
- **New subscriptions** start through `FeedUpdateScheduler.startNewFeed`, the starter podcast too. They follow the global settings for everything.
- **Settings of a feed**: `SharedSetting` holds the title, options and wording for both screens, `FeedSettings` decides which value applies. Never read a
  setting column of `FeedEntity` directly to apply it. A new setting that a feed can override needs both, with null in the feed for the global value.
- **Switching to Manual**, for a feed or globally, stops automatic downloads only, not those the user started.
- **Title bars**: every screen draws its own, `AppShell` has none (`ScreenTitlesTest`). See session 25.
- **A server that cannot be found** can be down for a moment or blocked. Podcast audio often goes through tracking hosts such as `pscrb.fm`, and an
  ad-blocking DNS server answers `::` or `0.0.0.0` for them. When a report says that a host is down, compare the network's own DNS server with a public
  one before drawing a conclusion.

Added on 2026-12-23 (session 15), with the behaviour to keep:

- **Two builds**: `play` has Google Cast, for Google Play and GitHub. `foss` has nothing proprietary, for F-Droid. Everything that uses Google Play
  services or `media3-cast` is in `app/src/play`; `app/src/foss` has a `CastSupport` and a `CastButton` that do nothing. The rest of the app knows only the
  interface `CastDevice`, and `CastSupport.IS_AVAILABLE` for texts that mention Cast. Both builds have the same application ID, so they replace
  each other only when they are signed with the same key.
- **Nothing proprietary in `foss`**: `LicencesTask` stops the build at a library of Google's services, and `.github/check_foss_apk.py` looks for their classes in the APK.
- **R8 is on** for release builds. A class that Gson reads needs a rule in `proguard-rules.pro`. CI keeps `mapping.txt` with the APK it belongs to
  (artifact `release-<Build>-<commit>`), for 90 days, the longest that GitHub allows. Attach the mapping to the GitHub release when one is published.
- **CI** (`.github/workflows/ci.yml`) builds both, debug and release, with unit tests, lint and the device tests on Android 11.

Added on 2026-12-23 (session 14), with the behaviour to keep:

- **Licence**: GPL-3.0-or-later, see `README.md`, `TRADEMARKS.md` and `CONTRIBUTING.md`. A new library must be compatible with it. The build writes the
  licences screen from the POMs of the dependencies and stops at a licence that `LicencesTask` in `app/build.gradle.kts` does not know: check it before
  adding it there. Google Play services (Cast) is proprietary. `LICENSE` ends with an additional permission for it (GPL section 7; above the GPL text GitHub no longer recognises the licence), repeated in the header of
  the files in `app/src/play`. Contributions come under the same terms.
- **Subscribe links**: `SubscribeLink` reads links (podcast schemes, RSS addresses, Apple Podcasts, shared text) and `SubscribeLinkOpener` finds the
  feed. Every way in ends at the preview of `AddFeedScreen`, and nothing is stored before "Subscribe".
- **Welcome**: `OnboardingScreen` shows once, only on a new installation (`ONBOARDING_DONE`, set by `OnboardingMigration` when there are settings
  already). It is the only place that asks for the notification permission. Dialogs at the start, and a link that opened the app, wait until it is over.
- **OPML import** goes through `OpmlImporter`, for the welcome and for Backup & Restore. Folders become categories. White space in their names is
  tidied, and "Uncategorized" means no category. Tried with the owner's export from BeyondPod.
- **Long lists**: `EpisodeSummary` decides what is in a list and in which order, and `EpisodePager` loads the full rows of the page on screen. Never load
  all rows of `episodes` with their show notes for a list. The queue gets the IDs of the whole list, not only of the loaded rows.
- **Widgets** allow only a few kinds of views in their layouts. A plain `View` breaks them; lint reports it.

Added on 2026-12-23 (session 13), with the behaviour to keep:

- **P1-13** (confirmed on API 26 and 37): for ten minutes after a pause Media3 starts the service again with every update of the notification.
  `PlaybackService.startForegroundService` signs those starts, or the service takes them for commands of another app and answers each with a new
  update: an endless loop. `PlaybackServiceStartsTest` guards this.
  After more than ten minutes paused, resuming works from the notification, the lock screen and a headset button (emulator, API 26 and 37).
  Android 17 itself moves the controls of a paused app off the lock screen by then; they stay in the quick settings, also over the lock screen.
- **Episode actions**: `EpisodeAction.of` decides what the menu offers, `EpisodeMenu` shows it on every screen that lists or plays episodes. Add new
  actions there, not per screen. A cancelled download is stored as `FAILED` with the reason `DOWNLOAD_CANCELLED`, so automatic downloads leave it
  alone. Adding a favourite also protects the episode; removing it keeps the protection. A protected episode cannot have its download deleted.
- **Downloads**: open a screen from outside through `MainActivity.intent(context, screen)`.
- **Sleep timer**: the service owns it (`SleepTimer`, `PlaybackStateHolder.sleepTimer`); screens only show it. Stopping playback clears it.
- **Folder feeds**: `FolderReader` throws when a folder cannot be read, and then nothing changes. Never treat an unreadable folder as an empty one:
  every episode would be marked as removed. "Rescan folder" also reads the tags again.
- **Old audio files**: `PodcastFolders.deleteOrphanFiles` runs at the end of the global cleanup. It skips files younger than 24 hours, folder feeds,
  `.kept` folders, files of protected episodes, and everything while a restore can be undone.
- **Video**: `isVideoWithoutPicture` follows the tracks in the file, not the type in the feed: phones call some M4A files `video/mp4`.
- **Queue removal** is stored at once, by queue item (`QueueSnapshotDao.removeItem`), because an episode can be in the queue twice.
- **One database**: nothing but Hilt opens it. What Hilt cannot inject uses an entry point after `canUseHilt`, as the list widget does.

Added on 2026-12-23 (session 12), with the behaviour to keep:

- **The name**: WittrPlayer, `com.wittrplayer.app`. Internal names follow it: database `wittrplayer.db`, DataStore `wittrplayer_settings`,
  widget preferences, notification channels `wittrplayer_*`, intent actions `com.wittrplayer.app.*`, the download marker `wittrplayer-episode-`
  in the URL fragment, log tags `WP.*`, and `USER_AGENT` (`WittrPlayer/<version>`, in `data/network/UserAgent.kt`) for every request.
  "BeyondPod" stays only where it means the original app: the About credit (the only place in the UI apart from the import help and the
  refusal of an original backup), the backup checks, comments and the spec.
- **Starter podcast**: `StarterFeed` subscribes to Kermode & Mayo's Take on the first start, as an ordinary podcast. Once only
  (`STARTER_FEED_DONE`), not when the library has podcasts, and again at the next start when there was no connection. No show artwork in the
  app's own branding.
- **Tinkety tonk**: `SignOffPolicy` decides when (setting `TINKETY_TONK`, read with `tinketyTonk`): Off, When everything has finished (default),
  After every episode. Only at the ends in `onEpisodeFinished` and when the sleep timer pauses something that was playing. Never while casting,
  never on pause or stop. "After every episode" waits for the sound before the next episode starts, and says it only once at the end of the
  queue. The sound is `SignOff`: `RecordedSignOff`, or else `SpokenSignOff` (text-to-speech), see session 33.
- **About**: `AboutScreen`, from Settings. **Icon**: a placeholder adaptive icon (a "W" on blue) in `drawable/ic_launcher_*`; the real one comes later.

Fixed on 2026-12-20, with the behaviour to keep:

- **P2-23 Full backup**: `BackupArchive` writes each table by column name and keeps the IDs. A new column needs no new format version; any other
  change does, and every older version must stay readable. Restore replaces everything in one transaction. `RestoreUndo` holds the safety
  copy for 7 days. As long as it is there, files of the replaced downloads stay and folder cleanup does nothing. A restored episode counts
  as downloaded only when its file is in the app's own podcast folder: never trust a path in a backup. Files of a folder feed are never deleted.
  **Add every new setting to a list in `SettingsBackup`**; `BackupRulesTest` fails otherwise.
- **Restores by Android**: during one, Android runs the app with a plain `Application`, so Hilt does not work. A receiver that crashed then
  made Android give up, and the user lost the data (confirmed on Android 17). So a `BroadcastReceiver` is never an `@AndroidEntryPoint`: it
  checks `canUseHilt` and then uses `EntryPointAccessors`. `DownloadedFiles.checkAfterSystemRestore` resets downloads without a file. It must
  run before `recordFinishedDownloads` at app start.
- **Unique feeds and episodes**: `FeedUrl.key` decides when two addresses are the same feed: it ignores the scheme, default port, capitals in
  the host, a final slash and the fragment. Change an address only through `FeedDao.replaceFeedUrl`, never without its key. A change to an
  address that another feed has throws `DuplicateFeedException`. The GUID of an episode is never blank: without one it is the audio address.
- **Folder feeds on Android 8 and 9** (confirmed on API 26): `MediaMetadataRetriever.use` threw there. The error was caught, so there was no
  crash, but every file lost its title, artist and length. `AudioTags` calls `release()` instead. Files added before this keep the missing tags.
- **P2-25 Notifications**: `NotificationSetting` lists the five switches: new episodes, download complete, download failed, automatic backup
  failed, and feed update failed (off by default). `UserNotifications` posts them. A feed failure is reported once, until the feed works again, and only when no
  retry follows. "New episodes" skips the first refresh of a feed. The skip buttons of the widget follow the skip settings.
- **P3-3 Logging**: log only through `AppLog`; `AppLogTest` fails on any other use of `Log`. It shortens every address to its host, also
  in exceptions, and release builds log warnings and errors only. Do not put a URL in an exception message or a notification.
- **P3-4 Playback access**: `PlaybackService` is exported, because Bluetooth, the lock screen and Wear need it. It was not set up for
  Android Auto until session 32, which made it a `MediaLibraryService` for cars, see below.
  `PlaybackAccess` refuses every controller that Android does not trust. Trusted ones get the playback buttons, but cannot load another
  item, and there are no custom session commands. Start commands carry `PlaybackCommandKey`; without it the service ignores them. So always
  build them with `PlaybackService.intent`.
- **P3-1 Share**: `ShareEpisode` sends the titles with the web page of the episode, or else the feed's website. Never the address of the audio
  file or the feed: those can hold a private token.
- **P2-21 Main thread**: debug builds report disk and network work on the main thread in the log, under the tag `StrictMode`. Keep it
  silent. Repository functions that touch files move to `Dispatchers.IO` themselves, so callers need not.

- **P2-6**: `PlaybackSpeedPolicy` decides the speed: the playlist's, else the feed's, else the global one. The speed button in
  the player stores the new speed where the current one is set. `IntroOutroPolicy` decides where an episode starts and ends.
- **P2-7 Cast**: Google's Default Media Receiver, no custom one. The queue stays on the phone, which sends one episode at a
  time, so the phone must stay connected for the next one. `PlaybackService.activePlayer` is the phone's player or the Cast
  player; code that plays, seeks or saves a position must use it. `switchToCast` keeps the episode, position and pause state.
  With nothing loaded, the next episode the user plays goes to the device. `switchToLocal` comes back paused at the same
  position. `CastMedia` decides what can be cast and `CastEndDetector` when an episode has ended. The device fetches
  episodes from the web, also downloaded ones; the files of a folder feed cannot be cast and give a message.
- **P2-8** (confirmed): stopping playback unloads the episode, after saving its position. The app shows its player
  for as long as an episode is loaded, so without that the mini-player stays hidden after stopping.
- **P2-27** (confirmed): widgets and notifications start the service through `PlaybackService.pendingIntent`, as a foreground
  service. Never use `PendingIntent.getService` or `startService` for them. A button that finds no loaded episode uses the last one.
- **Live settings**: `PlaybackService` collects the headphone and skip silence settings, so a change applies at once. It has
  no blocking reads any more; do not add them.
- **Failure reasons**: `FailureReasons` words them. A failed download stores its reason (`FinishedDownloads.fail`,
  `EpisodeDao.markDownloadFailed`), which "Episode details" shows; only a download the user asked for also gives a message.
  Playback errors go through `PlaybackMessages`, after which the next episode plays. A link that leads to a web page counts as
  failed. The user can download an episode that only waits to be streamed (`isQueuedForStreaming`); the app cannot.
- **Manual downloads** join My Episodes from any feed, at the top unless a global setting says otherwise (`manualDownloadPlace`).
  While My Episodes is playing, the top is the place after the current episode, in the list and in the queue
  (`FinishedDownloads.store`, `QueueSnapshotDao.playNextFrom`). Nothing else that the app does by itself changes the queue.
- **Older episodes** (archived, so no longer in the RSS) stay in the feed's list, greyed out, and can be downloaded and
  played. `FeedEpisodeList` hides them behind a button when there are more than 10, except those in use. Hidden ones are not
  put in the queue.
- **Finished** means `EpisodeEntity.isFinished`: `PLAYED` and not `replayPending`. A played episode that the user downloaded
  again waits to be replayed, so "Play All" and automatic advance include it. Never test `PLAYED` alone for that.
- **P2-17**: the rules are in spec §7.5. New automatic downloads join My Episodes at the end, unless the setting is
  off, for the feed or globally. A finished episode leaves the list, whoever added it. An episode that joined because it was downloaded also leaves when
  its download is deleted. Reordering, removing and clearing My Episodes also changes the
  queue when that was started from it. Finishing an episode does not change the queue. Nothing fills the list at app start.
- **P2-18**: only `seedDefaultPlaylistsIfNeeded` may create a playlist with `isDefault = true`, and restoring a backup, which replaces all of them. The repository refuses to delete
  that one and never changes the flag.
- **P2-19**: `PlaylistEvaluator` decides what is in a playlist, and `PlaylistEvaluatorTest` covers it. Every option in the
  editor has to work in the mode it is shown in. The editor offers only the operators in `RuleField.operators`.
- **P2-20**: `finishPlaying` records `lastPlayed` and adds one to `playCount`, once per play, at 90% or at the end.
  Marking an episode as played by hand uses `markPlayed` and is not a play.
- **Feed play order**: `FeedSettings.nextEpisode` decides which episode of a feed is next: the newer one, unless the global setting or
  the feed's own setting says something else. `DOWNLOAD_IN_ORDER` always plays from old to new.
- **File size**: `fileSizeBytes` is the size on disk once there is a local file. A refresh uses the feed's size only when
  nothing has been downloaded.
- **P2-13**: a download starts only through `enqueue`, which claims the episode first (`EpisodeDao.claimDownload`). Never
  set `DOWNLOADING` in another way.
- **P2-10**: the episodes of a folder feed (`isVirtualFeed`) are the user's own files. Every function that downloads,
  reconciles, cleans up or deletes must check for it. Unsubscribing never deletes them either.
- **P3-5**: `PodcastFolders` marks a folder with `.kept` when files stay after their feed is removed (`deleteDownloads = false`, which no screen uses). Folder
  cleanup skips marked folders. Builds of 2026-12-24 also left files of protected episodes in them, which the app cannot show.
- **P2-15**: `FeedRetryPolicy` decides on retries: 2, 10, 20 and 40 minutes, only for errors that can pass, never for a feed
  that has not updated for three days. Each feed has its own retry work. Never return `Result.retry()` for a batch or a
  manual refresh: it fetches every feed again and blocks the next pull to refresh.
- **P2-14** (confirmed on API 30): expedited work needs `getForegroundInfo()` below Android 12.
- **P2-16** (confirmed): `previewFeed` stores nothing. Only `subscribe` does, in one transaction, after the user confirms.
  The button in the search results is itself the confirmation.

Fixed on 2026-12-19, with the behaviour to keep:

- **P1-1**: changing a cleanup setting only stores it; the next feed update or finished download applies it.
  "Clean up downloads now" shows the count and asks first.
- **P1-2 and the age limit**: neither limit deletes a manual download (`isManualDownload`) before it is played. Once
  played, the normal rules apply. `replayPending` protects a played episode that the user downloaded again.
- **P1-3**: all automatic cleanup goes through `CleanupPolicy`. MANUAL (unless `allowCleanupForManual`),
  DOWNLOAD_IN_ORDER and virtual folder feeds are never cleaned up. STREAM_NEWEST follows the age limit only.
- **P1-6**: `AutoDownloadPolicy` gives auto-download a fixed target, because `DownloadRunner` runs it again
  after every download. Newest: the latest `downloadCount`, capped by the keep and age limits. In order:
  `downloadCount` unplayed episodes ready.
- **P2-5**: Wi-Fi only means unmetered. A running download pauses when the phone leaves Wi-Fi, unless the user agreed to mobile data for it
  (`downloadMobileAllowed`).
- **P1-4**: a refresh writes only the columns in `FeedRssUpdate` and `EpisodeRssUpdate`. Never write a whole feed or
  episode row back from a refresh. Categories already lost before this fix have to be picked again.
- **P1-5**: episode rows are never purged while the feed exists; `purgeOldEpisodeDetails` clears only notes and
  artwork. `EpisodeMatcher` finds the stored episode (rule 5). Files are not hashed for RSS feeds.
- **P2-4**: `FeedUpdateScheduler` schedules updates on every app start with `KEEP`; cleanup runs as part of them.
- **Streaming**: it has its own Wi-Fi setting, see Network settings above. `PlaybackService.loadAndPlay` checks it
  before it touches the queue. `PlaybackService.resume` checks it before a paused or finished stream continues, so
  send every play button through `resume`, never to `exoPlayer.play()`. Something that is already playing is
  never checked: losing Wi-Fi does not interrupt it, nor does ExoPlayer ask when it continues after a phone call.
  "Stream anyway" holds for that episode (`MobileDataPrompts.allowStream`) until playback stops: the user stops it,
  it finishes with nothing after it, or the process ends. A pause does not count. Other episodes still ask.
- **Context queue (P2-1, P2-2)**: every screen that lists episodes plays through `playListIntent`, for a tapped row as
  well as "Play All" and "Shuffle". It sends the rows as shown, and the service makes them the queue, in that order,
  after the Wi-Fi check. A blocked or cancelled start leaves the old queue alone. A feed is the exception to "as shown":
  see "Feed play order" and "From a feed" above. A row in Up next plays through
  `playQueueItemIntent`, which only moves the cursor. The playlist screen shows My Episodes in its own order and never
  evaluates it from rules (§7.5).
- **P2-3**: a finished episode (`PLAYED`, from 90%) starts again when it is tapped, reached with next or previous, or
  played after it ended, unless it is playing right now. It becomes `IN_PROGRESS` after 5 seconds. "Play All",
  "Shuffle", a playlist's "Play" and automatic advance leave finished episodes out (`unfinishedIds`,
  `playNextUnfinished`), and the first three say so when nothing is left.
- **Headset, Bluetooth and notification buttons**: the session controls `SessionPlayer`, not the player itself. The
  player holds one episode, so on its own it never offers "next" and Media3 drops the button press. "Previous" after
  more than 5 seconds restarts the episode. "Next" at the end of the queue does nothing.
- **P2-9** (confirmed): a drag is saved once, on drop, by `QueueSnapshotDao.reorderActiveSnapshot`. Do not replace the
  snapshot during a drag: Up next is keyed on its ID and starts over.
- **P1-7** (confirmed): only http and https addresses are downloaded. `FinishedDownloads.fail`
  marks the episode `FAILED` and, for a download the user asked for, says why through `DownloadErrors`.
- **P1-8** (confirmed on API 30): SQLite allows 999 variables in a statement before API 31. Split every list that
  grows with a feed into groups of `MAX_SQL_LIST` before passing it to `IN (:list)`. Never use `NOT IN (:list)`.
- **P1-9** (confirmed): widgets load artwork only through `WidgetArtwork`, at most 256 x 256 pixels.
- **P1-10** (unconfirmed, defensive): `VolumeBoost` catches a failing `LoudnessEnhancer` and playback goes on without
  the boost. No device that fails was available. With the boost off no effect is created.
- **P1-11** (defensive): code that the system starts uses `logErrors` or `launchAsync` from `ErrorHandling.kt`.
  Workers return retry, then failure after three retries. `CancellationException` is always passed on.

---

## Known Gaps

- **What is still open after the sweep** is in `SWEEP.md`: one accepted risk, smaller things that were left alone, and what session 29 could not settle.
- **Backlog for v1.1: a password for backups.** Backups hold the addresses of private feeds with their keys, as plain text. The Backup screen says so.
- **"Discard changes?" in the playlist editor** asks on Back and on the arrow in the title bar. Leaving through a panel or the mini player does not ask.
- **The foss build takes nothing along to a new phone below Android 12**: those versions have one rule for the cloud and for a transfer. The app's own backup
  files are the way there.
- **The foss build's backup rules, the http warning, "Move up" and "Move down", and the row of the list widget** were checked by tests, not by hand on a phone.
- **The sleep timer, play/pause while a stream loads, and the stored position when Android ends the service** were changed in session 28 and are covered only by
  the tests of the service as a whole, not each by a test of its own. Not tried on a real phone.
- **The changes of session 31 were tried on emulators only** (Android 8, 11 and 17): the return to a panel, Back without shrinking, the panels and
  screens at large text, the colours and the restyled screens. The owner found the faults behind them on their phone; the fixes were not on it yet.
- **The floating mini player and closing the player were tried on emulators only** (Android 8, 11 and 17), in light and dark, with large text, in
  landscape and in every colour. Not on a real phone, where the feel of the swipe counts. "Close player" was tested as the action that a screen
  reader gets, not with TalkBack itself. Closing while casting was not tried: there is no Cast device.
- **A play button of a headset brings a closed player back only while the app is still running.** Once Android has ended it, the button does
  nothing, as before (the owner's choice of session 29: no media button receiver).
- **After "Undo" of a player that was paused on a stream**, the mini player shows the podcast instead of the time left until play is pressed:
  nothing is fetched for a paused stream.
- **Selecting, the filter, "Support this show", the remembered categories and the counts were tried on emulators only** (Android 8, 11 and 17). The long
  press was not tried with TalkBack, which has "Select" in the menu of a card instead. No real feed with a `podcast:funding` tag was fetched.
- **"Select all" in Downloads** takes the episodes of the podcasts that are open there, not of the closed ones.
- **A long press on a card of My Episodes while it has handles** counts as a tap and opens Episode details, as a tap there always did.
- **Dragging in My Episodes "did nothing" on the owner's phone** before session 32. On the emulators (Android 8, 11 and 17) the handle moved a card
  every time, also with a slanting or fast drag, so the cause was not found. The handle is now wider and there only after "Reorder".
- **At 200% on a phone of 320dp**, the time on an episode card outside My Episodes is cut short ("28…"), and long words in titles and names still go on at the next line.
  `LargeTextTest` does not see names shortened by `MiddleText`, dialogs, menus of rows or the welcome.
- **The colours were looked at on an emulator only.** "My phone's colours" was tried with the emulator's own wallpaper; a new wallpaper reaches the
  widgets and notifications at the next start of the app.
- **The notification of the player** gets the colour of the app, but Android colours it from the artwork where an episode has any, so the choice shows
  only without artwork. The widgets were not looked at on a home screen in the new colours.
- **A link without http** to a server whose ending is not in the list in `LinkedText` stays plain text unless it starts with "www.".
- **Steps 2 to 4 of the redesign were first tried on emulators only**: the cards, "Add to Up next", the clean-ups of Downloads, dragging the player up and down, and
  tapping a time in the notes. Not on a real phone, and the drag not with TalkBack switched on.
- **Backlog: Help has no texts.** The screen only says that they come later (`HelpScreen`). The owner wants them written when the app is finished.
- **The panels have not been tried with TalkBack itself**, only what they offer to it (`PanelsTest`), and not on a real phone.
- **A podcast in the list whose own address has moved, unknown to the app**, is not recognised when a file has the new address: it is added next to it, and the two
  become one at its next update. A podcast with stopped updates has none, so there the two stay.
- **CodeQL runs with Kotlin 2.4.20**, set in `.github/workflows/codeql.yml` for that analysis only, because CodeQL does not support 2.5 yet. It needs
  GitHub's default CodeQL setup to be off, which only the security configuration of the GitHub organisation can do.
- **The notification step of the welcome** needs Android 13. Resuming at it was only tested as logic, not on a device.
- **Links in show notes from before database version 17** appear after the next update of the podcast. Those of episodes no longer in the feed only when the
  address is written out in the text.
- **Few tests.** Unit tests cover the cleanup, auto-download, network, refresh-merge and episode-matching rules, the
  update schedule, retries, folder cleanup, error handling, volume boost, the mobile data answer, the
  playlist rules, the feed play order, the playback speed, intro and outro skipping, when a played episode starts again, what can be cast, failure reasons, partial files and what counts as a complete download, the encodings, dates and durations of feeds, web
  pages instead of episodes, the older episodes of a feed, episode actions, download progress, the sleep timer, folder scans, old audio files, `media:title`, the redaction of logs, the notification settings, feed addresses, the settings in a backup, the schedule and safe replacement of automatic backups, what Share sends, when the app says "Tinkety tonk", subscribe links, OPML files, the pages of a long list, the settings of a feed, stalled downloads, the status of a podcast, links in texts, the download state of a row, private feeds, the summary of an import, what the screen of a failed podcast says, when a podcast can be searched for, what is a book in a folder, the sorting of a feed, which server failed, when a panel opens, the total time of Up next, the contrast of the colours, the default size of the mini player, the groups and clean-ups of Downloads, what a card says about time, timecodes in notes, when closing the app stops the player, the picture of a widget, that every notification stays on the phone, the panel that Back leads to, the columns at the bottom of a panel, the texts of the settings, what a card of My Episodes says about a download, what a car finds for spoken words, what a selection does for each episode, the filter of a podcast, links for support, the two settings of the list of podcasts, what a drag on the mini player is for and when a swipe closes the player, the contrast of every colour of the app, addresses without http, and that a private address never shows or gets into the log, and the levels, progress and pictures of a folder.
  `ListOrderTest`, `CategoryListTest`, `ImportTwiceTest`, `MigrationTest` (Room 5→24), `UniqueFeedsTest`, `AudioTagsTest`, `BackupTest` (the round trip), `AutomaticBackupTest` (the four files and the backup before an update), `BroadcastDuringRestoreTest`, `PlaybackAccessTest`, `PlaybackServiceStartsTest`, `UserNotificationsTest`, `MyEpisodesTest`, `PlaylistRepositoryTest`, `FeedRefreshTest`, `LargeFeedTest`, `QueueBuildTest`, `QueueReorderTest`, `SessionPlayerTest`,
  `WidgetArtworkDecodeTest`, `FinishedDownloadTest`, `DownloadRecoveryTest`, `SystemDownloadsTest`, `DuplicateDownloadTest`, `EpisodeActionsTest`, `FolderFeedTest`, `DownloadLimitsTest`, `SwipeTest`, `BookFoldersTest`, `FolderViewTest`, `BookCoversTest`, `FeedMenuTest`, `RemoveSeveralTest`, `PossibleMatchesTest`, `FeedPreviewTest`, `SubscribeLinkTest`, `LicencesTest`, `DeadServerTest`, `DownloadLineTest`, `StopUpdatesTest`, `RemoveDialogTest`, `OnboardingResumeTest`, `FeedFetchTest`, `FeedMoveTest`, `ImportResultTest`, `LinkIntentTest`, `PlaybackFailureTest`, `NewSubscriptionTest`, `DownloadIndicatorTest`, `FailureMessageTest`, `HtmlTextTest`, `UpNextListTest`, `PanelsTest`, `MiniPlayerTest`, `ScreenTitlesTest`, `RemovedPodcastPlaylistTest`, `ListWidgetTapTest`, `AddToUpNextTest`, `DownloadCleanUpTest`, `PlayerSheetTest`, `PlayFromTimecodeTest`, `FolderSelectTest`, `StopWhenClosedDeviceTest`, `BackGestureTest`, `LargeTextTest`, `SettingsScreenTest`, `MyEpisodesCardsTest`, `SelectEpisodesTest`, `PodcastExtrasTest`, `CarAccessTest`, `CarTest`, `RecordedSignOffTest`, `ClosePlayerTest`, `FloatingPlayerTest` and `DownloadFailureTest` need a
  device. Run `LargeFeedTest` on API 26 to 30: newer versions allow more variables, so it proves nothing there. A
  passing run says nothing about the rest of the app.
- **The widgets were not looked at on a home screen after their new look**, only built and tested for what they show (`ListWidgetTapTest`, `WidgetPictureTest`).
- **"Stop playing when I close the app" was tried on emulators only**, and never with a Cast device, where it must leave the episode playing.
- **An entry added with "Add everything as one"** cannot be turned into a folder. Remove it first, which loses its positions.
- **Folders on a real memory card or in a cloud app** were not tried, only folders on the internal storage of emulators.
- **`connectedAndroidTest` uninstalls the app and its data afterwards.** Use a throwaway emulator (`-read-only`).
- **The app stores the position of a stopped episode a moment after it says "stopped".** If Android ended the process in that moment, the position
  would be the one of the last regular save, at most five seconds old. And an episode that is started again within that moment reads the
  older position. Neither was ever seen; a person cannot tap that fast. Not changed, because it is the owner's call.
- **The recorded "Tinkety tonk" was tested with a file of silence**, opened the way the resource would be. No real recording was in a build.
- **Android Auto was never tried in a car, nor in the Desktop Head Unit.** The head unit is installed on the first PC (version 2.0) and starts,
  but it needs a real phone by USB: the Android Auto on the emulator is a stub that only a Google account can update. `docs/TESTING_ANDROID_AUTO.md`
  has the steps for the desk. Tested through the media browser that Android Auto uses, on Android 8, 11 and 17: the tabs
  and lists, playing an entry, voice, the skip buttons, an episode that may not stream, and what is no car. What only a car shows: whether the app
  is listed, how the lists and the two skip buttons look, what the assistant understands and says, and the steering wheel. `docs/TESTING_ANDROID_AUTO.md`
  is for testers.
- **The lists of a car have no pictures**, only the playing screen. A car fetches no pictures from the web; it would need a content provider.
- **A car that Android does not trust is refused**, like any other app: Android Auto needs its notification access, which its own setup asks for.
- **"Play ... on WittrPlayer" said to the assistant** was tested by sending the app what the assistant sends (`CarTest`), never with a real
  assistant, in a car or on the phone.
- **Wear, Bluetooth devices and the lock screen have not been tried with `PlaybackAccess`.** On emulators, media keys and the
  tests for trusted and untrusted controllers pass.
- **Automatic backups after reinstalling**: Android hides the files of the earlier installation in Download from the app. On Android 11 and later
  the first start offers access to the folder. On Android 10, or when the user says no, "Restore from a file..." opens them, and the new files are
  called "... (1)", so each reinstall leaves up to four more files behind. The offer has not been tried on a device after a real reinstall.
- **On Android 8 and 9, automatic backups go when the app is uninstalled if the user refuses storage access.** Picking a folder solves it too, and the
  screen says so.
- **Automatic backup has not been tried with a real cloud folder**, only with folders on the phone.
- **Opening a backup file from a file manager does nothing.** The app has no intent filter for it; use Settings > Backup & Restore.
- **Merging duplicate feeds can leave a file behind** for a while. The cleanup of old audio files removes it, unless its title is that of a protected episode.
- **"Tinkety tonk" has not been tried with a real Cast device.** On the emulator (API 37, folder feed, Google's text-to-speech) it plays at the end of
  the queue and when the sleep timer ends, and not on pause or stop. For casting there is only `SignOffPolicyTest`.
- **The starter podcast needs a connection on the first start**; without one it comes at a later start.
- **Casting has never been tested on a real device.** On the emulator only the Cast button and the device picker were tried.
  The hand-over, controls, speed, end of an episode, errors and disconnecting are untested.
- **Release builds** with R8 were tried on emulators only (both builds, API 26 and 37), signed with the debug key. There is no release key or signing setup yet.
- **While the phone sleeps deeply**, automatic downloads wait, and also when Android has used up the time it allows the app in the background. Those that the user
  starts go on. When the internet comes back, Android can take several minutes to start a waiting job.
- **The own downloads were tried on emulators only** (Android 8, 11 and 17): kill, sleep, lost connections, Wi-Fi to mobile, a job out of time, the update from the
  version with `DownloadManager`. Not on a real phone, and not with a phone maker's own battery saving.
- **A blocked server while casting** is not explained: a Cast device uses a DNS server of its own, which the phone cannot ask.
- **Ad blockers that answer with the address of a page of their own** are not recognised as such. The text then says that the server cannot be reached.
- **Links from Apple Podcasts** open the app only when the user allows it in Android's settings or picks it, because the app does not own that address.
- **Untested since the upgrade**: a real phone and a real Bluetooth headset. Drag-to-reorder, the media buttons, the context queue,
  replaying and the mobile data question were tested on an emulator.

---

## Non-Negotiable Architecture Rules

These are design decisions already made. Do not change them without strong reason.

1. **Queue is a frozen snapshot**, an internal mechanism that the user sees as Up next — `QueueSnapshotEntity` + `QueueSnapshotItemEntity`. Never
   add `isInQueue` or `queuePosition` to `EpisodeEntity`. All queue mutations go through
   `QueueSnapshotDao`. See §5.1 QueueSnapshotEntity.

2. **My Episodes is not just a SmartPlaylist** — `SmartPlaylistEntity(isDefault=true)` is the
   implementation, but it has 5 distinct behavioural rules. See §7.5 before touching it.

3. **SmartPlay has two modes** — `SEQUENTIAL_BLOCKS` (Standard, default, legacy-compatible)
   and `FILTER_RULES` (Advanced). New playlists default to SEQUENTIAL_BLOCKS. See §5.1.

4. **isProtected is an absolute veto on auto-deletion** — `EpisodeEntity.isProtected = true`
   means never auto-delete (retention cleanup, age cleanup, global cleanup). Enforced at all
   cleanup paths and download deletion. A protected episode stays visible and playable in the app until the user
   removes its podcast and chooses "Remove anyway", which says that the protected episodes and their files are deleted.

5. **Episode identity is multi-key** — dedup priority: GUID → URL → Title+Duration heuristic
   → file hash. Never assume GUID alone is reliable. A GUID that a feed gives to several items with different audio identifies nothing:
   those items get their audio address as their ID (`EpisodeMatcher.distinct`), and the stored episode is found by its address. The file hash is used only where a local file exists (virtual
   folder feeds), never for RSS matching: inserted ads change the bytes. See §5.1 Episode Identity Strategy.

6. **Volume boost via LoudnessEnhancer only** — never set `player.volume > 1.0f`. Use
   `android.media.audiofx.LoudnessEnhancer` attached to `exoPlayer.audioSessionId`. See §7.6.

7. **Deleting a category never deletes feeds** — `FeedCategoryCrossRef` has foreign keys on both `feedId` and
   `categoryId`, each `ON DELETE CASCADE`. The cascade removes only the link row, never the feed. The
   `primaryCategoryId` / `secondaryCategoryId` columns on `FeedEntity` have no foreign key, so always delete through
   `CategoryRepository.deleteCategory()`, which sets them to null first. The feed list groups by primary category
   only: a feed that loses its primary shows under Uncategorized, even if it still has a secondary. See §7.3.

8. **FeedUpdateWorker cleanup order is mandatory** — cleanup (steps 5-6) BEFORE download (step 7).
   See §9 FeedUpdateWorker.

9. **DataStore stays pinned at 1.2.1** — 1.3.0 froze the app on 4 of 20 cold starts; 1.2.1 froze on none.
   The suspected cause, the blocking settings reads in `PlaybackService.onCreate`, is gone since 2026-12-20, but 1.3.0 has
   not been tried again. Repeat the cold-start test before upgrading.

---

## Build & Run Commands

Bash needs `JAVA_HOME` set first, to Android Studio's own Java: the `jbr` folder inside the Android Studio folder.

```bash
./gradlew assembleDebug          # build check, both builds — run after every session
./gradlew assembleFossDebug      # one build; the same pattern works for the other tasks
./gradlew test                   # unit tests
./gradlew connectedAndroidTest   # instrumented tests (needs device/emulator)
./gradlew lint                   # lint check, must pass
./gradlew assembleRelease        # release with R8, unsigned
```

**Before any build goes to the owner or to testers**: install it clean, import the owner's real OPML file through the welcome, and report every podcast in
it: loaded or not, and why. Compare each failure with `curl`. The file is outside the repo, on the owner's PC. It holds private feeds: never print,
quote or commit their addresses, and delete the copy on the emulator afterwards.

The network of the emulator itself damages fast downloads ("the connection was lost", `BAD_DECRYPT` in the log). Before you blame the app, repeat the test
through a proxy on the PC: `adb reverse tcp:<port> tcp:<port>` and `settings put global http_proxy 127.0.0.1:<port>`.

**End every session by running `./gradlew assembleDebug` and confirming it passes.**
If it doesn't compile, fix it before stopping — a broken build is a bad handoff.

---

## Key File Locations

```
WITTRPLAYER_SPEC.md                ← Full specification. Read §-numbered sections as needed.
CLAUDE.md                          ← This file. Update "Current Build Phase" each session.
app/src/main/java/com/wittrplayer/app/ ← All Kotlin source, except:
app/src/play/, app/src/foss/       ← Google Cast, and its empty replacement
app/src/main/res/                  ← Resources (XML widgets, values)
app/build.gradle.kts               ← App-level build config
build.gradle.kts                   ← Root build config
gradle/libs.versions.toml          ← Version catalog (all dependency versions live here)
TOOLING_REPORT.md                  ← Tool versions, paths and upgrade workarounds
```

---

## Commit Convention

Use conventional commits with phase tags:

```
fix(download): automatic downloads stay out of the job for the user [restart]
feat(feeds): ask servers whether a feed changed [restart]
docs: describe the app's own downloads [restart]
```

Commit at logical checkpoints — do not batch an entire phase into one commit.

---

## What NOT to Do

- Do not create a `FeatureModule` or multi-module structure — single module for v1.0
- Do not add RxJava — Coroutines + Flow only
- Do not use a third-party RSS parsing library — custom SAX parser as specced in §7.1
- The app has no telemetry, analytics or tracking today. Never add any without the owner's explicit decision, and never to the foss build.
- Do not use `fallbackToDestructiveMigration` — all Room migrations must be explicit
- Do not read the entire WITTRPLAYER_SPEC.md in one go — read only the §sections
  relevant to the current phase to preserve token budget
