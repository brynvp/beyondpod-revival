# WittrPlayer

WittrPlayer is a free, open-source podcast player for Android 8 and later. It downloads new episodes for you, keeps them in the order you like
and plays them without a connection. It has no ads, no account and no tracking.

It is inspired by BeyondPod, one of the most capable podcast apps for Android, which is no longer maintained. You can bring your podcasts and
categories from BeyondPod, or from another player, with an OPML file.

**Status:** beta. The app works, but expect changes.

## What it does

- Subscribe by search, by address, from a podcast link or an Apple Podcasts link, or by importing an OPML file
- Download or stream new episodes, with rules for each podcast: how many to get, how many to keep, and in what order
- My Episodes, smart playlists, categories and a queue you can rearrange
- Playback speed, volume boost, skipping of silence, intros and outros, a sleep timer, widgets and Google Cast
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

The app is then in `app/build/outputs/apk/debug/`. Other useful commands:

```bash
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

Versions before the commit that added this file were released under the MIT License, and those versions stay available under it.

The name WittrPlayer, the logo and the icon are not covered by this licence, see [TRADEMARKS.md](TRADEMARKS.md).

The app lists the libraries it uses, with their licences, under Settings > About > Open-source licences. All of them are open source except
Google Play services, which Google Cast needs.
