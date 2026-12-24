# The sweep of session 28 (2026-12-24)

After the app's own downloads were finished, the owner asked for a sweep of the whole code: bugs, things that could be
coded better or hardened, performance and stability. Six reviews read the code by area (feeds, downloads, playback,
database and backup, screens and widgets, security with build and CI). Each finding was checked against the code before
anything changed. What was fixed is in the commits of that session and, as behaviour to keep, in `CLAUDE.md`.

This file holds what was **not** changed: decisions that are the owner's, and smaller things that were left alone.

## Decisions for the owner

Each has a recommendation. None of them was changed in the code.

### Downloads and cleanup

1. **"Keep at most" and podcasts with a short feed.** The limit counts only episodes that are still in the feed. A podcast
   whose feed lists its 3 latest episodes, with "Keep at most 5", never keeps more than 3 downloads: when a fourth comes,
   the oldest download is deleted although it is within the limit. *Recommended: count the newest downloads whether or not
   they are still in the feed.* (`EpisodeDao.getNewestEpisodesForWindow`, used as the keep window.)
2. **An automatic download that waits for a long time** (phone asleep, no Wi-Fi) keeps its place in "Download latest".
   When it finally runs, the episode may no longer be among the newest, and is then deleted right after. *Recommended:
   release automatic downloads that have not started and are no longer wanted.*
3. **A network that Android has not checked** (an ad-blocking DNS that blocks Google's check, some VPNs): automatic downloads
   never start there, and one that the user asks for is tried once per network. *Recommended: give automatic downloads one
   try per network as well.*
4. **A download of the user that keeps failing for a reason that can pass** is tried again at every feed update, without
   an end. It is silent after the first message. *Recommended: stop after a number of updates, 10 for example.*
5. **An episode that waits in Up next** is not protected from automatic cleanup; only the one that plays is. That follows
   the written rules. Say so if it should change.

### Playback

6. **When the internet is gone but the Wi-Fi is still there**, streamed episodes fail one after the other until the end of
   Up next, and the place in it is lost. On mobile data the app already stops at the first. *Recommended: stop after two
   failures in a row without anything playing in between, and stay on the first one.*
7. **Rewind and fast-forward buttons of a headset, car or watch** skip 5 and 15 seconds (the player's defaults), not the
   amounts set in the app. *Recommended: use the app's amounts.*
8. **A headset or Bluetooth play button does nothing when the app's player is not running** (Android 12 and later). The
   app could start with the last episode then. It means that a button can start audio while the app is closed.
9. **Any app on the phone can press play, pause and next** by sending a media-button command to the player. That is how
   Media3 works; "Stream on Wi-Fi only" still holds. Closing it means writing the notification buttons ourselves.
   The same route could, in theory, be used to end the app by starting it without a notification. A fix for that was
   written and taken out again, because it made the notification flicker at every pause. *Recommended: accept for now.*

### Feeds and playlists

10. **A feed that gives every episode the same ID** shows one episode. *Recommended: use the audio address as the ID for
    such items.* This changes the identity rule (CLAUDE.md rule 5), so it was left.
11. **Asking a server "has anything changed?"** (ETag, If-Modified-Since) would save most data and battery of the feed
    updates: today every feed is fetched in full each time. It needs two new columns and a migration.
12. **A permanent redirect of a feed** is followed without checking that it is the same podcast, by design. A host that
    redirects dead shows to an advertisement feed would replace the podcast. The check that `itunes:new-feed-url` gets
    could be used here too.
13. **A folder is scanned in full at every scheduled update.** For a large audiobook library on a memory card or in a
    cloud app that is a lot of work every few hours. Options: once a day, or only by "Rescan folder" and at app start.
14. **After a podcast is removed, a playlist rule that named it is removed too**, which can make the playlist wider ("new
    episodes of podcast X" becomes "new episodes"). The other choice is to leave the rule, so the playlist shows nothing
    for it.
15. **Renaming a category to a name that exists** gives two categories with the same name, while creating and importing
    treat the same name as one.

### Screens

16. **"Mark All Played"** on a podcast acts at once, without a question and without Undo. It also takes the episodes out
    of My Episodes, and with "delete after playing" their downloads go at the next update. *Recommended: Undo, as for
    removing from a list.*
17. **Leaving the playlist editor** with changes that were not saved loses them without a question.
18. **My Episodes can only be reordered by dragging.** Up next and the categories also have "Move up" and "Move down",
    which a screen reader needs.
19. **Tapping a row of the list widget** opens the app, not the episode.
20. **A link from another app or a web page** (`feed://…`, a shared address) is fetched at once to show the preview. Any
    app or page can so make the phone ask an address, also one on the home network. Nothing is stored without
    "Subscribe". *Recommended: for links from outside, show the address first and fetch after a tap.*

### Privacy and release

21. **`versionCode` is always 1**, while the database went from version 14 to 22. Android therefore lets an older build be
    installed over a newer one, and the app then cannot open its database. *Recommended: raise it with every build that
    goes out.* Needed before any tester gets a second build.
22. **Automatic backups hold the addresses of private feeds, with their keys, as plain text in Download.** On Android 8 to
    10 any app with storage access can read them. Android's own backup sends the same to the user's Google account, in
    the "foss" build too. Options: say so on the Backup screen, leave the keys out of automatic backups, a password, or
    no Android backup for "foss".
23. **The "play" build has Google's Cast library, which brings Google's own logging transport.** The app itself has no
    telemetry. Either say so for the "play" build in the README and About, or create the Cast part only when the user
    first opens the Cast button.
24. **A private feed with an http address** sends its key unprotected. A warning when subscribing is an option.
25. **The starter podcast** makes the app contact its server at the very first start, before the welcome is finished.
26. **The build puts the time of the build in the app**, so the "foss" build cannot be reproduced bit for bit, which
    F-Droid checks. And `gradle.properties` names the Java of the owner's PC, which stops a first build for anyone else.

## Left alone, no decision needed

- A podcast list with `feed://` addresses is tried over https only. A server that has only http fails there. Rare.
- A new subscription fetches its feed twice: for the preview and again right after "Subscribe".
- The player screen and the Downloads screen work out more of themselves again than needed while something plays or
  downloads. Not noticeable on the emulators; a candidate for the redesign steps, which touch these screens anyway.
- The "Add to a category?" dialog is written out three times, on three screens.
- `PlaybackService` uses Hilt directly. If another app connected to the player during a restore by Android, the app
  would stop at that moment. Receivers and the download services already avoid this; the player would need a rewrite of
  how it gets its parts.
- The volume boost is worked out again at every resume, and the position on screen is asked twice a second also while the
  app is in the background.
- Three queries of `EpisodeDao` that nothing uses any more, and the default playlists that are created in five steps
  without a transaction.
- A running download and a restore of a backup at the same moment: a download that finishes in that instant could be
  recorded for the restored episode with the same number. It needs the same number, a download and a restore within
  milliseconds.
