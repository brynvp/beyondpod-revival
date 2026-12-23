# Marketing & Release Plan

> Living document — add ideas as they emerge, flesh out before launch.

---

## App Identity / Rebrand

**Name:** WittrPlayer (decided 2026-12-23)

**Concept:** The name is a deliberate in-joke for the Wittertainment community (Kermode & Mayo listeners). People who get it feel seen. People who don't aren't the target audience yet. No explanation needed — the right people will just *know*.

**Pre-loaded feed on first install:** Kermode & Mayo's Take, `https://feeds.megaphone.fm/kermodeandmayo` (done 2026-12-23). The user can remove it like any other podcast.

**Rebrand (done 2026-12-23, except the repo, the remote and the Play Store listing):**
- App ID: `mobi.beyondpod.revival` → `com.wittrplayer.app`
- Package name throughout all Kotlin source
- `app_name` string resource
- Git repo name + remote URL
- CLAUDE.md, all spec docs
- Play Store listing
- Any hardcoded strings referencing "BeyondPod"
- `AndroidManifest.xml` authorities (WorkManager, FileProvider etc.)
- Notification channel IDs, widget action strings

> Do this as a single session at the very end — it touches hundreds of files and is easy to break if done piecemeal.

---

## Launch Strategy

### Phase 1 — Wittertainment community (warm launch)
1. **Email Kermode & Mayo directly** — not a pitch, a love letter. "I built a podcast app and the first thing it opens with is your show." They love this stuff. If they mention it on air or socials the community floods in already primed.
2. **r/Wittertainment** — post as a fan project, mention the name is an in-joke, let the community stress-test it. These are engaged, technically literate podcast fans who will give real feedback and spread it if it's good.
3. **iwttr connection** — the iwttr app already self-identifies this listener community. Explore whether there's a natural crossover or shoutout opportunity.

### Phase 2 — Broader podcast community
- r/androidapps — "I rebuilt BeyondPod 4.x from scratch, open source"
- r/podcasts — focus on the feature set (SmartPlay, queue, offline-first)
- r/Android

### Phase 3 — General release
- Play Store listing
- F-Droid submission (open source — fits their ethos perfectly)

---

## License

GPL-3.0-or-later since 2026-12-23. Versions before that were MIT. Anyone may use, change and even sell the app, but whoever distributes a changed
version has to publish its source under the same licence. The name, logo and icon are reserved for the official project, see `TRADEMARKS.md`.

F-Droid does not accept Google Play services, which the app uses for Cast. Submit the `foss` build there: it has no Cast and nothing proprietary. Google Play and the GitHub releases get the `play` build.

---

## Notes / Ideas Parking Lot

- "Hello to Jason Isaacs." is on the About screen (done 2026-12-23)
- The Code of Conduct could inspire an onboarding screen tone
- Wittertainees are global — localisation matters eventually
