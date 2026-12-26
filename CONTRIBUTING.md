# Contributing to WittrPlayer

Bug reports, ideas and code are welcome. For a larger change, please open an issue first, so that we can agree on the approach before you
spend time on it.

## Licence of your contribution

Contributions are accepted under the GNU General Public License, version 3 or later (GPL-3.0-or-later), the licence of the project, with the
additional permission for Google Play services and the Google Cast SDK at the end of [LICENSE](LICENSE). You keep the copyright to your work.

Every commit needs a `Signed-off-by` line with your name and email address:

```
Signed-off-by: Your Name <you@example.com>
```

`git commit -s` adds it. With this line you state that you wrote the change, or have the right to submit it under this licence, as described in
the [Developer Certificate of Origin](https://developercertificate.org/).

## Before you open a pull request

- Read `CLAUDE.md`. It describes the structure of the code, the decisions already made and the behaviour to keep.
- Run `./gradlew assembleDebug test lint`. All three must pass, for both versions of the app (play and foss).
- Code that uses Google Play services or the Cast SDK belongs in `app/src/play`, with the licence header of the files there.
- Add a test for a bug you fix, where that is possible.
- Do not add analytics, tracking or advertising. The app collects nothing today, and that changes only by the owner's explicit decision, never
  in the foss build.
- A new library needs a licence that is compatible with the GPL. The build stops at a licence that it does not know.
