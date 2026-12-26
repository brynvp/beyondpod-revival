# WittrPlayer

WittrPlayer is a free, open-source podcast player for Android 8 and later. It downloads new episodes for you, keeps them in the order you like
and plays them without a connection. It has no ads, no account and no tracking.

It is inspired by BeyondPod, one of the most capable podcast apps for Android, which is no longer maintained. You can bring your podcasts and
categories from BeyondPod, or from another player, with an OPML file.

**Status:** beta. The app works, but expect changes.

## What it does

- Subscribe by search, by address, from a podcast link or an Apple Podcasts link, or by importing an OPML file
- Download or stream new episodes, with rules for each podcast: how many to get, how many to keep, and in what order
- My Episodes, smart playlists, categories, and an Up next list that you can rearrange
- Playback speed, volume boost, skipping of silence, intros and outros, a sleep timer, widgets and Google Cast (not in the F-Droid build)
- Play the audio files in a folder as if they were a podcast
- Automatic backups, and restore on a new phone

## How to build

You need JDK 21 or later (the one in Android Studio works) and the Android SDK. Android Studio finds the SDK itself; on the command line, set
`ANDROID_HOME`.

```bash
git clone https://github.com/wittrplayer/wittrplayer.git
cd wittrplayer
./gradlew assembleDebug
```

This makes two versions of the app, in `app/build/outputs/apk/play/debug/` and `app/build/outputs/apk/foss/debug/`:

- **play** has Google Cast, which needs Google Play services. It is meant for Google Play and for the downloads on GitHub.
- **foss** contains open-source software only, so it has no Cast. It is meant for F-Droid.

### The recorded "Tinkety tonk"

When playback ends the app can say "Tinkety tonk". It uses the phone's voice, unless the app is built with a recording of the phrase:
put one sound file named `tinkety_tonk` (`tinkety_tonk.wav`, `.mp3`, `.ogg` or `.m4a`) in `app/src/main/res/raw/` and build again. The
name must be exactly that, in lower case; no code changes. The repository has no such file.

### Privacy

WittrPlayer collects no data about you or what you listen to. It has no tracking, no analytics and no advertising. If that ever changes,
it will be something you switch on yourself, off by default, announced in the release notes and visible in the source code. The F-Droid
build will always stay free of it.

- The **play** version includes Google's Cast library, which does its own logging to Google. That is Google's code, not ours.
- The **foss** version contains no code of Google. It also takes no part in Android's own backup to a Google account.
- Backups, the app's own and Android's, contain the addresses of your private feeds, including their keys. Keep them where
  others cannot read them.

Other useful commands:

```bash
./gradlew assembleFossDebug      # only one of the two
./gradlew test                   # unit tests
./gradlew lint                   # static checks
./gradlew connectedAndroidTest   # tests on a device; removes the app and its data from that device afterwards
```

`CLAUDE.md` describes how the code is organised and the rules it follows.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Licence

Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors

WittrPlayer is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the
Free Software Foundation, either version 3 of the License, or (at your option) any later version. It comes without any warranty. The full text
is in [LICENSE](LICENSE).

As an additional permission under section 7 of the GPL, you may combine WittrPlayer with Google Play services and the Google Cast SDK, and pass on
the result. The exact wording is at the end of [LICENSE](LICENSE).

Versions before the commit that added this file were released under the MIT License, and those versions stay available under it.

The name WittrPlayer, the logo and the icon are not covered by this licence, see [TRADEMARKS.md](TRADEMARKS.md).

The app lists the libraries it uses, with their licences, under Settings > About > Open-source licences. All of them are open source, except
Google Play services in the play version.
