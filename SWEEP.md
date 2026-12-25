# What is still open after the sweep

Session 28 (2026-12-24) swept the whole code: six reviews by area, each finding checked against the code, then fixes with tests.
Session 29 (2026-12-25) carried out the owner's decisions on the 26 points that the sweep had left to them. What was decided is
in the commits of that session and, as behaviour to keep, in `CLAUDE.md`. This file holds only what is still open.

## Accepted for now

- **Any app on the phone can press play, pause and next** by sending a media-button command to the player. That is how Media3
  works; "Stream on Wi-Fi only" still holds. Closing it means writing the notification buttons ourselves. The same route
  could, in theory, be used to end the app by starting it without a notification. A fix for that was written and taken out
  again, because it made the notification flicker at every pause. The owner accepted this on 2026-12-25.

## Waiting for the owner

- **The history of the repository holds paths of the owner's PC and a personal email address.** The files no longer do. Eleven
  earlier commits still show the paths, and every commit carries the email address of its author. Taking them out means
  rewriting the history of a public repository, which changes every commit ID and breaks existing clones. Not done without
  the owner's word.
- **F-Droid reads the version code from its own metadata**, because the build works it out from the commit. The number for a
  release has to be written there when the app is submitted.
- **A password for backups** is noted for v1.1.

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
- Deleting a category still removes the playlist blocks that named it. That makes a playlist smaller, never wider.
- A feed that lists the same episode twice with one GUID and two audio addresses, for two file formats say, now shows both.
