# Parity: what is built compared with the spec

Written 2026-12-23 against version 1.0.35-beta (commit `b4b5752`), when the app was still called BeyondPod Revival; it is WittrPlayer
since the same day. "BeyondPod" below means the original app. It compares the code with spec sections 7.1 to 7.14, 8 and 11, and with
BeyondPod 4.x as the spec describes it. It comes from reading the code, not from running the app. "Built" means the code is there and wired to
the screen; where CLAUDE.md records a test on a device or emulator, that is mentioned.

Statuses:

- **Built**: does what the spec asks, apart from small details noted.
- **Partly built**: works, but parts of the spec are missing.
- **Stub**: only data or columns exist; nothing in the app uses them.
- **Missing**: no code at all.
- **Out of v1**: left out on purpose, as CLAUDE.md or the spec records.

---

## The features you asked about

| Feature | Status | What the code shows |
|---|---|---|
| Android Auto browsing | Missing | `PlaybackService` extends `MediaSessionService`, not `MediaLibraryService`. There is no browse tree, no `onGetLibraryRoot` or `onGetChildren`, and no `com.google.android.gms.car.application` meta-data, so Android Auto will not list the app at all. CLAUDE.md says the service is exported for Android Auto, but that alone does not make it appear. |
| QuickPlay, voice and shortcuts | Missing | No `MEDIA_PLAY_FROM_SEARCH` filter, no search handling in the session, no app shortcuts, no `wittrplayer://quickplay` link, no Tasker broadcast, no phrase parser. |
| Video podcasts and audio-only | Missing | There is no video surface anywhere. A video episode plays its sound only, because ExoPlayer has nothing to draw on. That works as "audio only" by accident, but there is no choice, no full-screen player and no preference per feed. Folder feeds skip video files, except those reported as `video/mp4`. |
| Scheduled update times | Stub | `FeedEntity.updateSchedule`, `updateIntervalMinutes` and the same columns on `CategoryEntity` exist but nothing reads them. Updates run only on the global interval (1, 2, 4, 6, 12 or 24 hours). No times of day, no days of the week, nothing per feed or category. |
| Resume on Bluetooth reconnect | Missing | Nothing listens for audio devices. "Pause on headphone unplug" works (ExoPlayer's becoming-noisy handling), but there is no resume on headphone or Bluetooth reconnect and no delay setting. |
| Light, dark and system themes | Built | Settings > Theme offers system, light and dark, and `MainActivity` applies it at once. The spec makes dark the default; the app defaults to system. |
| External player option | Missing | No setting, and no code that hands an episode to another app. Downloads are in the app's own folder, so this would also need a `FileProvider`. |
| Chapters (`podcast:chapters`) | Stub | `FeedParser` reads the chapters URL and stores it in `EpisodeEntity.chapterUrl`. Nothing fetches the JSON, and the player has no chapter list or chapter skip. |
| First-run onboarding | Partial | No wizard and no `sample_feeds.json`. Since 2026-12-23 the first start subscribes to Kermode & Mayo's Take and offers access to hidden backups after a reinstall. The app opens on My Episodes and asks for notification permission straight away, with no explanation. The Feeds screen does have an "Add your first podcast" empty state. |

---

## Built

**7.1 Feeds**
- Subscribing by address, with a preview first. Nothing is stored until the user confirms (P2-16).
- Search of the iTunes directory. Results are a list rather than a grid, 20 at most, and the button in a result subscribes at once (a decision
  recorded under P2-16, so there is no preview step from search). The category picker follows.
- OPML import, which keeps the category folders, and OPML export to a file the user picks.
- Changing a feed's address, assigning a category, unsubscribing (with downloads kept or deleted), "Mark All Played".

**7.4 Smart playlists**
- The rule engine with every field in the spec, both modes (blocks and rules), the editor, the four seeded playlists besides My Episodes,
  "Regenerate queue", the empty-result fallback, auto-play and "Continue on complete". Covered by `PlaylistEvaluatorTest`.

**7.5 My Episodes**
- All five rules: manual and automatic additions, drag to reorder, removal when finished or when an automatic download is deleted, protection
  from deletion, Play All, Shuffle and Clear. Tested on an emulator (`MyEpisodesTest`, `QueueReorderTest`).

**7.6 Playback**
- Media3 service with background playback, lock screen, notification, headset and Bluetooth buttons (tested on an emulator).
- All 16 speeds, per feed and per playlist; intro and outro skipping per feed; volume boost through `LoudnessEnhancer`, global and per feed.
- Configurable skip back and forward intervals.
- Continuous play, the feed play order setting, the context queue, replaying finished episodes.
- Failure handling: missing files stream instead, failures give a reason and skip to the next episode. The three automatic retries when a stream
  fails mid-playback were not checked.
- Mini player with tap to open and swipe to stop.
- Cast, which the spec listed as a non-goal, is built but has not been tried on a real device.

**7.7 Downloads**
- All four strategies, the cleanup rules, separate Wi-Fi settings for downloads and streaming, mobile data prompts, failure reasons, missed
  broadcasts, the download chain during Doze. This is the most thoroughly tested part of the app.

**7.9 Backup and restore**
- Full backup and restore, undo for 7 days, four automatic backups, the backup before every database update, Android's own backup. This goes
  beyond the spec's original scope.

**7.13 Notifications**
- New episodes (one summary, one line per feed), download complete, download failed, automatic backup failed and feed update failed, each with
  a switch. Download progress uses the system's DownloadManager notification, which has its own cancel button.

**7.14 Settings that exist and work**
- Theme; skip intervals; global speed; stream and download on Wi-Fi only; skip silence on or off; volume boost; pause on headphone unplug;
  continuous play; next episode in a feed; auto-update, interval and Wi-Fi only for updates; download count, keep limit and age limit;
  auto-delete played; manual downloads in My Episodes and their place; "Clean up downloads now"; notification switches; backup.

**11** — nothing built (see Missing).

---

## Partly built

**7.1 Feed list and navigator**
- The Feeds screen groups feeds by category, but has no new-episode badges and no long-press menu (edit, move, unsubscribe, mark played,
  refresh). The drawer has My Episodes, Feeds, Queue, Smart Playlists and Settings; it does not list categories, feeds or playlists, and has no
  "Add Podcast".

**7.1 Feed properties**
- One "Settings" tab in the feed screen covers strategy, download count, keep limit, Wi-Fi only, both My Episodes switches, speed, next episode,
  volume boost, intro and outro. Missing: editing the title, a secondary category, custom artwork, a per-feed update interval, a sort order
  override, the card type, "Mark new episodes as", "Allow cleanup for manual downloads" (the column exists, no switch), and the whole Schedule
  tab. Authentication, priority and the Google proxy are out of v1.

**7.1 Folder (virtual) feeds**
- Adding a folder and picking up new audio files works, including tags on Android 8 and 9. Step 2 of the scanner is missing: a file removed
  from the folder keeps its "Downloaded" state instead of becoming `DELETED`. Video files and `.feedimage` artwork are ignored.

**7.2 Episode context menu**
- Has Add to or Remove from My Episodes, Delete download, Favourite, Share and Episode details. Favourite sets star and protection together;
  the spec has them as separate actions. Missing: Mark played or unplayed for one episode, Cancel download, Go to feed, and a separate Protect.

**7.2 Episode states**
- New, In progress, Played and Archived (greyed, behind "Show older episodes") are shown. Protected shows only through Favourite. Skipped is
  never set, as the spec now says.

**7.3 Categories**
- Create, rename and delete (with the dialog that says the feeds are kept) work. Reordering is mentioned in a comment but not wired.
  Missing: colour picker (the column exists), per-category schedule and defaults (columns exist, unused), "Mark All Played" and "Download All"
  for a category, and the category episode view.

**7.4 Smart playlist display**
- Playlists live on their own screen rather than in the drawer. Home-screen shortcuts to a playlist are missing. The "end of playlist" action
  (stop, loop, play the next playlist) is missing.

**7.5 My Episodes**
- "Add all new from feed X" and the "Add More" picker are missing.

**7.6 Speed presets**
- The speed button cycles through a fixed list (0.8× to 2×); a long press picks any speed. The three user-defined preset buttons are missing.

**7.6 Skip silence**
- On or off only. No per-playlist setting, minimum silence length or aggressiveness.

**7.6 Sleep timer**
- 15, 30, 45, 60 and 120 minutes, with a countdown in the player. Missing: end of episode, 5, 10 and 90 minutes, a custom length and shake to
  reset. The countdown lives in the screen's ViewModel, so after the app is closed and opened again the player no longer shows it, although the
  service still pauses on time.

**7.6 Audio focus**
- ExoPlayer's own handling: pauses for calls, ducks for notifications, pauses on unplug. No settings for resume after a call, duck or pause on
  notifications, or Bluetooth disconnect, and no resume on reconnect.

**7.6 Full player**
- Artwork, title, seek bar, the five transport buttons, speed, sleep timer and notes. Missing: star, the overflow menu (add to playlist, share,
  mark played, go to feed), tapping the feed name, and the chapters button.

**7.9 Discovery**
- Search works (see Built). No voice search in the search bar, no browse by genre.

**7.9 OPML**
- Import runs one feed after another without an "X of Y" progress, and does not save a copy to Downloads. Export saves to a file the user picks;
  there is no share option.

**7.11 Widgets**
- Two widgets: a resizable player (artwork, title, skip back, play or pause, skip forward) and a list of recent episodes. The spec has seven
  sizes, configurable backgrounds and buttons, and a queue view. None of that configuration exists.

**7.13 Playback notification**
- Media3's default notification with play or pause, previous and next. The custom rewind, forward and close buttons are missing.

**7.14 About**
- Since 2026-12-23 an About screen of its own: name, "made by a listener", "Hello to Jason Isaacs.", the credit to the original BeyondPod,
  version, build and "MIT License". No licences screen, changelog or project link.

**8 Navigation**
- Present: My Episodes, Feeds, feed episodes, playlists and the editor, queue, full player, episode notes, add feed, search, add folder,
  categories, settings, backup. Settings is one long screen plus the backup screen, not the spec's hierarchy. Episode details is a single screen,
  not a pager. Drag to reorder exists for My Episodes and the queue, not for categories or in the playlist editor.

---

## Stub

- **Scheduled update times** (7.1 Schedule tab, 7.3, 7.14): columns only.
- **Chapters** (7.6): the URL is parsed and stored, nothing else.
- **Per-feed card type, sort order, show description, custom image** (7.1, 7.2): `displayType`, `episodeSortOrder`, `showDescription`,
  `useCustomImage` and `customImagePath` on `FeedEntity` are never read.
- **Category colour and defaults** (7.3): columns only.
- **Transcripts**: the URL is parsed and stored; the spec does not ask for more.

---

## Missing

**Asked about** (details at the top): Android Auto browsing, QuickPlay, video playback, resume on reconnect, external player, onboarding.

**7.1** Subscribing from links: no intent filters for `itpc://`, `pcast://`, `feed://`, `rss://`, `beyondpod://`, `subscribeonandroid.com`,
RSS MIME types or text shared from a browser (spec §10). Finding the feed on a web page (`<link rel="alternate">`, `/feed`): HTML pages are
rejected instead.

**7.2** Three card styles; multi-select with batch actions; pinch to switch filters; mark read on scroll; filters per feed; sort per feed;
configurable swipe actions in episode lists.

**7.6** Double-tap skip in the player; configurable headset buttons (single, double, triple, long press); volume buttons for seeking; fade-in;
rewind on pause; the car mode layout.

**7.7** Download queue screen with cancel (`DownloadRepository.cancelDownload` exists and is tested); choice of download folder and moving files;
free space display; deleting when storage is low.

**7.12** Android Auto and the car mode layout.

**7.14** General settings (default sort and filter, when an episode counts as played, auto-open player, thumbnails, keep played, orientation);
update on start, update between hours, maximum concurrent updates; delete played after N days; headset button settings; player integration;
widget settings; log viewer, user agent, connection timeout and "Reset all settings"; the storage section.

**8** Splash and first run; tablet layouts (two and three panes); download queue view; category properties.

**11** The onboarding wizard.

---

## Out of v1 by decision

Sync (gpodder.net, Nextcloud), Last.fm scrobbling, "Publish current episode", feed authentication, feed priority, the Google proxy, "Pause on
incoming notification", import of original BeyondPod backups (OPML is the migration path), the 20-flag notification string (it only served that
import), the backup intent filter, and analytics (never, by project principle). "Enable Wi-Fi during update" no longer works for normal apps
from Android 10.

---

## Gaps to close before launch

Ordered by what a former BeyondPod user would notice first. Estimates are working days for one developer who knows the code, including tests
and an emulator run, but not real-device testing where noted.

| # | Gap | Why before launch | Effort |
|---|---|---|---|
| 1 | **Subscribe links**: intent filters for `itpc`, `pcast`, `feed`, `rss`, RSS MIME types and shared text, opening the existing preview | Podcast websites and "Subscribe on Android" buttons do nothing today | 1 |
| 2 | **First-run onboarding**: welcome, "Import from BeyondPod (OPML)", search, update and Wi-Fi settings, and the notification permission asked with a reason | OPML is the only way in from the old app, and a new user lands on a screen with one podcast and no guidance | 2 to 3 (a sample feed list adds 1) |
| 3 | **Android Auto**: move `PlaybackService` to `MediaLibraryService`, browse tree (My Episodes, playlists, recent episodes), the car meta-data, and recheck `PlaybackAccess` for the Auto controller | BeyondPod was widely used in the car; today the app is not listed | 3 to 5, plus a test in the Desktop Head Unit and a real car |
| 4 | **Per-episode actions**: mark played or unplayed, separate protect, cancel download, go to feed | Basic list management that BeyondPod users expect | 1 to 2 |
| 5 | **Multi-select with batch actions** in feed and playlist lists | Signature BeyondPod workflow for managing backlogs | 2 to 3 |
| 6 | **Filter and sort per feed** (uses the existing `episodeSortOrder` column) | Long feeds are hard to use without it | 2 |
| 7 | **Sleep timer**: end of episode, the missing durations, countdown owned by the service so the player shows it after reopening | End of episode is the most used option | 1 |
| 8 | **Download queue screen with cancel** | No way to see or stop downloads in the app (also in `AUDIT.md`) | 1 to 2 |
| 9 | **Folder feeds: removed files become `DELETED`** | A deleted file still shows as downloaded and fails to play | 0.5 |
| 10 | **Chapters**: fetch and cache the JSON, chapter list and next and previous chapter in the player | Common in modern feeds; the data is already parsed | 3 to 4 |
| 11 | **Resume on Bluetooth and headphone reconnect**, with the delay setting | Spec item you flagged; needed in the car with item 3 | 1 to 2, plus a real headset and car test |
| 12 | **Scheduled update times**: global "update at" times and days | BeyondPod users relied on morning updates; the interval alone drifts | 2 to 3 (per feed and per category: 2 more) |
| 13 | **Video**: at minimum, say in the player that video plays as sound only and accept video files in folder feeds; ideally a video view with an audio-only choice per feed | Video feeds currently play without picture and without explanation | 0.5 minimum, 3 to 4 for the full version |
| 14 | **Feed list badges and long-press menu** | New-episode counts were the main way to navigate BeyondPod | 1 to 2 |
| 15 | **About**: licences screen and project link | Expected for an MIT app on the Play Store; open-source licences should be shown | 0.5 |

Total: about 22 to 33 days for items 1 to 15.

**Can wait until after launch**: QuickPlay voice and shortcuts (3, once Android Auto's library service exists), external player (1), configurable
headset buttons (2), widget sizes and configuration (3 to 5), card styles (2), category reorder, colour and episode view (2 to 3), storage
section and download folder (3), tablet layouts (5+), browse by genre (1 to 2), the remaining settings in 7.14, and the theme default (the spec
says dark, the app follows the system; a decision rather than work).
